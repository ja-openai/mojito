package com.box.l10n.mojito.service.mcp.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpToolDescriptor;
import com.box.l10n.mojito.service.mcp.McpToolParameter;
import com.box.l10n.mojito.service.mcp.TypedMcpToolHandler;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ImportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public class SaveSourceChangeBundleMcpTool extends TypedMcpToolHandler<ImportRequest> {
  private static final McpToolDescriptor DESCRIPTOR =
      new McpToolDescriptor(
          "source_change.save",
          "Preview or apply source changes",
          "Preview or apply the edited bundle from source_change.export. Requires an administrator. Omitted/null dryRun previews; only literal false applies. Keep importId, itemId and all baseline fields for safe retries. Each source commits independently: inspect every strings status for CONFLICT/INVALID and reviewProject status for FAILED even when the request succeeds. Exact retries replay prior receipts. REUSE explicitly keeps existing translations and their status/inclusion for any source edit without assessing source equivalence; REPLACE saves explicit newTarget as REVIEW_NEEDED and excluded from output; SKIP leaves a locale unwritten. Translation integrity, protection, identity, and freshness checks still apply. Missing and protected translations remain skipped. No automatic AI adaptation, source-file edits, activation, or fallback leveraging. A later source push activates prepared identities. Optional reviewProject routes only exact saved pairs after commits; review failure does not undo source changes.",
          false,
          true,
          List.of(
              new McpToolParameter(
                  "importId",
                  "Import UUID returned by export; retain for retries.",
                  true,
                  Map.of("type", "string", "format", "uuid")),
              new McpToolParameter(
                  "dryRun",
                  "Only literal false applies. Null or omitted previews.",
                  false,
                  Boolean.class),
              new McpToolParameter(
                  "strings",
                  "Edited exported source bundles; preserve all original baseline fields.",
                  true,
                  SourceChangeMcpSupport.stringsSchema()),
              new McpToolParameter(
                  "reviewProject",
                  "Optional dedicated review projects for saved source/locale pairs.",
                  false,
                  SourceChangeMcpSupport.reviewProjectSchema())));
  private final SourceChangeService service;

  public SaveSourceChangeBundleMcpTool(
      @Qualifier("fail_on_unknown_properties_false") ObjectMapper mapper,
      SourceChangeService service) {
    super(mapper, ImportRequest.class, DESCRIPTOR);
    this.service = service;
  }

  @Override
  protected void authorizeBeforeInputConversion(JsonNode arguments) {
    service.requireCurrentAdmin();
    if (arguments != null && arguments.isObject()) {
      JsonNode dryRun = arguments.get("dryRun");
      if (dryRun != null && !dryRun.isNull() && !dryRun.isBoolean()) {
        throw new IllegalArgumentException("dryRun must be a boolean");
      }
    }
  }

  @Override
  protected Object execute(ImportRequest input) {
    return SourceChangeMcpSupport.request(() -> service.save(input));
  }
}
