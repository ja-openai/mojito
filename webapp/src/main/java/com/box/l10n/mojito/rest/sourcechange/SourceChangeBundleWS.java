package com.box.l10n.mojito.rest.sourcechange;

import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeDecision;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeItemStatus;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeStatusPolicy;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeTranslationOutcome;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.function.Function;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/source-change-bundles")
public class SourceChangeBundleWS {
  private final SourceChangeService sourceChangeService;

  public SourceChangeBundleWS(SourceChangeService sourceChangeService) {
    this.sourceChangeService = sourceChangeService;
  }

  @PostMapping("/save")
  public SourceChangeSaveResult save(@RequestBody SourceChangeBundle request) {
    return SourceChangeSaveResult.from(sourceChangeService.save(request.toService()));
  }

  public record SourceChangeBundle(String importId, Boolean dryRun, List<SourceChangeItem> strings)
      implements SourceChangeInput {
    @JsonCreator
    public static SourceChangeBundle fromJson(
        @JsonProperty("importId") String importId,
        @JsonProperty("dryRun") Object dryRun,
        @JsonProperty("strings") List<SourceChangeItem> strings) {
      if (dryRun != null && !(dryRun instanceof Boolean)) {
        throw new IllegalArgumentException("dryRun must be a JSON boolean");
      }
      return new SourceChangeBundle(importId, (Boolean) dryRun, strings);
    }

    SourceChangeModels.SourceChangeBundle toService() {
      return new SourceChangeModels.SourceChangeBundle(
          importId, dryRun, map(strings, SourceChangeItem::toService));
    }
  }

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
      List<SourceChangeTranslation> translations)
      implements SourceChangeInput {
    SourceChangeModels.SourceChangeItem toService() {
      return new SourceChangeModels.SourceChangeItem(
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
          map(translations, SourceChangeTranslation::toService));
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
      @JsonInclude(JsonInclude.Include.NON_NULL) SourceChangeStatusPolicy statusPolicy)
      implements SourceChangeInput {
    SourceChangeModels.SourceChangeTranslation toService() {
      return new SourceChangeModels.SourceChangeTranslation(
          localeId,
          locale,
          tmTextUnitCurrentVariantId,
          tmTextUnitVariantId,
          target,
          targetComment,
          status,
          includedInLocalizedFile,
          newTarget,
          decision,
          statusPolicy);
    }
  }

  public record SourceChangeSaveResult(
      String importId, boolean dryRun, List<SourceChangeItemResult> strings) {
    static SourceChangeSaveResult from(SourceChangeModels.SourceChangeSaveResult result) {
      return new SourceChangeSaveResult(
          result.importId(), result.dryRun(), map(result.strings(), SourceChangeItemResult::from));
    }
  }

  public record SourceChangeItemResult(
      String itemId,
      Long tmTextUnitId,
      Long newTmTextUnitId,
      SourceChangeItemStatus status,
      List<SourceChangeTranslationResult> translations,
      String error) {
    static SourceChangeItemResult from(SourceChangeModels.SourceChangeItemResult source) {
      return new SourceChangeItemResult(
          source.itemId(),
          source.tmTextUnitId(),
          source.newTmTextUnitId(),
          source.status(),
          map(source.translations(), SourceChangeTranslationResult::from),
          source.error());
    }
  }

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
      @JsonInclude(JsonInclude.Include.NON_NULL) SourceChangeTranslationOutcome outcome) {
    static SourceChangeTranslationResult from(
        SourceChangeModels.SourceChangeTranslationResult translation) {
      return new SourceChangeTranslationResult(
          translation.localeId(),
          translation.locale(),
          translation.tmTextUnitId(),
          translation.tmTextUnitVariantId(),
          translation.action(),
          translation.target(),
          translation.status(),
          translation.includedInLocalizedFile(),
          translation.integrityError(),
          translation.outcome());
    }
  }

  // The service validates missing lists and null elements in editable requests.
  private static <S, T> List<T> map(List<S> rows, Function<S, T> convert) {
    return rows == null
        ? null
        : rows.stream().map(row -> row == null ? null : convert.apply(row)).toList();
  }
}
