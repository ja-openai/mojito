package com.box.l10n.mojito.service.mcp.textunit;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpToolDescriptor;
import com.box.l10n.mojito.service.mcp.McpToolExecutionException;
import com.box.l10n.mojito.service.mcp.McpToolParameter;
import com.box.l10n.mojito.service.mcp.TypedMcpToolHandler;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** MCP adapter for the UPSERT mode of the existing text-unit batch import API. */
@Component
public class UpsertTextUnitsMcpTool extends TypedMcpToolHandler<UpsertTextUnitsMcpTool.Input> {

  private static final McpToolDescriptor DESCRIPTOR =
      new McpToolDescriptor(
          "text_unit.upsert",
          "Upsert source strings and translations",
          "Preview or apply TextUnitDTO rows on existing assets using the same operation as POST /api/textunitsBatch with mode UPSERT. Requires an admin. dryRun defaults to true. assetId, name, and source are required. A supplied tmTextUnitId is the strict destination identity, not a predecessor; name/source/comment/asset must match. To change source, clear tmTextUnitId, tmTextUnitVariantId, and tmTextUnitCurrentVariantId. For a target update, tmTextUnitVariantId is the expected destination variant. A null target performs no translation write. Explicit status is honored; omitted status means REVIEW_NEEDED, and omitted includedInLocalizedFile means false. Source identities are prepared in translation memory; a later source push activates them in the asset. Integrity checks cannot be bypassed.",
          false,
          true,
          List.of(
              new McpToolParameter(
                  "textUnits",
                  "Existing TextUnitDTO shape, including asset identity, source, and optional locale/target fields. Additional read-only search fields may be included.",
                  true,
                  textUnitsSchema()),
              new McpToolParameter(
                  "dryRun",
                  "Defaults to true, including null. Only false applies the upsert.",
                  false,
                  Boolean.class)));

  private final TextUnitUpsertService service;

  public UpsertTextUnitsMcpTool(
      @Qualifier("fail_on_unknown_properties_false") ObjectMapper objectMapper,
      TextUnitUpsertService service) {
    super(objectMapper, Input.class, DESCRIPTOR);
    this.service = Objects.requireNonNull(service);
  }

  public record Input(List<TextUnitDTO> textUnits, Boolean dryRun) {}

  @Override
  protected void authorizeBeforeInputConversion(JsonNode arguments) {
    service.requireCurrentAdmin();
  }

  @Override
  protected Object execute(Input input) {
    try {
      return service.upsert(input.textUnits(), !Boolean.FALSE.equals(input.dryRun()));
    } catch (ResponseStatusException exception) {
      int status = exception.getStatusCode().value();
      String code =
          switch (status) {
            case 400 -> "TEXT_UNIT_UPSERT_INVALID_ARGUMENT";
            case 403 -> "TEXT_UNIT_UPSERT_FORBIDDEN";
            case 404 -> "TEXT_UNIT_UPSERT_NOT_FOUND";
            case 409 -> "TEXT_UNIT_UPSERT_CONFLICT";
            case 422 -> "TEXT_UNIT_UPSERT_INTEGRITY_FAILED";
            default -> "TEXT_UNIT_UPSERT_REQUEST_FAILED";
          };
      throw new McpToolExecutionException(
          code,
          Objects.requireNonNullElse(exception.getReason(), "Text unit upsert failed"),
          Map.of("status", status));
    }
  }

  private static Map<String, Object> textUnitsSchema() {
    Map<String, Object> fields = new LinkedHashMap<>();
    fields.put("assetId", idSchema(false, "Existing destination asset id."));
    fields.put("name", textSchema(false, "Stable source string key."));
    fields.put("source", textSchema(false, "Exact source text for the destination identity."));
    fields.put("comment", textSchema(true, "Source comment, part of the source identity."));
    fields.put(
        "tmTextUnitId",
        idSchema(true, "Strict existing destination id. Clear when changing source."));
    fields.put(
        "tmTextUnitVariantId",
        idSchema(
            true,
            "Expected destination variant for a target update; clear when creating a source identity."));
    fields.put(
        "tmTextUnitCurrentVariantId",
        idSchema(
            true,
            "Optional expected destination current-row id; clear when creating a source identity."));
    fields.put(
        "localeId",
        idSchema(
            true, "Target locale id, required with a target unless targetLocale is supplied."));
    fields.put(
        "targetLocale",
        textSchema(true, "Target BCP-47 locale. Must agree with localeId when both are supplied."));
    fields.put(
        "target",
        textSchema(
            true, "Explicit desired target. Null or omitted performs no translation write."));
    fields.put("targetComment", textSchema(true, "Desired target comment."));
    fields.put(
        "status",
        textSchema(
            true,
            "Desired status: APPROVED, REVIEW_NEEDED, or TRANSLATION_NEEDED. Null or omitted means REVIEW_NEEDED."));
    fields.put(
        "includedInLocalizedFile",
        Map.of(
            "type",
            "boolean",
            "default",
            false,
            "description",
            "Whether the target is eligible for localized output. Omitted means false."));
    fields.put(
        "repositoryName",
        textSchema(
            true, "Optional exact repository name, verified against the destination asset."));
    fields.put(
        "assetPath",
        textSchema(true, "Optional exact asset path, verified against the destination asset."));
    fields.put("pluralForm", textSchema(true, "Source plural form, when applicable."));
    fields.put(
        "pluralFormOther", textSchema(true, "Source plural-group metadata, when applicable."));
    return Map.of(
        "type",
        "array",
        "minItems",
        1,
        "maxItems",
        TextUnitUpsertService.MAX_TEXT_UNITS,
        "items",
        Map.of(
            "type",
            "object",
            "additionalProperties",
            true,
            "required",
            List.of("assetId", "name", "source"),
            "properties",
            fields));
  }

  private static Map<String, Object> textSchema(boolean nullable, String description) {
    return Map.of(
        "type",
        nullable ? List.of("string", "null") : "string",
        "maxLength",
        TextUnitUpsertService.MAX_TEXT_CHARACTERS,
        "description",
        description);
  }

  private static Map<String, Object> idSchema(boolean nullable, String description) {
    return Map.of(
        "type",
        nullable ? List.of("integer", "null") : "integer",
        "minimum",
        1,
        "description",
        description);
  }
}
