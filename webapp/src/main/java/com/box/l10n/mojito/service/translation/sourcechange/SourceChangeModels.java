package com.box.l10n.mojito.service.translation.sourcechange;

import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.ZonedDateTime;
import java.util.List;

/** Shared wire contract for exporting, previewing, and applying source-change bundles. */
public final class SourceChangeModels {
  private SourceChangeModels() {}

  public enum Decision {
    REUSE,
    REPLACE,
    SKIP
  }

  public enum ItemStatus {
    PREVIEWED,
    APPLIED,
    REPLAYED,
    CONFLICT,
    INVALID
  }

  public record ExportRequest(List<Long> tmTextUnitIds, List<String> locales) {}

  public record SearchExportRequest(
      JsonNode search,
      String find,
      String replacement,
      List<String> locales,
      String importId,
      String cursor) {}

  public record SearchExportResult(
      ImportRequest bundle, String nextCursor, int scannedSources, int unchangedSources) {}

  public record ImportRequest(
      String importId,
      Boolean dryRun,
      List<SourceBundle> strings,
      ReviewProjectOptions reviewProject) {}

  public record SourceBundle(
      String itemId,
      Long tmTextUnitId,
      Long assetId,
      String assetPath,
      String repositoryName,
      String name,
      String source,
      String comment,
      String pluralForm,
      String pluralFormOther,
      String newSource,
      List<Translation> translations) {}

  public record Translation(
      Long localeId,
      String locale,
      Long tmTextUnitCurrentVariantId,
      Long tmTextUnitVariantId,
      String target,
      String targetComment,
      Status status,
      boolean includedInLocalizedFile,
      TranslationUpdatePolicy updatePolicy,
      String newTarget,
      Decision decision) {}

  public record ReviewProjectOptions(
      String name,
      List<String> locales,
      Long teamId,
      ZonedDateTime dueDate,
      Boolean assignTranslator) {}

  public record Result(
      String importId, boolean dryRun, List<SourceResult> strings, ReviewResult reviewProject) {}

  public record SourceResult(
      String itemId,
      Long tmTextUnitId,
      Long newTmTextUnitId,
      ItemStatus status,
      List<TranslationResult> translations,
      String error) {}

  public record TranslationResult(
      Long localeId,
      String locale,
      Long tmTextUnitId,
      Long tmTextUnitVariantId,
      Decision action,
      String target,
      Status status,
      boolean includedInLocalizedFile) {}

  /** status is NONE, PREVIEWED, CREATED, SKIPPED, or FAILED. */
  public record ReviewResult(String status, List<Long> projectIds, String error) {}
}
