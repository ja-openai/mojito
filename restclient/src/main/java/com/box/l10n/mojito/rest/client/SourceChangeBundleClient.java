package com.box.l10n.mojito.rest.client;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.stereotype.Component;

/** Transfers editable source bundles without discarding their freshness baselines. */
@Component
public class SourceChangeBundleClient extends BaseClient {

  public record ExportRequest(List<Long> tmTextUnitIds, List<String> locales) {}

  @Override
  public String getEntityName() {
    return "source-change-bundles";
  }

  public JsonNode export(List<Long> tmTextUnitIds, List<String> locales) {
    return authenticatedRestTemplate.postForObject(
        getBasePathForEntity() + "/export",
        new ExportRequest(tmTextUnitIds, locales),
        JsonNode.class);
  }

  public JsonNode save(JsonNode bundle) {
    return authenticatedRestTemplate.postForObject(
        getBasePathForEntity() + "/save", bundle, JsonNode.class);
  }

  public JsonNode searchExport(JsonNode request) {
    return authenticatedRestTemplate.postForObject(
        getBasePathForEntity() + "/search-export", request, JsonNode.class);
  }

  public JsonNode finalizeReview(JsonNode request) {
    return authenticatedRestTemplate.postForObject(
        getBasePathForEntity() + "/finalize-review", request, JsonNode.class);
  }
}
