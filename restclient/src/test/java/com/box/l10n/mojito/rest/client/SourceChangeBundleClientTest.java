package com.box.l10n.mojito.rest.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.resttemplate.AuthenticatedRestTemplate;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.junit.Test;

public class SourceChangeBundleClientTest {
  private final SourceChangeBundleClient client = new SourceChangeBundleClient();
  private final AuthenticatedRestTemplate rest = mock(AuthenticatedRestTemplate.class);

  @Test
  public void exportsThroughTheAuthenticatedClient() {
    client.authenticatedRestTemplate = rest;
    var request = new SourceChangeBundleClient.ExportRequest(List.of(1L, 2L), List.of("fr"));
    JsonNode bundle = new ObjectMapper().createObjectNode().put("importId", "bundle-id");
    when(rest.postForObject("/api/source-change-bundles/export", request, JsonNode.class))
        .thenReturn(bundle);

    assertThat(client.export(List.of(1L, 2L), List.of("fr"))).isSameAs(bundle);
  }

  @Test
  public void sendsTheEntireBundleWithoutDiscardingBaselines() throws Exception {
    client.authenticatedRestTemplate = rest;
    JsonNode bundle =
        new ObjectMapper()
            .readTree(
                """
        {"importId":"bundle-id","dryRun":true,"strings":[{"itemId":"one","source":"old",
          "newSource":"new","translations":[{"locale":"fr","tmTextUnitVariantId":3}]}]}
        """);
    client.save(bundle);

    verify(rest).postForObject("/api/source-change-bundles/save", bundle, JsonNode.class);
  }

  @Test
  public void forwardsSearchPaginationAndReviewFinalizationUnchanged() throws Exception {
    client.authenticatedRestTemplate = rest;
    JsonNode search =
        new ObjectMapper()
            .readTree(
                """
        {"search":{"repositoryIds":[1]},"find":"old","replacement":"new","cursor":"opaque"}
        """);
    JsonNode review =
        new ObjectMapper()
            .readTree(
                """
        {"importId":"bundle-id","itemIds":["one"],"reviewProject":{"name":"Review"},"dryRun":false}
        """);

    client.searchExport(search);
    client.finalizeReview(review);

    verify(rest).postForObject("/api/source-change-bundles/search-export", search, JsonNode.class);
    verify(rest)
        .postForObject("/api/source-change-bundles/finalize-review", review, JsonNode.class);
  }
}
