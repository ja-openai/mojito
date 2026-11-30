package com.box.l10n.mojito.cli.command;

import com.box.l10n.mojito.rest.client.TextUnitClient;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnit;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnitSearchBody;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItem;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import org.springframework.stereotype.Component;

@Component
class SourceChangeBundleReader {
  private final TextUnitClient textUnitClient;
  private final CommandHelper commandHelper;

  SourceChangeBundleReader(TextUnitClient textUnitClient, CommandHelper commandHelper) {
    this.textUnitClient = textUnitClient;
    this.commandHelper = commandHelper;
  }

  void search(TextUnitSearchBody search, Consumer<TextUnit> consumer) {
    int pageSize = 1000;
    search.setLimit(pageSize);
    search.setOrderedByTextUnitId(true);
    for (int offset = 0; ; offset += pageSize) {
      search.setOffset(offset);
      var page = textUnitClient.searchTextUnits(search);
      page.forEach(consumer);
      if (page.size() < pageSize) return;
    }
  }

  List<SourceChangeItem> readItems(
      List<Long> ids, List<String> locales, UnaryOperator<String> editSource) {
    if (locales != null
        && (locales.size() > 250
            || locales.stream().anyMatch(tag -> tag == null || tag.isBlank())
            || new HashSet<>(locales).size() != locales.size())) {
      throw new CommandException("Target locales must be distinct, nonblank tags (up to 250)");
    }
    var items = new ArrayList<SourceChangeItem>();
    var sourceLocales = new HashMap<String, String>();
    for (int start = 0; start < ids.size(); start += 100) {
      var batch = ids.subList(start, Math.min(start + 100, ids.size()));
      var query = new TextUnitSearchBody();
      query.setTmTextUnitIds(batch);
      query.setLocaleTags(locales);
      query.setPluralFormFiltered(false);
      Map<Long, Map<String, TextUnit>> rows = new HashMap<>();
      search(
          query,
          row ->
              rows.computeIfAbsent(row.tmTextUnitId(), id -> new TreeMap<>())
                  .put(row.targetLocale(), row));
      for (var id : batch) {
        var translations = rows.get(id);
        if (translations == null)
          throw new CommandException("No matching source and locales for ID " + id);
        var source = translations.values().iterator().next();
        var sourceLocale =
            sourceLocales.computeIfAbsent(
                source.repositoryName(),
                name -> commandHelper.findRepositoryByName(name).getSourceLocale().getBcp47Tag());
        translations.remove(sourceLocale);
        if (locales != null && !translations.keySet().containsAll(locales)) {
          throw new CommandException("Target locale is not configured for source " + id);
        }
        items.add(
            SourceChangeItem.fromSearchRows(
                List.copyOf(translations.values()), source, editSource.apply(source.source())));
      }
    }
    return items;
  }
}
