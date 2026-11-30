package com.box.l10n.mojito.cli.command;

import com.beust.jcommander.Parameter;
import com.beust.jcommander.Parameters;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnitSearchBody;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItem;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

@Component
@Scope("prototype")
@Parameters(
    commandNames = {"source-change-search-export"},
    commandDescription =
        "Export all matching sources with literal replacement into editable bundles")
public class SourceChangeSearchExportCommand extends SourceChangeBundleCommandSupport {

  @Autowired SourceChangeBundleReader sourceChangeBundleReader;

  record SearchExportInput(
      TextUnitSearchBody search,
      String find,
      String replacement,
      List<String> locales,
      UUID importId) {
    String replace(String source) {
      long occurrences = StringUtils.countMatches(source, find);
      if (source.length() + occurrences * (replacement.length() - find.length()) > 100_000)
        throw new CommandException("Replacement would exceed the source text limit");
      return source.replace(find, replacement);
    }
  }

  @Parameter(
      names = {"--input", "-i"},
      required = true,
      description = "JSON request with search, find, replacement, and optional target locales")
  String inputParam;

  @Override
  protected void execute() {
    preserveInput(inputParam);
    var input = readInput(inputParam, SearchExportInput.class);
    if (input.search() == null
        || input.find() == null
        || input.find().isEmpty()
        || input.replacement() == null
        || input.find().equals(input.replacement())) {
      throw new CommandException(
          "Provide a search, nonempty find text, and a different replacement");
    }
    String importId = (input.importId() == null ? UUID.randomUUID() : input.importId()).toString();
    var scanned = new LinkedHashSet<Long>();
    var changed = new ArrayList<Long>();
    sourceChangeBundleReader.search(
        input.search(),
        row -> {
          if (scanned.add(row.tmTextUnitId()) && row.source().contains(input.find()))
            changed.add(row.tmTextUnitId());
        });
    var items = sourceChangeBundleReader.readItems(changed, input.locales(), input::replace);
    var bundles = new ArrayList<SourceChangeBundle>();
    var batch = new ArrayList<SourceChangeItem>();
    long batchSize = 0;
    for (var item : items) {
      int size = objectMapper.writeValueAsStringUnchecked(item).length();
      if (!batch.isEmpty() && (batch.size() == 100 || batchSize + size > 4_000_000)) {
        bundles.add(new SourceChangeBundle(importId, true, List.copyOf(batch)));
        batch.clear();
        batchSize = 0;
      }
      batch.add(item);
      batchSize += size;
    }
    if (!batch.isEmpty()) bundles.add(new SourceChangeBundle(importId, true, batch));
    writeJson(
        new BundleCollection(
            importId,
            bundles,
            items.stream().map(SourceChangeItem::itemId).toList(),
            (long) scanned.size(),
            (long) scanned.size() - changed.size(),
            (long) changed.size(),
            null,
            null));
  }
}
