package com.box.l10n.mojito.service.mcp.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpToolDescriptor;
import com.box.l10n.mojito.service.mcp.McpToolParameter;
import com.box.l10n.mojito.service.mcp.TypedMcpToolHandler;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ExportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public class ExportSourceChangeBundleMcpTool extends TypedMcpToolHandler<ExportRequest> {
  private static final McpToolDescriptor DESCRIPTOR =
      new McpToolDescriptor(
          "source_change.export",
          "Export source-change bundle",
          "Export source strings and current translations by source text-unit IDs obtained from text_unit.search. Requires an administrator. Returns an editable bundle with an import UUID, stable item IDs, and freshness baselines. Change newSource and optionally newTarget/decision, then preview with source_change.save. Do not edit baseline fields. Export does not change data or call AI.",
          true,
          true,
          List.of(
              new McpToolParameter(
                  "tmTextUnitIds",
                  "Source text-unit IDs to export.",
                  true,
                  Map.of(
                      "type",
                      "array",
                      "minItems",
                      1,
                      "maxItems",
                      SourceChangeService.MAX_STRINGS,
                      "uniqueItems",
                      true,
                      "items",
                      Map.of("type", "integer", "minimum", 1))),
              new McpToolParameter(
                  "locales",
                  "Optional configured target locale tags; omit or use an empty list for all configured targets.",
                  false,
                  Map.of(
                      "type",
                      "array",
                      "maxItems",
                      SourceChangeService.MAX_LOCALES,
                      "uniqueItems",
                      true,
                      "items",
                      Map.of("type", "string", "minLength", 1, "maxLength", 64)))));
  private final SourceChangeService service;

  public ExportSourceChangeBundleMcpTool(
      @Qualifier("fail_on_unknown_properties_false") ObjectMapper mapper,
      SourceChangeService service) {
    super(mapper, ExportRequest.class, DESCRIPTOR);
    this.service = service;
  }

  @Override
  protected void authorizeBeforeInputConversion(JsonNode arguments) {
    service.requireCurrentAdmin();
  }

  @Override
  protected Object execute(ExportRequest input) {
    return SourceChangeMcpSupport.request(() -> service.export(input));
  }
}
