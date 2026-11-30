package com.box.l10n.mojito.service.translation.sourcechange;

import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.fasterxml.jackson.annotation.JsonInclude;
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

  public enum TranslationStatusPolicy {
    KEEP,
    NEEDS_REVIEW,
    ACCEPTED
  }

  public enum ExistingTranslationPolicy {
    KEEP_EXISTING,
    OVERWRITE
  }

  public enum TranslationOutcome {
    KEPT,
    ADDED,
    REPLACED,
    SKIPPED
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
      List<Translation> translations,
      @JsonInclude(JsonInclude.Include.NON_NULL)
          ExistingTranslationPolicy existingTranslationPolicy,
      @JsonInclude(JsonInclude.Include.NON_NULL) String destinationFingerprint) {
    public SourceBundle(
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
        List<Translation> translations) {
      this(
          itemId,
          tmTextUnitId,
          assetId,
          assetPath,
          repositoryName,
          name,
          source,
          comment,
          pluralForm,
          pluralFormOther,
          newSource,
          translations,
          null,
          null);
    }
  }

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
      Decision decision,
      @JsonInclude(JsonInclude.Include.NON_NULL) TranslationStatusPolicy statusPolicy) {
    public Translation(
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
        Decision decision) {
      this(
          localeId,
          locale,
          tmTextUnitCurrentVariantId,
          tmTextUnitVariantId,
          target,
          targetComment,
          status,
          includedInLocalizedFile,
          updatePolicy,
          newTarget,
          decision,
          null);
    }
  }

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
      String error,
      @JsonInclude(JsonInclude.Include.NON_NULL) String destinationFingerprint,
      boolean destinationActive) {
    public SourceResult(
        String itemId,
        Long tmTextUnitId,
        Long newTmTextUnitId,
        ItemStatus status,
        List<TranslationResult> translations,
        String error) {
      this(itemId, tmTextUnitId, newTmTextUnitId, status, translations, error, null, false);
    }
  }

  public record TranslationResult(
      Long localeId,
      String locale,
      Long tmTextUnitId,
      Long tmTextUnitVariantId,
      Decision action,
      String target,
      Status status,
      boolean includedInLocalizedFile,
      @JsonInclude(JsonInclude.Include.NON_NULL) String integrityError,
      @JsonInclude(JsonInclude.Include.NON_NULL) TranslationOutcome outcome,
      @JsonInclude(JsonInclude.Include.NON_NULL) String existingTarget,
      @JsonInclude(JsonInclude.Include.NON_NULL) Status existingStatus,
      @JsonInclude(JsonInclude.Include.NON_NULL) Boolean existingIncludedInLocalizedFile,
      @JsonInclude(JsonInclude.Include.NON_NULL) TranslationUpdatePolicy existingUpdatePolicy,
      @JsonInclude(JsonInclude.Include.NON_NULL) TranslationUpdatePolicy updatePolicy) {
    public TranslationResult(
        Long localeId,
        String locale,
        Long tmTextUnitId,
        Long tmTextUnitVariantId,
        Decision action,
        String target,
        Status status,
        boolean includedInLocalizedFile,
        String integrityError) {
      this(
          localeId,
          locale,
          tmTextUnitId,
          tmTextUnitVariantId,
          action,
          target,
          status,
          includedInLocalizedFile,
          integrityError,
          null,
          null,
          null,
          null,
          null,
          null);
    }

    public TranslationResult(
        Long localeId,
        String locale,
        Long tmTextUnitId,
        Long tmTextUnitVariantId,
        Decision action,
        String target,
        Status status,
        boolean includedInLocalizedFile) {
      this(
          localeId,
          locale,
          tmTextUnitId,
          tmTextUnitVariantId,
          action,
          target,
          status,
          includedInLocalizedFile,
          null);
    }
  }

  /** status is NONE, PREVIEWED, CREATED, SKIPPED, or FAILED. */
  public record ReviewResult(String status, List<Long> projectIds, String error) {}
}
