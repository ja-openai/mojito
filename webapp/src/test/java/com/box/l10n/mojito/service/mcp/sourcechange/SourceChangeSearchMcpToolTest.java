package com.box.l10n.mojito.service.mcp.sourcechange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpServerService;
import com.box.l10n.mojito.service.mcp.McpToolRegistry;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ImportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ReviewResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SearchExportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SearchExportResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReviewFinalizeService;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReviewFinalizeService.FinalizeReviewRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeSearchService;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeSearchMcpToolTest {
  private final ObjectMapper mapper = ObjectMapper.withNoFailOnUnknownProperties();
  private final SourceChangeSearchService searchService = mock(SourceChangeSearchService.class);
  private final SourceChangeService service = mock(SourceChangeService.class);
  private final SourceChangeReviewFinalizeService reviewService =
      mock(SourceChangeReviewFinalizeService.class);
  private final SearchExportSourceChangeBundleMcpTool search =
      new SearchExportSourceChangeBundleMcpTool(mapper, searchService);
  private final FinalizeSourceChangeReviewMcpTool review =
      new FinalizeSourceChangeReviewMcpTool(mapper, reviewService, service);
  private final McpServerService server =
      new McpServerService(new McpToolRegistry(List.of(search, review)));

  @Test
  public void searchAuthorizesAndPreservesFullSearchScopeAndEmptyPageContinuation()
      throws Exception {
    when(searchService.searchExport(any()))
        .thenReturn(
            new SearchExportResult(
                new ImportRequest("import-id", true, List.of(), null), "next", 100, 100));

    var result =
        search.call(
            mapper.readTree(
                """
        {"search":{"repositoryIds":[1],"localeTags":["fr"],"textSearch":{"predicates":[{"field":"source","searchType":"CONTAINS","value":"ready"}]}},
        "find":"'","replacement":"’","locales":["fr","de"],"importId":"import-id","cursor":"prior"}
        """));

    var request = ArgumentCaptor.forClass(SearchExportRequest.class);
    var order = inOrder(searchService);
    order.verify(searchService).requireCurrentAdmin();
    order.verify(searchService).searchExport(request.capture());
    assertThat(request.getValue().search().at("/textSearch/predicates/0/value").asText())
        .isEqualTo("ready");
    assertThat(request.getValue().locales()).containsExactly("fr", "de");
    assertThat(request.getValue().cursor()).isEqualTo("prior");
    assertThat(result.structuredContent().at("/bundle/strings")).isEmpty();
    assertThat(result.structuredContent().path("nextCursor").asText()).isEqualTo("next");
    assertThat(result.structuredContent().path("unchangedSources").asInt()).isEqualTo(100);
    assertThat(search.descriptor().readOnly()).isTrue();
    assertThat(search.descriptor().description())
        .contains("ALL pages", "even when bundle.strings is empty");
  }

  @Test
  public void searchMapsInvalidScopeAndCursorErrors() throws Exception {
    when(searchService.searchExport(any()))
        .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cursor scope changed"));

    var result =
        search.call(mapper.readTree("{\"search\":{},\"find\":\"old\",\"replacement\":\"new\"}"));

    assertThat(result.error()).isTrue();
    assertThat(result.structuredContent().path("code").asText())
        .isEqualTo("SOURCE_CHANGE_INVALID_ARGUMENT");
    assertThat(result.structuredContent().at("/details/status").asInt()).isEqualTo(400);
  }

  @Test
  public void finalizePassesNullDryRunThroughForSafeDefaultAndPreservesPartialProjects()
      throws Exception {
    when(reviewService.finalizeReview(any()))
        .thenReturn(new ReviewResult("FAILED", List.of(7L), "Second project failed"));

    var result =
        review.call(
            mapper.readTree(
                """
        {"importId":"import-id","itemIds":["one","two"],"reviewProject":{"name":"Punctuation review"}}
        """));

    var request = ArgumentCaptor.forClass(FinalizeReviewRequest.class);
    var order = inOrder(service, reviewService);
    order.verify(service).requireCurrentAdmin();
    order.verify(reviewService).finalizeReview(request.capture());
    assertThat(request.getValue().dryRun()).isNull();
    assertThat(request.getValue().itemIds()).containsExactly("one", "two");
    assertThat(result.structuredContent().path("status").asText()).isEqualTo("FAILED");
    assertThat(result.structuredContent().path("projectIds").get(0).asLong()).isEqualTo(7L);
    assertThat(review.descriptor().readOnly()).isFalse();
    assertThat(review.descriptor().dryRunByDefault()).isTrue();
  }

  @Test
  public void finalizeOnlyAcceptsLiteralBooleanApply() throws Exception {
    when(reviewService.finalizeReview(any()))
        .thenReturn(new ReviewResult("CREATED", List.of(7L), null));
    var input =
        mapper.readTree(
            """
        {"importId":"import-id","itemIds":["one"],"reviewProject":{"name":"Review"},"dryRun":false}
        """);
    review.call(input);
    var request = ArgumentCaptor.forClass(FinalizeReviewRequest.class);
    verify(reviewService).finalizeReview(request.capture());
    assertThat(request.getValue().dryRun()).isFalse();
    for (String invalid : List.of("\"false\"", "0")) {
      assertThat(
              server
                  .callTool(
                      "source_change.finalize_review",
                      mapper.readTree("{\"dryRun\":" + invalid + "}"))
                  .error())
          .isTrue();
    }
    verify(reviewService).finalizeReview(any());
  }

  @Test
  public void bothToolsAuthorizeBeforeConvertingMalformedInput() {
    when(searchService.requireCurrentAdmin())
        .thenThrow(new AccessDeniedException("Admin role required"));
    when(service.requireCurrentAdmin()).thenThrow(new AccessDeniedException("Admin role required"));
    for (String tool : List.of("source_change.search_export", "source_change.finalize_review")) {
      var result =
          server.callTool(
              tool,
              mapper.createObjectNode().put("itemIds", "malformed").put("locales", "malformed"));
      assertThat(result.error()).isTrue();
      assertThat(result.message()).isEqualTo("Admin role required");
    }
    verify(searchService, never()).searchExport(any());
    verify(reviewService, never()).finalizeReview(any());
  }
}
