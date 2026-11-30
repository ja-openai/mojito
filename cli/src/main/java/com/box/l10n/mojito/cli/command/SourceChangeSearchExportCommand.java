package com.box.l10n.mojito.cli.command;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

@Component
@Scope("prototype")
@Parameters(
    commandNames = {"source-change-search-export"},
    commandDescription =
        "Export all matching sources with literal replacement into editable bundles")
public class SourceChangeSearchExportCommand extends SourceChangeBundleCommandSupport {

  @Parameter(
      names = {"--input", "-i"},
      required = true,
      description = "JSON request with search, find, replacement, and optional target locales")
  String inputParam;

  @Override
  protected void execute() {
    preserveInput(inputParam);
    ObjectNode request = readJsonObject(inputParam);
    if (request.hasNonNull("cursor")) {
      throw new CommandException("Omit cursor to export the entire search from its beginning");
    }
    ObjectNode collection = objectMapper.createObjectNode();
    var bundles = collection.putArray("bundles");
    collection.putNull("reviewProject");
    Set<String> cursors = new HashSet<>();
    Set<String> itemIds = new LinkedHashSet<>();
    String importId = request.path("importId").asText(null);
    long scanned = 0;
    long unchanged = 0;
    while (true) {
      JsonNode response = sourceChangeBundleClient.searchExport(request.deepCopy());
      if (response == null || !response.isObject()) {
        throw new CommandException("Source-change search returned no JSON object");
      }
      JsonNode bundle = response.path("bundle");
      String pageImportId = bundle.path("importId").asText(null);
      JsonNode strings = bundle.path("strings");
      if (!bundle.isObject()
          || pageImportId == null
          || pageImportId.isBlank()
          || !strings.isArray()
          || strings.size() > 100
          || (importId != null && !importId.equals(pageImportId))) {
        throw new CommandException("Source-change search returned an inconsistent bundle");
      }
      importId = pageImportId;
      collection.put("importId", importId);
      request.put("importId", importId);
      for (JsonNode string : strings) {
        String itemId = string.path("itemId").asText(null);
        if (itemId == null || itemId.isBlank() || !itemIds.add(itemId)) {
          throw new CommandException("Source-change search returned missing or duplicate item IDs");
        }
      }
      if (!strings.isEmpty()) bundles.add(bundle);
      scanned += count(response, "scannedSources");
      unchanged += count(response, "unchangedSources");
      JsonNode next = response.get("nextCursor");
      if (next == null || (!next.isNull() && (!next.isTextual() || next.asText().isBlank()))) {
        throw new CommandException("Source-change search returned no valid pagination state");
      }
      if (next.isNull()) break;
      if (!cursors.add(next.asText())) {
        throw new CommandException("Source-change search repeated a cursor before completing");
      }
      // An empty bundle can have more matches. Only nextCursor marks the end.
      request.put("cursor", next.asText());
    }
    collection.put("scannedSources", scanned);
    collection.put("unchangedSources", unchanged);
    collection.put("changedSources", itemIds.size());
    collection.set("itemIds", objectMapper.valueToTree(itemIds));
    writeJson(collection);
  }

  private long count(JsonNode response, String name) {
    JsonNode value = response.path(name);
    if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 0) {
      throw new CommandException("Source-change search returned invalid " + name);
    }
    return value.asLong();
  }
}
