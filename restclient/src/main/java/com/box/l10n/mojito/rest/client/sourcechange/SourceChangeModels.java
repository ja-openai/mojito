package com.box.l10n.mojito.rest.client.sourcechange;

import com.box.l10n.mojito.rest.client.TextUnitClient.Status;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnit;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.util.List;

/** Java client contract for exporting, previewing, and applying source-change bundles. */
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
      String importId,
      @JsonProperty(required = true) @JsonSetter(nulls = Nulls.FAIL) boolean dryRun,
      List<SourceChangeItemResult> strings) {}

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
      List<SourceChangeTranslation> translations) {
    public static SourceChangeItem fromSearchRows(
        List<TextUnit> targetRows, TextUnit sourceRow, String newSource) {
      return new SourceChangeItem(
          "source:" + sourceRow.tmTextUnitId(),
          sourceRow.tmTextUnitId(),
          sourceRow.assetId(),
          sourceRow.assetPath(),
          sourceRow.repositoryName(),
          sourceRow.name(),
          sourceRow.source(),
          sourceRow.comment(),
          sourceRow.pluralForm(),
          sourceRow.pluralFormOther(),
          newSource,
          targetRows.stream().map(SourceChangeTranslation::fromSearchRow).toList());
    }
  }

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
      @JsonInclude(JsonInclude.Include.NON_NULL) SourceChangeStatusPolicy statusPolicy) {
    private static SourceChangeTranslation fromSearchRow(TextUnit row) {
      boolean translated = row.tmTextUnitVariantId() != null;
      return new SourceChangeTranslation(
          row.localeId(),
          row.targetLocale(),
          row.tmTextUnitCurrentVariantId(),
          row.tmTextUnitVariantId(),
          row.target(),
          row.targetComment(),
          translated ? row.status() : null,
          translated && Boolean.TRUE.equals(row.includedInLocalizedFile()),
          row.target(),
          translated ? SourceChangeDecision.REUSE : SourceChangeDecision.SKIP,
          null);
    }
  }

  public record SourceChangeItemResult(
      String itemId,
      Long tmTextUnitId,
      Long newTmTextUnitId,
      SourceChangeItemStatus status,
      List<SourceChangeTranslationResult> translations,
      String error) {}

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
