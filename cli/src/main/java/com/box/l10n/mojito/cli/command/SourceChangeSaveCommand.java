package com.box.l10n.mojito.cli.command;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;

@Component
@Scope("prototype")
@Parameters(
    commandNames = {"source-change-save"},
    commandDescription = "Preview a source-change bundle, or apply it explicitly with --apply")
public class SourceChangeSaveCommand extends SourceChangeBundleCommandSupport {

  static final int PARTIAL_FAILURE_EXIT_CODE = 2;
  private static final Set<String> SUCCESS_STATUSES = Set.of("PREVIEWED", "APPLIED", "REPLAYED");

  @Parameter(
      names = {"--input", "-i"},
      required = true,
      description = "Edited bundle or bundle collection JSON from source-change export")
  String inputParam;

  @Parameter(
      names = {"--apply"},
      description =
          "Apply changes; without this flag always preview, regardless of the file's dryRun field")
  boolean applyParam;

  @Override
  protected void execute() {
    preserveInput(inputParam);
    ObjectNode bundle = readJsonObject(inputParam);
    if (bundle.has("bundles")) {
      saveCollection(bundle);
      return;
    }
    // The file is data. Only this invocation's explicit flag grants apply intent.
    bundle.put("dryRun", !applyParam);
    JsonNode result = sourceChangeBundleClient.save(bundle);
    writeJson(result);
    if (hasFailures(result)) {
      throw new CommandWithExitStatusException(PARTIAL_FAILURE_EXIT_CODE);
    }
  }

  private void saveCollection(ObjectNode collection) {
    JsonNode bundles = collection.path("bundles");
    String importId = collection.path("importId").asText(null);
    if (!bundles.isArray() || importId == null || importId.isBlank() || collection.has("strings")) {
      throw new CommandException("Bundle collection requires importId and bundles array");
    }
    JsonNode options = collection.get("reviewProject");
    if (options != null
        && !options.isNull()
        && (!options.isObject()
            || !options.path("name").isTextual()
            || options.path("name").asText().isBlank())) {
      throw new CommandException("Collection reviewProject requires a project name");
    }
    Set<String> itemIds = new LinkedHashSet<>();
    // Validate the complete collection before the first request can write anything.
    for (JsonNode bundle : bundles) {
      JsonNode strings = bundle.path("strings");
      if (!bundle.isObject()
          || !importId.equals(bundle.path("importId").asText())
          || !strings.isArray()
          || strings.isEmpty()
          || strings.size() > 100
          || bundle.hasNonNull("reviewProject")) {
        throw new CommandException(
            "Collection bundles must share importId, contain 1–100 strings, and omit reviewProject");
      }
      for (JsonNode string : strings) {
        String itemId = string.path("itemId").asText(null);
        if (itemId == null || itemId.isBlank() || !itemIds.add(itemId)) {
          throw new CommandException("Collection item IDs must be present and unique");
        }
      }
    }
    if (collection.has("itemIds")) {
      JsonNode expected = collection.get("itemIds");
      Set<String> expectedIds = new LinkedHashSet<>();
      if (!expected.isArray()) throw new CommandException("Collection itemIds must be an array");
      for (JsonNode id : expected) {
        if (!id.isTextual() || !expectedIds.add(id.asText())) {
          throw new CommandException("Collection itemIds must contain unique strings");
        }
      }
      if (!expectedIds.equals(itemIds)) {
        throw new CommandException("Collection itemIds must match all bundled source items");
      }
    }
    if (options != null && !options.isNull() && itemIds.size() > 10_000) {
      throw new CommandException("Optional review supports at most 10000 source items per import");
    }
    ObjectNode output = objectMapper.createObjectNode();
    output.put("importId", importId);
    output.put("dryRun", !applyParam);
    var receipts = output.putArray("bundles");
    boolean failures = false;
    for (JsonNode bundle : bundles) {
      ObjectNode request = bundle.deepCopy();
      request.put("dryRun", !applyParam);
      request.putNull("reviewProject");
      try {
        JsonNode result = sourceChangeBundleClient.save(request);
        receipts.add(result);
        if (!matchesRequest(request, result)) {
          output.put(
              "error",
              "Source page response was incomplete or did not match the request. No further requests were sent; retain these receipts and retry the same collection.");
          failures = true;
          break;
        }
        failures |= hasFailures(result);
      } catch (RestClientException exception) {
        output.put(
            "error",
            "Source page request failed; retry the same collection to recover any committed items: "
                + exception.getMessage());
        failures = true;
        break;
      }
    }
    var review = output.putObject("reviewProject");
    review.put("status", "NONE");
    review.putArray("projectIds");
    if (options != null && !options.isNull()) {
      if (failures) {
        review.put("status", "SKIPPED");
        review.put("error", "Review deferred until all source pages succeed");
      } else if (itemIds.isEmpty()) {
        review.put("status", "SKIPPED");
      } else if (!applyParam) {
        review.put("status", "PREVIEWED");
      } else {
        ObjectNode request = objectMapper.createObjectNode();
        request.put("importId", importId);
        request.put("dryRun", false);
        request.set("itemIds", objectMapper.valueToTree(itemIds));
        request.set("reviewProject", options);
        try {
          JsonNode result = sourceChangeBundleClient.finalizeReview(request);
          output.set("reviewProject", result);
          failures =
              result == null
                  || !Set.of("CREATED", "SKIPPED").contains(result.path("status").asText());
        } catch (RestClientException exception) {
          review.put("status", "FAILED");
          review.put("error", exception.getMessage());
          failures = true;
        }
      }
    }
    writeJson(output);
    if (failures) throw new CommandWithExitStatusException(PARTIAL_FAILURE_EXIT_CODE);
  }

  private static boolean matchesRequest(JsonNode request, JsonNode result) {
    if (result == null
        || !request.path("importId").equals(result.path("importId"))
        || !request.path("dryRun").equals(result.path("dryRun"))) return false;
    JsonNode strings = result.path("strings");
    if (!strings.isArray() || strings.size() != request.path("strings").size()) return false;
    Set<String> expected = new LinkedHashSet<>();
    request.path("strings").forEach(item -> expected.add(item.path("itemId").asText()));
    Set<String> received = new LinkedHashSet<>();
    for (JsonNode item : strings) {
      JsonNode id = item.path("itemId");
      if (!id.isTextual() || !received.add(id.asText())) return false;
    }
    return expected.equals(received);
  }

  static boolean hasFailures(JsonNode result) {
    if (result == null) return true;
    JsonNode strings = result.path("strings");
    if (!strings.isArray() || strings.isEmpty()) return true;
    for (JsonNode string : strings) {
      if (!SUCCESS_STATUSES.contains(string.path("status").asText())) return true;
    }
    return "FAILED".equals(result.at("/reviewProject/status").asText());
  }
}
