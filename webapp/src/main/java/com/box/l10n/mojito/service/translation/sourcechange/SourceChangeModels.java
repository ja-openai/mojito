package com.box.l10n.mojito.service.translation.sourcechange;

import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** Inputs and results for source-change preparation. */
public final class SourceChangeModels {
  private SourceChangeModels() {}

  public enum SourceChangeDecision {
    REUSE,
    REPLACE,
    SKIP;

    @JsonCreator
    public static SourceChangeDecision fromJson(String name) {
      return valueOf(name);
    }
  }

  public enum SourceChangeStatusPolicy {
    KEEP,
    NEEDS_REVIEW,
    ACCEPTED;

    @JsonCreator
    public static SourceChangeStatusPolicy fromJson(String name) {
      return valueOf(name);
    }
  }

  public enum SourceChangeTranslationOutcome {
    KEPT,
    ADDED,
    SKIPPED
  }

  public enum SourceChangeItemStatus {
    PREVIEWED,
    APPLIED,
    REPLAYED,
    CONFLICT,
    INVALID
  }

  public record SourceChangeBundle(
      String importId, Boolean dryRun, List<SourceChangeItem> strings) {}

  public record SourceChangeSaveResult(
      String importId, boolean dryRun, List<SourceChangeItemResult> strings) {}

  public record SourceChangeItem(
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
      List<SourceChangeTranslation> translations) {}

  public record SourceChangeTranslation(
      Long localeId,
      String locale,
      Long tmTextUnitCurrentVariantId,
      Long tmTextUnitVariantId,
      String target,
      String targetComment,
      Status status,
      boolean includedInLocalizedFile,
      String newTarget,
      SourceChangeDecision decision,
      @JsonInclude(JsonInclude.Include.NON_NULL) SourceChangeStatusPolicy statusPolicy) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  public record SourceChangeItemResult(
      String itemId,
      Long tmTextUnitId,
      Long newTmTextUnitId,
      SourceChangeItemStatus status,
      List<SourceChangeTranslationResult> translations,
      String error) {}

  @JsonIgnoreProperties(ignoreUnknown = true)
  public record SourceChangeTranslationResult(
      Long localeId,
      String locale,
      Long tmTextUnitId,
      Long tmTextUnitVariantId,
      SourceChangeDecision action,
      String target,
      Status status,
      boolean includedInLocalizedFile,
      @JsonInclude(JsonInclude.Include.NON_NULL) String integrityError,
      @JsonInclude(JsonInclude.Include.NON_NULL) SourceChangeTranslationOutcome outcome) {}
}
