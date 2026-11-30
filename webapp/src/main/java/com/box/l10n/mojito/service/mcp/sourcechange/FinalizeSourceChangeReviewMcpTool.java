package com.box.l10n.mojito.service.mcp.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpToolDescriptor;
import com.box.l10n.mojito.service.mcp.McpToolParameter;
import com.box.l10n.mojito.service.mcp.TypedMcpToolHandler;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReviewFinalizeService;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReviewFinalizeService.FinalizeReviewRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

@Component
public class FinalizeSourceChangeReviewMcpTool extends TypedMcpToolHandler<FinalizeReviewRequest> {
  private static final McpToolDescriptor DESCRIPTOR =
      new McpToolDescriptor(
          "source_change.finalize_review",
          "Create review projects for saved source changes",
          "After saving every page of a source-change import with reviewProject:null, create optional review projects for its exact saved source/locale pairs. Requires an administrator and the current user's successful receipts. Send ALL itemIds from the completed export; missing or extra receipts conflict. Omitted/null dryRun previews against already-saved receipts; only literal dryRun:false creates projects. Sources must already be applied even for this review preview. An identical retry reuses successful projects. Inspect status and projectIds: FAILED can coexist with projects created before a later failure.",
          false,
          true,
          List.of(
              new McpToolParameter(
                  "importId",
                  "Import UUID shared by all saved pages.",
                  true,
                  Map.of("type", "string", "format", "uuid")),
              new McpToolParameter(
                  "itemIds",
                  "Complete item ID set from every exported source page.",
                  true,
                  Map.of(
                      "type",
                      "array",
                      "minItems",
                      1,
                      "maxItems",
                      SourceChangeReviewFinalizeService.MAX_REVIEW_ITEMS,
                      "uniqueItems",
                      true,
                      "items",
                      Map.of("type", "string", "minLength", 1, "maxLength", 128))),
              new McpToolParameter(
                  "reviewProject",
                  "Review project name and optional locales, team, due date, and assignment.",
                  true,
                  SourceChangeMcpSupport.reviewProjectSchema()),
              new McpToolParameter(
                  "dryRun",
                  "Defaults to preview; only literal false creates review projects.",
                  false,
                  Map.of("type", List.of("boolean", "null"), "default", true))));

  private final SourceChangeReviewFinalizeService finalizeService;
  private final SourceChangeService sourceChangeService;

  public FinalizeSourceChangeReviewMcpTool(
      @Qualifier("fail_on_unknown_properties_false") ObjectMapper mapper,
      SourceChangeReviewFinalizeService finalizeService,
      SourceChangeService sourceChangeService) {
    super(mapper, FinalizeReviewRequest.class, DESCRIPTOR);
    this.finalizeService = finalizeService;
    this.sourceChangeService = sourceChangeService;
  }

  @Override
  protected void authorizeBeforeInputConversion(JsonNode arguments) {
    sourceChangeService.requireCurrentAdmin();
    if (arguments != null
        && arguments.hasNonNull("dryRun")
        && !arguments.get("dryRun").isBoolean()) {
      throw new IllegalArgumentException("dryRun must be a boolean or null");
    }
  }

  @Override
  protected Object execute(FinalizeReviewRequest input) {
    return SourceChangeMcpSupport.request(() -> finalizeService.finalizeReview(input));
  }
}
