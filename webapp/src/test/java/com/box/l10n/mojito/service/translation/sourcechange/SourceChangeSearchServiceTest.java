package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcherParameters;
import com.box.l10n.mojito.service.tm.search.UsedFilter;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeSearchServiceTest {
  private final SourceChangeService bundles = mock(SourceChangeService.class);
  private final TextUnitSearcher searcher = mock(TextUnitSearcher.class);
  private final ObjectMapper mapper = new ObjectMapper();
  private final SourceChangeSearchService service =
      new SourceChangeSearchService(bundles, searcher, new SourceChangeJson(mapper));
  private final User user = new User();
  private final String importId = "b049b602-a044-4a20-9b1c-b581d1e3ea64";

  private void setup(List<Long> candidates) {
    user.setId(7L);
    user.setEnabled(true);
    when(bundles.requireCurrentAdmin()).thenReturn(user);
    when(searcher.maxMatchingSourceId(any()))
        .thenReturn(candidates.isEmpty() ? null : candidates.getLast());
    when(searcher.searchSourceIds(any(), anyLong(), anyLong(), anyInt()))
        .thenAnswer(
            call ->
                candidates.stream()
                    .filter(id -> id > call.<Long>getArgument(1) && id <= call.<Long>getArgument(2))
                    .limit(call.<Integer>getArgument(3))
                    .toList());
    when(bundles.export(any()))
        .thenAnswer(
            call -> {
              ExportRequest request = call.getArgument(0);
              return new ImportRequest(
                  "discarded-export-id",
                  true,
                  request.tmTextUnitIds().stream().map(this::source).toList(),
                  null);
            });
  }

  private SourceBundle source(long id) {
    var target =
        new Translation(
            20L,
            "fr",
            id + 1000,
            id + 2000,
            "Prêt",
            null,
            com.box.l10n.mojito.entity.TMTextUnitVariant.Status.APPROVED,
            true,
            TranslationUpdatePolicy.NORMAL,
            "Prêt",
            Decision.REUSE);
    return new SourceBundle(
        "source:" + id,
        id,
        2L,
        "messages.json",
        "example-project",
        "key." + id,
        "It's ready",
        "Context",
        null,
        null,
        "It's ready",
        List.of(target));
  }

  private JsonNode search() {
    return mapper.readTreeUnchecked(
        "{\"repositoryIds\":[1],\"localeTags\":[\"fr\"],\"limit\":10,\"offset\":90,\"usedFilter\":\"USED\"}");
  }

  private SearchExportRequest request(
      JsonNode search, String find, String replacement, String cursor) {
    return new SearchExportRequest(search, find, replacement, null, importId, cursor);
  }

  @Test
  public void traversesEveryDistinctSourceBeyondVisiblePageWithOneStableImport() {
    setup(LongStream.rangeClosed(1, 205).boxed().toList());
    var all = new ArrayList<Long>();
    String cursor = null;
    int scanned = 0;
    int calls = 0;
    do {
      var result = service.searchExport(request(search(), "'", "’", cursor));
      calls++;
      assertThat(result.bundle().importId()).isEqualTo(importId);
      assertThat(result.bundle().strings()).hasSizeLessThanOrEqualTo(100);
      all.addAll(result.bundle().strings().stream().map(SourceBundle::tmTextUnitId).toList());
      assertThat(result.bundle().strings())
          .allMatch(
              source ->
                  source.newSource().equals("It’s ready")
                      && source.source().equals("It's ready")
                      && source.translations().getFirst().newTarget().equals("Prêt"));
      scanned += result.scannedSources();
      cursor = result.nextCursor();
    } while (cursor != null);
    assertThat(calls).isEqualTo(3);
    assertThat(scanned).isEqualTo(205);
    assertThat(all)
        .containsExactlyElementsOf(LongStream.rangeClosed(1, 205).boxed().toList())
        .doesNotHaveDuplicates();
    verify(searcher, times(1)).maxMatchingSourceId(any());
    var parameters = ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(searcher, times(3)).searchSourceIds(parameters.capture(), anyLong(), eq(205L), eq(101));
    assertThat(parameters.getAllValues())
        .allMatch(
            filter ->
                filter.getLimit() == null
                    && filter.getOffset() == null
                    && filter.getRepositoryIds().equals(List.of(1L))
                    && filter.getLocaleTags().equals(List.of("fr"))
                    && filter.getUsedFilter() == UsedFilter.USED
                    && !filter.isRootLocaleExcluded());
    verify(bundles, times(3)).export(argThat(export -> export.locales() == null));
    verify(bundles, never()).save(any());
  }

  @Test
  public void targetSearchSelectsSourcesButLiteralReplacementOnlyProposesNewSourceText() {
    setup(List.of(1L));
    var scope =
        mapper.readTreeUnchecked(
            "{\"repositoryIds\":[1],\"localeTags\":[\"fr\"],\"target\":\"Prêt\",\"searchType\":\"EXACT\"}");
    var result = service.searchExport(request(scope, "'", "’", null));
    var filter = ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(searcher).searchSourceIds(filter.capture(), eq(0L), eq(1L), eq(101));
    assertThat(filter.getValue().getTarget()).isEqualTo("Prêt");
    assertThat(filter.getValue().getSource()).isNull();
    var source = result.bundle().strings().getFirst();
    assertThat(source.source()).isEqualTo("It's ready");
    assertThat(source.newSource()).isEqualTo("It’s ready");
    assertThat(source.translations()).isEqualTo(source(1).translations());
    verify(bundles, never()).save(any());
  }

  @Test
  public void unchangedPageStillReturnsCursorAndCaseSensitiveReplacementIsLiteral() {
    setup(LongStream.rangeClosed(1, 101).boxed().toList());
    var result = service.searchExport(request(search(), "NOT PRESENT", "new", null));
    assertThat(result.bundle().strings()).isEmpty();
    assertThat(result.nextCursor()).isNotNull();
    assertThat(result.scannedSources()).isEqualTo(100);
    assertThat(result.unchangedSources()).isEqualTo(100);
    assertThat(service.searchExport(request(search(), "IT'S", "changed", null)).bundle().strings())
        .isEmpty();
    var literal = service.searchExport(request(search(), "'", "$1\\value", null));
    assertThat(literal.bundle().strings().getFirst().newSource()).isEqualTo("It$1\\values ready");
  }

  @Test
  public void cursorRejectsSearchTransformOwnerAndImportChangesButIgnoresDisplayPaging() {
    setup(LongStream.rangeClosed(1, 101).boxed().toList());
    var first = service.searchExport(request(search(), "'", "’", null));
    assertThatThrownBy(() -> service.searchExport(request(search(), "'", "x", first.nextCursor())))
        .isInstanceOf(ResponseStatusException.class);
    JsonNode other =
        mapper.readTreeUnchecked(
            "{\"repositoryIds\":[2],\"localeTags\":[\"fr\"],\"usedFilter\":\"USED\"}");
    assertThatThrownBy(() -> service.searchExport(request(other, "'", "’", first.nextCursor())))
        .isInstanceOf(ResponseStatusException.class);
    var differentImport =
        new SearchExportRequest(
            search(), "'", "’", null, "c049b602-a044-4a20-9b1c-b581d1e3ea64", first.nextCursor());
    assertThatThrownBy(() -> service.searchExport(differentImport))
        .isInstanceOf(ResponseStatusException.class);
    user.setId(8L);
    assertThatThrownBy(() -> service.searchExport(request(search(), "'", "’", first.nextCursor())))
        .isInstanceOf(ResponseStatusException.class);
    user.setId(7L);
    var page = (com.fasterxml.jackson.databind.node.ObjectNode) search();
    page.put("limit", 1).put("offset", 10000).put("orderedByTextUnitId", true);
    assertThat(service.searchExport(request(page, "'", "’", first.nextCursor())).scannedSources())
        .isEqualTo(1);
  }

  @Test
  public void invalidOrUnsupportedFiltersNeverBroadenScope() {
    setup(List.of(1L));
    for (String bad :
        List.of(
            "{}",
            "{\"repositoryIds\":[1],\"unknownFilter\":true}",
            "{\"repositoryIds\":[1],\"pluralFormFiltered\":\"false\"}",
            "{\"repositoryIds\":[1.5]}",
            "{\"repositoryIds\":[null]}",
            "{\"repositoryIds\":[1],\"textSearch\":{\"predicates\":[{\"field\":\"unknown\",\"value\":\"x\"}]}}")) {
      assertThatThrownBy(
              () -> service.searchExport(request(mapper.readTreeUnchecked(bad), "a", "b", null)))
          .as(bad)
          .isInstanceOf(ResponseStatusException.class);
    }
    verifyNoInteractions(searcher);
    verify(bundles, never()).export(any());
  }

  @Test
  public void oversizedReplacementAndMalformedCursorFailWithoutSaving() {
    setup(List.of(1L));
    assertThatThrownBy(
            () -> service.searchExport(request(search(), "'", "x".repeat(100_000), null)))
        .isInstanceOf(ResponseStatusException.class);
    for (String cursor : List.of("invalid", "bnVsbA", "e30")) {
      assertThatThrownBy(() -> service.searchExport(request(search(), "'", "’", cursor)))
          .isInstanceOf(ResponseStatusException.class);
    }
    verify(bundles, never()).save(any());
  }

  @Test
  public void authorizationPrecedesParsingAndEmptySearchHasExplicitCompletion() {
    when(bundles.requireCurrentAdmin()).thenThrow(new AccessDeniedException("admin"));
    assertThatThrownBy(() -> service.searchExport(null)).isInstanceOf(AccessDeniedException.class);
    verifyNoInteractions(searcher);
    reset(bundles);
    setup(List.of());
    var result = service.searchExport(request(search(), "'", "’", null));
    assertThat(result.bundle().strings()).isEmpty();
    assertThat(result.scannedSources()).isZero();
    assertThat(result.nextCursor()).isNull();
  }
}
