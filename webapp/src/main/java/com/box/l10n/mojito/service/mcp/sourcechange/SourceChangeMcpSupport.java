package com.box.l10n.mojito.service.mcp.sourcechange;

import com.box.l10n.mojito.service.mcp.McpToolExecutionException;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.web.server.ResponseStatusException;

final class SourceChangeMcpSupport {
  private SourceChangeMcpSupport() {}

  static Object request(Supplier<Object> request) {
    try {
      return request.get();
    } catch (ResponseStatusException exception) {
      int status = exception.getStatusCode().value();
      String suffix =
          switch (status) {
            case 400 -> "INVALID_ARGUMENT";
            case 403 -> "FORBIDDEN";
            case 404 -> "NOT_FOUND";
            case 409 -> "CONFLICT";
            case 422 -> "INTEGRITY_FAILED";
            default -> "REQUEST_FAILED";
          };
      throw new McpToolExecutionException(
          "SOURCE_CHANGE_" + suffix,
          Objects.requireNonNullElse(exception.getReason(), "Source-change request failed"),
          Map.of("status", status));
    }
  }

  static Map<String, Object> stringsSchema() {
    Map<String, Object> source = new LinkedHashMap<>();
    source.put(
        "itemId",
        Map.of(
            "type",
            "string",
            "minLength",
            1,
            "maxLength",
            128,
            "pattern",
            "^(?!review:)[A-Za-z0-9][A-Za-z0-9:_.-]{0,127}$"));
    source.put("tmTextUnitId", id(false));
    source.put("assetId", id(false));
    for (String field : List.of("assetPath", "repositoryName", "name", "source", "newSource")) {
      source.put(field, text(false));
    }
    for (String field : List.of("comment", "pluralForm", "pluralFormOther")) {
      source.put(field, text(true));
    }
    Map<String, Object> translation = new LinkedHashMap<>();
    translation.put("localeId", id(false));
    translation.put("locale", text(false));
    translation.put("tmTextUnitCurrentVariantId", id(true));
    translation.put("tmTextUnitVariantId", id(true));
    for (String field : List.of("target", "targetComment", "newTarget")) {
      translation.put(field, text(true));
    }
    translation.put(
        "status",
        Map.of(
            "type",
            List.of("string", "null"),
            "enum",
            java.util.Arrays.asList("TRANSLATION_NEEDED", "REVIEW_NEEDED", "APPROVED", null)));
    translation.put("includedInLocalizedFile", Map.of("type", "boolean"));
    translation.put(
        "updatePolicy",
        Map.of("type", "string", "enum", List.of("NORMAL", "PRESERVE", "READ_ONLY")));
    translation.put(
        "decision", Map.of("type", "string", "enum", List.of("REUSE", "REPLACE", "SKIP")));
    List<String> requiredTranslationFields = List.copyOf(translation.keySet());
    translation.put(
        "statusPolicy",
        Map.of(
            "type",
            List.of("string", "null"),
            "enum",
            java.util.Arrays.asList("KEEP", "NEEDS_REVIEW", "ACCEPTED", null),
            "description",
            "Prepared translation status, independent of the original status baseline. Null or omitted keeps status for REUSE and uses NEEDS_REVIEW for REPLACE. Integrity failures always become Rejected and excluded."));
    source.put(
        "translations",
        Map.of(
            "type",
            "array",
            "maxItems",
            SourceChangeService.MAX_LOCALES,
            "items",
            Map.of(
                "type",
                "object",
                "properties",
                translation,
                "required",
                requiredTranslationFields,
                "additionalProperties",
                false)));
    List<String> requiredSourceFields = List.copyOf(source.keySet());
    source.put(
        "existingTranslationPolicy",
        Map.of(
            "type", List.of("string", "null"),
            "enum", java.util.Arrays.asList("KEEP_EXISTING", "OVERWRITE", null),
            "description",
                "Keep existing destination translations by default, or explicitly overwrite with prepared translations. Protection rules still apply."));
    source.put(
        "destinationFingerprint",
        Map.of(
            "type",
            List.of("string", "null"),
            "maxLength",
            64,
            "description",
            "Copy this value from the matching preview source result before apply. Required for OVERWRITE; detects destination changes since preview. Retain unchanged for retries."));
    return Map.of(
        "type",
        "array",
        "minItems",
        1,
        "maxItems",
        SourceChangeService.MAX_STRINGS,
        "items",
        Map.of(
            "type",
            "object",
            "properties",
            source,
            "required",
            requiredSourceFields,
            "additionalProperties",
            false));
  }

  static Map<String, Object> reviewProjectSchema() {
    return Map.of(
        "type",
        List.of("object", "null"),
        "properties",
        Map.of(
            "name", Map.of("type", "string", "minLength", 1, "maxLength", 255),
            "locales",
                Map.of(
                    "type",
                    List.of("array", "null"),
                    "maxItems",
                    SourceChangeService.MAX_LOCALES,
                    "uniqueItems",
                    true,
                    "items",
                    Map.of("type", "string", "minLength", 1, "maxLength", 64)),
            "teamId", id(true),
            "dueDate", Map.of("type", List.of("string", "null"), "format", "date-time"),
            "assignTranslator", Map.of("type", List.of("boolean", "null"))),
        "required",
        List.of("name"),
        "additionalProperties",
        false);
  }

  private static Map<String, Object> text(boolean nullable) {
    return Map.of(
        "type",
        nullable ? List.of("string", "null") : "string",
        "maxLength",
        SourceChangeService.MAX_TEXT_CHARACTERS);
  }

  private static Map<String, Object> id(boolean nullable) {
    return Map.of("type", nullable ? List.of("integer", "null") : "integer", "minimum", 1);
  }
}
