package com.box.l10n.mojito.rest.sourcechange;

import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SearchExportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SearchExportResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeSearchService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SearchSourceChangeBundleWS {
  private final SourceChangeSearchService search;

  public SearchSourceChangeBundleWS(SourceChangeSearchService search) {
    this.search = search;
  }

  @PostMapping("/api/source-change-bundles/search-export")
  public SearchExportResult export(@RequestBody SearchExportRequest request) {
    return search.searchExport(request);
  }
}
