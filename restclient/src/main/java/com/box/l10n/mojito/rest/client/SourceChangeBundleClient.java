package com.box.l10n.mojito.rest.client;

import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeSaveResult;
import org.springframework.stereotype.Component;

@Component
public class SourceChangeBundleClient extends BaseClient {
  @Override
  public String getEntityName() {
    return "source-change-bundles";
  }

  public SourceChangeSaveResult save(SourceChangeBundle bundle) {
    return authenticatedRestTemplate.postForObject(
        getBasePathForEntity() + "/save", bundle, SourceChangeSaveResult.class);
  }
}
