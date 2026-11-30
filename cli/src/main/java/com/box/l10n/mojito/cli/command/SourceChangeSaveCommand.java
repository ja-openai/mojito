package com.box.l10n.mojito.cli.command;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItem;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItemStatus;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeSaveResult;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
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

  @JsonInclude(JsonInclude.Include.NON_NULL)
  private record CollectionReceipts(
      String importId, boolean dryRun, List<SourceChangeSaveResult> bundles, String error) {}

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
    var file = readInput(inputParam, ObjectNode.class);
    if (file.has("bundles")) {
      if (file.has("itemIds") && !file.get("itemIds").isArray()) {
        throw new CommandException("Collection itemIds must be an array");
      }
      saveCollection(decode(file, BundleCollection.class));
    } else {
      var request = withInvocationMode(decode(file, SourceChangeBundle.class));
      var result = sourceChangeBundleClient.save(request);
      writeJson(result);
      if (!matchesRequest(request, result) || hasFailures(result))
        throw new CommandWithExitStatusException(PARTIAL_FAILURE_EXIT_CODE);
    }
  }

  // Only --apply on this invocation authorizes writes, regardless of the saved file's mode.
  private SourceChangeBundle withInvocationMode(SourceChangeBundle bundle) {
    return new SourceChangeBundle(bundle.importId(), !applyParam, bundle.strings());
  }

  private void saveCollection(BundleCollection collection) {
    String importId = collection.importId();
    if (importId == null || importId.isBlank() || collection.bundles() == null) {
      throw new CommandException("Bundle collection requires importId and bundles array");
    }
    if (collection.format() != null && !"source-change-batch-v1".equals(collection.format())) {
      throw new CommandException("Unknown source-change collection format");
    }
    Set<String> itemIds = new LinkedHashSet<>();
    // Check every page before applying the first one.
    for (var bundle : collection.bundles()) {
      if (bundle == null
          || !importId.equals(bundle.importId())
          || bundle.strings() == null
          || bundle.strings().isEmpty()
          || bundle.strings().size() > 100) {
        throw new CommandException(
            "Collection bundles must share importId and contain 1–100 strings");
      }
      for (var source : bundle.strings()) {
        if (source == null
            || source.itemId() == null
            || source.itemId().isBlank()
            || !itemIds.add(source.itemId())) {
          throw new CommandException("Collection item IDs must be present and unique");
        }
      }
    }
    if ((collection.format() != null && collection.itemIds() == null)
        || (collection.itemIds() != null
            && (collection.itemIds().size() != itemIds.size()
                || !itemIds.equals(new LinkedHashSet<>(collection.itemIds()))))
        || (collection.changedSources() != null && collection.changedSources() != itemIds.size())) {
      throw new CommandException(
          "Collection itemIds and changed count must match all bundled source items");
    }
    var receipts = new ArrayList<SourceChangeSaveResult>();
    boolean failures = false;
    String error = null;
    for (var bundle : collection.bundles()) {
      var request = withInvocationMode(bundle);
      try {
        var result = sourceChangeBundleClient.save(request);
        receipts.add(result);
        if (!matchesRequest(request, result)) {
          error =
              "Source page response was incomplete or did not match the request. No further"
                  + " requests were sent; retain these receipts and retry the same collection.";
          break;
        }
        failures |= hasFailures(result);
      } catch (RestClientException exception) {
        error =
            "Source page request failed; retry the same collection to recover any committed items: "
                + exception.getMessage();
        break;
      }
    }
    writeJson(new CollectionReceipts(importId, !applyParam, receipts, error));
    if (failures || error != null)
      throw new CommandWithExitStatusException(PARTIAL_FAILURE_EXIT_CODE);
  }

  private static boolean matchesRequest(SourceChangeBundle request, SourceChangeSaveResult result) {
    if (result == null
        || !Objects.equals(request.importId(), result.importId())
        || !Objects.equals(request.dryRun(), result.dryRun())
        || request.strings() == null
        || result.strings() == null
        || request.strings().size() != result.strings().size()) return false;
    var expected = new LinkedHashSet<String>();
    for (SourceChangeItem source : request.strings()) {
      if (source == null || source.itemId() == null || !expected.add(source.itemId())) return false;
    }
    for (var item : result.strings()) {
      if (item == null || !expected.remove(item.itemId())) return false;
    }
    return expected.isEmpty();
  }

  static boolean hasFailures(SourceChangeSaveResult result) {
    if (result == null || result.strings() == null || result.strings().isEmpty()) return true;
    var expected =
        result.dryRun() ? SourceChangeItemStatus.PREVIEWED : SourceChangeItemStatus.APPLIED;
    for (var item : result.strings()) {
      if (item == null) return true;
      if (item.status() != expected && item.status() != SourceChangeItemStatus.REPLAYED)
        return true;
    }
    return false;
  }
}
