package com.box.l10n.mojito.service.mcp.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpToolDescriptor;
import com.box.l10n.mojito.service.mcp.McpToolParameter;
import com.box.l10n.mojito.service.mcp.TypedMcpToolHandler;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class SaveSourceChangeBundleMcpTool extends TypedMcpToolHandler<SourceChangeBundle> {
  private static final McpToolDescriptor DESCRIPTOR =
      new McpToolDescriptor(
          "source_change.save",
          "Preview or apply source changes",
          "Prepare source and translation baselines from text_unit.search. Preview the edited bundle, then apply the same payload with dryRun=false. REUSE proposes the donor target and REPLACE proposes newTarget. A missing destination translation can be added. Matching destination text is kept. Different destination text causes a CONFLICT for the whole source. SKIP leaves a locale alone. Integrity failures save the affected target as rejected. Each source commits independently. Inspect CONFLICT or INVALID results and keep importId and itemId for retries. A later source push activates prepared identities.",
          false,
          true,
          List.of(
              new McpToolParameter(
                  "importId",
                  "Generate an import UUID and retain it for retries.",
                  true,
                  Map.of("type", "string", "format", "uuid")),
              new McpToolParameter(
                  "dryRun",
                  "Only literal false applies. Null or omitted previews.",
                  false,
                  Boolean.class),
              new McpToolParameter(
                  "strings",
                  "Edited source items. Copy name from stringId, localeId from the search result locale, and baseline fields from the matching rows. For a missing variant use null status and decision SKIP.",
                  true,
                  SourceChangeMcpSupport.stringsSchema())));
  private final SourceChangeService sourceChangeService;

  public SaveSourceChangeBundleMcpTool(
      ObjectMapper mapper, SourceChangeService sourceChangeService) {
    super(mapper, SourceChangeBundle.class, DESCRIPTOR);
    this.sourceChangeService = sourceChangeService;
  }

  @Override
  protected void authorizeBeforeInputConversion(JsonNode arguments) {
    sourceChangeService.requireCurrentAdmin();
    if (arguments != null
        && arguments.hasNonNull("dryRun")
        && !arguments.get("dryRun").isBoolean()) {
      throw new IllegalArgumentException("dryRun must be a boolean");
    }
  }

  @Override
  protected Object execute(SourceChangeBundle input) {
    return SourceChangeMcpSupport.request(() -> sourceChangeService.save(input));
  }
}
