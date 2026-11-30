package com.box.l10n.mojito.service.mcp.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpToolDescriptor;
import com.box.l10n.mojito.service.mcp.McpToolParameter;
import com.box.l10n.mojito.service.mcp.TypedMcpToolHandler;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SearchExportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeSearchService;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public class SearchExportSourceChangeBundleMcpTool
    extends TypedMcpToolHandler<SearchExportRequest> {
  private static final McpToolDescriptor DESCRIPTOR =
      new McpToolDescriptor(
          "source_change.search_export",
          "Export source changes from a search",
          "Export one page of distinct matching sources from a Workbench search with a literal, case-sensitive source replacement. Requires an administrator; does not write or call AI. Returns {bundle,nextCursor,scannedSources,unchangedSources}; counts are per page. Repeat with the returned nextCursor and bundle.importId, preserving all other arguments, until nextCursor is null, even when bundle.strings is empty. Gather ALL pages before any apply. Each nonempty bundle can be edited and previewed/applied with source_change.save. Save pages with reviewProject:null, then optionally use source_change.finalize_review once all source items succeed. Search locale filters select sources; exported targets include all configured locales unless locales is explicit. Workbench limit/offset/order do not restrict this export.",
          true,
          true,
          List.of(
              new McpToolParameter(
                  "search",
                  "Workbench /api/textunits/search request body; unsupported fields are rejected.",
                  true,
                  Map.of("type", "object")),
              new McpToolParameter(
                  "find",
                  "Nonempty literal source text to replace, case-sensitive; not a regex.",
                  true,
                  Map.of(
                      "type",
                      "string",
                      "minLength",
                      1,
                      "maxLength",
                      SourceChangeService.MAX_TEXT_CHARACTERS)),
              new McpToolParameter(
                  "replacement",
                  "Literal replacement; may be empty. Translations are left for explicit reuse/adaptation decisions.",
                  true,
                  Map.of("type", "string", "maxLength", SourceChangeService.MAX_TEXT_CHARACTERS)),
              new McpToolParameter(
                  "locales",
                  "Optional configured target locale tags; omit for all configured targets.",
                  false,
                  Map.of(
                      "type",
                      "array",
                      "maxItems",
                      SourceChangeService.MAX_LOCALES,
                      "uniqueItems",
                      true,
                      "items",
                      Map.of("type", "string", "minLength", 1, "maxLength", 64))),
              new McpToolParameter(
                  "importId",
                  "On continuation, copy bundle.importId from the first page.",
                  false,
                  Map.of("type", "string", "format", "uuid")),
              new McpToolParameter(
                  "cursor",
                  "Opaque nextCursor from the previous page; omit for the first page.",
                  false,
                  Map.of("type", "string", "minLength", 1))));

  private final SourceChangeSearchService service;

  public SearchExportSourceChangeBundleMcpTool(
      @Qualifier("fail_on_unknown_properties_false") ObjectMapper mapper,
      SourceChangeSearchService service) {
    super(mapper, SearchExportRequest.class, DESCRIPTOR);
    this.service = service;
  }

  @Override
  protected void authorizeBeforeInputConversion(JsonNode arguments) {
    service.requireCurrentAdmin();
  }

  @Override
  protected Object execute(SearchExportRequest input) {
    return SourceChangeMcpSupport.request(() -> service.searchExport(input));
  }
}
