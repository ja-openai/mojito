package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariantComment;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.okapi.TextUnitUtils;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerFactory;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.TextUnitIntegrityChecker;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitIntegrityCheckService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantCommentService;
import com.google.common.base.Suppliers;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One source, selected targets and its successful receipt commit together. No leveraging runs. */
@Service
public class SourceChangeTransactionService {
  private final EntityManager entityManager;
  private final TMTextUnitRepository tmTextUnitRepository;
  private final TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository;
  private final TMService tmService;
  private final TMTextUnitIntegrityCheckService tmTextUnitIntegrityCheckService;
  private final IntegrityCheckerFactory integrityCheckerFactory;
  private final TextUnitUtils textUnitUtils;
  private final SourceChangeReceiptRepository sourceChangeReceiptRepository;
  private final SourceChangeJson sourceChangeJson;
  private final TMTextUnitVariantCommentService tmTextUnitVariantCommentService;

  public SourceChangeTransactionService(
      EntityManager entityManager,
      TMTextUnitRepository tmTextUnitRepository,
      TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository,
      TMService tmService,
      TMTextUnitIntegrityCheckService tmTextUnitIntegrityCheckService,
      IntegrityCheckerFactory integrityCheckerFactory,
      TextUnitUtils textUnitUtils,
      SourceChangeReceiptRepository sourceChangeReceiptRepository,
      SourceChangeJson sourceChangeJson,
      TMTextUnitVariantCommentService tmTextUnitVariantCommentService) {
    this.entityManager = entityManager;
    this.tmTextUnitRepository = tmTextUnitRepository;
    this.tmTextUnitCurrentVariantRepository = tmTextUnitCurrentVariantRepository;
    this.tmService = tmService;
    this.tmTextUnitIntegrityCheckService = tmTextUnitIntegrityCheckService;
    this.integrityCheckerFactory = integrityCheckerFactory;
    this.textUnitUtils = textUnitUtils;
    this.sourceChangeReceiptRepository = sourceChangeReceiptRepository;
    this.sourceChangeJson = sourceChangeJson;
    this.tmTextUnitVariantCommentService = tmTextUnitVariantCommentService;
  }

  @Transactional(
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.READ_COMMITTED,
      readOnly = true,
      rollbackFor = Exception.class)
  public SourceChangeItemResult preview(String importId, SourceChangeItem source, User operator) {
    return prepare(importId, source, operator, true);
  }

  @Transactional(
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.READ_COMMITTED,
      rollbackFor = Exception.class)
  public SourceChangeItemResult save(String importId, SourceChangeItem source, User operator) {
    return prepare(importId, source, operator, false);
  }

  private SourceChangeItemResult prepare(
      String importId, SourceChangeItem source, User operator, boolean dryRun) {
    // Each source owns a transaction. Drop graphs retained by Open EntityManager in View
    // from earlier sources before comparing the caller's baseline.
    entityManager.clear();
    String hash = sourceChangeJson.hash(source);
    SourceChangeItemResult replay = replay(importId, source.itemId(), hash, operator);
    if (replay != null) return replay;
    if (Objects.equals(source.source(), source.newSource()))
      throw invalid(
          "newSource must change the source; use the translation editor for target-only edits");
    TMTextUnit original =
        tmTextUnitRepository
            .findById(source.tmTextUnitId())
            .orElseThrow(() -> conflict("Original source no longer exists"));
    validateOriginal(original, source);
    TMTextUnit proposed = proposed(original, source.newSource());
    TMTextUnit destination =
        tmTextUnitRepository.findByMd5AndTmIdAndAssetId(
            proposed.getMd5(), proposed.getTm().getId(), proposed.getAsset().getId());
    if (destination != null) validateDestination(destination, proposed);
    var ordered =
        source.translations().stream()
            .sorted(Comparator.comparing(SourceChangeTranslation::localeId))
            .toList();
    var donors = byLocale(original.getId());
    var destinationCurrents =
        destination == null
            ? Map.<Long, TMTextUnitCurrentVariant>of()
            : byLocale(destination.getId());
    var plans = new ArrayList<PreparedTranslation>();
    var checkers =
        Suppliers.memoize(() -> integrityCheckerFactory.getTextUnitCheckers(proposed.getAsset()));
    var repository = original.getAsset().getRepository();
    var targetLocales = new HashMap<Long, String>();
    for (var configured : repository.getRepositoryLocales()) {
      var locale = configured.getLocale();
      if (!locale.getId().equals(repository.getSourceLocale().getId())) {
        targetLocales.put(locale.getId(), locale.getBcp47Tag());
      }
    }
    for (SourceChangeTranslation translation : ordered) {
      if (!translation.locale().equals(targetLocales.get(translation.localeId()))) {
        throw invalid("Locale must match a configured target locale: " + translation.locale());
      }
      plans.add(
          prepareTranslation(
              proposed,
              translation,
              donors.get(translation.localeId()),
              destinationCurrents.get(translation.localeId()),
              checkers));
    }

    if (!dryRun && destination == null) {
      destination =
          tmService.addTMTextUnit(
              proposed.getTm(),
              proposed.getAsset(),
              proposed.getName(),
              proposed.getContent(),
              proposed.getComment(),
              operator,
              null,
              proposed.getPluralForm(),
              proposed.getPluralFormOther());
    }
    Long destinationId = destination == null ? null : destination.getId();
    var translations = new ArrayList<SourceChangeTranslationResult>();
    for (var plan : plans) {
      var input = plan.input();
      var variant = plan.existing();
      if (!dryRun && plan.outcome() == SourceChangeTranslationOutcome.ADDED) {
        // Passing a null current row makes the TM writer insert. A competing insert conflicts on
        // the existing source/locale unique key and rolls back this source and its receipt.
        variant =
            tmService
                .addTMTextUnitCurrentVariantWithResult(
                    null,
                    proposed.getTm().getId(),
                    proposed.getAsset().getId(),
                    destinationId,
                    input.localeId(),
                    input.newTarget(),
                    input.targetComment(),
                    plan.status(),
                    plan.included(),
                    null,
                    operator)
                .getTmTextUnitCurrentVariant()
                .getTmTextUnitVariant();
        if (plan.integrityError() != null) {
          tmTextUnitVariantCommentService.addComment(
              variant,
              TMTextUnitVariantComment.Type.INTEGRITY_CHECK,
              TMTextUnitVariantComment.Severity.ERROR,
              plan.integrityError());
        }
      }
      translations.add(
          new SourceChangeTranslationResult(
              input.localeId(),
              input.locale(),
              destinationId,
              variant == null ? null : variant.getId(),
              input.decision(),
              plan.outcome() == SourceChangeTranslationOutcome.SKIPPED ? null : input.newTarget(),
              plan.status(),
              plan.included(),
              plan.integrityError(),
              plan.outcome()));
    }
    var result =
        new SourceChangeItemResult(
            source.itemId(),
            source.tmTextUnitId(),
            destinationId,
            dryRun ? SourceChangeItemStatus.PREVIEWED : SourceChangeItemStatus.APPLIED,
            List.copyOf(translations),
            null);
    if (!dryRun)
      sourceChangeReceiptRepository.saveAndFlush(
          new SourceChangeReceipt(
              importId, source.itemId(), hash, sourceChangeJson.write(result), operator.getId()));
    return result;
  }

  private PreparedTranslation prepareTranslation(
      TMTextUnit proposed,
      SourceChangeTranslation input,
      TMTextUnitCurrentVariant donor,
      TMTextUnitCurrentVariant destination,
      Supplier<Set<TextUnitIntegrityChecker>> checkers) {
    var existing = destination == null ? null : destination.getTmTextUnitVariant();
    if (input.decision() == SourceChangeDecision.SKIP) {
      if (!Objects.equals(input.newTarget(), input.target()))
        throw invalid("SKIP cannot contain an edited newTarget: " + input.locale());
      return new PreparedTranslation(
          input, existing, null, false, null, SourceChangeTranslationOutcome.SKIPPED);
    }
    validateBaseline(donor, input);
    if (donor != null && donor.getTmTextUnitVariant() == null)
      throw conflict("Original translation is deleted; explicitly SKIP " + input.locale());
    if (input.newTarget() == null) throw invalid("Selected translations require newTarget");
    if (input.decision() == SourceChangeDecision.REUSE) {
      if (donor == null) throw invalid("REUSE requires an existing translation: " + input.locale());
      if (!Objects.equals(input.newTarget(), input.target()))
        throw invalid("REUSE must preserve the exact target: " + input.locale());
    }
    if (destination != null) {
      if (existing == null)
        throw conflict("Destination translation was deleted: " + input.locale());
      if (!Objects.equals(existing.getContent(), input.newTarget()))
        throw conflict(
            "Destination translation differs from the proposed target: " + input.locale());
      return new PreparedTranslation(
          input,
          existing,
          existing.getStatus(),
          existing.isIncludedInLocalizedFile(),
          null,
          SourceChangeTranslationOutcome.KEPT);
    }

    SourceChangeStatusPolicy policy = input.statusPolicy();
    if (policy == null)
      policy =
          input.decision() == SourceChangeDecision.REUSE
              ? SourceChangeStatusPolicy.KEEP
              : SourceChangeStatusPolicy.NEEDS_REVIEW;
    TMTextUnitVariant.Status status = TMTextUnitVariant.Status.REVIEW_NEEDED;
    boolean included = true;
    if (policy == SourceChangeStatusPolicy.KEEP && donor != null) {
      status = donor.getTmTextUnitVariant().getStatus();
      included = donor.getTmTextUnitVariant().isIncludedInLocalizedFile();
    } else if (policy == SourceChangeStatusPolicy.ACCEPTED) {
      status = TMTextUnitVariant.Status.APPROVED;
    }
    String integrityError = null;
    try {
      tmTextUnitIntegrityCheckService.checkProspectiveTranslation(
          proposed, input.newTarget(), input.locale(), checkers.get());
    } catch (IntegrityCheckException failure) {
      integrityError =
          failure.getMessage() == null
              ? "Translation failed integrity checks."
              : failure.getMessage();
      status = TMTextUnitVariant.Status.TRANSLATION_NEEDED;
      included = false;
    }
    return new PreparedTranslation(
        input, null, status, included, integrityError, SourceChangeTranslationOutcome.ADDED);
  }

  private SourceChangeItemResult replay(
      String importId, String itemId, String hash, User operator) {
    var receipt = sourceChangeReceiptRepository.findByImportIdAndItemId(importId, itemId);
    if (receipt.isEmpty()) return null;
    if (!Objects.equals(receipt.get().getOperatorUserId(), operator.getId())
        || !receipt.get().getPayloadHash().equals(hash))
      throw conflict("itemId was already applied with a different payload; use a new importId");
    SourceChangeItemResult result =
        sourceChangeJson.read(receipt.get().getResultJson(), SourceChangeItemResult.class);
    return new SourceChangeItemResult(
        result.itemId(),
        result.tmTextUnitId(),
        result.newTmTextUnitId(),
        SourceChangeItemStatus.REPLAYED,
        result.translations(),
        null);
  }

  /** Read a committed winner only after the losing write transaction has rolled back. */
  @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
  public SourceChangeItemResult replayCommitted(
      String importId, SourceChangeItem source, User operator) {
    return replay(importId, source.itemId(), sourceChangeJson.hash(source), operator);
  }

  private Map<Long, TMTextUnitCurrentVariant> byLocale(Long sourceId) {
    var result = new HashMap<Long, TMTextUnitCurrentVariant>();
    for (var row : tmTextUnitCurrentVariantRepository.findByTmTextUnit_Id(sourceId))
      result.put(row.getLocale().getId(), row);
    return result;
  }

  private static void validateBaseline(
      TMTextUnitCurrentVariant current, SourceChangeTranslation input) {
    var variant = current == null ? null : current.getTmTextUnitVariant();
    if (!Objects.equals(
            input.tmTextUnitCurrentVariantId(), current == null ? null : current.getId())
        || !Objects.equals(input.tmTextUnitVariantId(), variant == null ? null : variant.getId())
        || !Objects.equals(input.target(), variant == null ? null : variant.getContent())
        || !Objects.equals(input.targetComment(), variant == null ? null : variant.getComment())
        || input.status() != (variant == null ? null : variant.getStatus())
        || input.includedInLocalizedFile()
            != (variant != null && variant.isIncludedInLocalizedFile()))
      throw conflict("Original translation changed; refresh the source change: " + input.locale());
  }

  private TMTextUnit proposed(TMTextUnit original, String newSource) {
    var proposed = new TMTextUnit();
    proposed.setAsset(original.getAsset());
    proposed.setTm(original.getTm());
    proposed.setName(original.getName());
    proposed.setContent(newSource);
    proposed.setComment(original.getComment());
    proposed.setPluralForm(original.getPluralForm());
    proposed.setPluralFormOther(original.getPluralFormOther());
    proposed.setMd5(
        textUnitUtils.computeTextUnitMD5(proposed.getName(), newSource, proposed.getComment()));
    return proposed;
  }

  private static void validateAsset(Asset asset) {
    var repository = asset == null ? null : asset.getRepository();
    if (asset == null
        || !Boolean.FALSE.equals(asset.getDeleted())
        || repository == null
        || !Boolean.FALSE.equals(repository.getDeleted())
        || repository.getTm() == null
        || repository.getSourceLocale() == null)
      throw conflict("Asset or repository is unavailable");
  }

  private static void validateOriginal(TMTextUnit unit, SourceChangeItem source) {
    validateAsset(unit.getAsset());
    if (!Objects.equals(unit.getAsset().getId(), source.assetId())
        || !Objects.equals(unit.getAsset().getPath(), source.assetPath())
        || !Objects.equals(unit.getAsset().getRepository().getName(), source.repositoryName())
        || !Objects.equals(unit.getName(), source.name())
        || !Objects.equals(unit.getContent(), source.source())
        || !Objects.equals(unit.getComment(), source.comment())
        || !Objects.equals(
            unit.getPluralForm() == null ? null : unit.getPluralForm().getName(),
            source.pluralForm())
        || !Objects.equals(unit.getPluralFormOther(), source.pluralFormOther())
        || unit.getTm() == null
        || !Objects.equals(unit.getTm().getId(), unit.getAsset().getRepository().getTm().getId()))
      throw conflict("Original source identity changed; refresh the source change");
  }

  private static void validateDestination(TMTextUnit destination, TMTextUnit proposed) {
    // The existing identity MD5 uses unframed concatenation. Compare all raw fields as well.
    if (!Objects.equals(destination.getAsset().getId(), proposed.getAsset().getId())
        || !Objects.equals(destination.getTm().getId(), proposed.getTm().getId())
        || !Objects.equals(destination.getName(), proposed.getName())
        || !Objects.equals(destination.getContent(), proposed.getContent())
        || !Objects.equals(destination.getComment(), proposed.getComment())
        || !Objects.equals(destination.getPluralForm(), proposed.getPluralForm())
        || !Objects.equals(destination.getPluralFormOther(), proposed.getPluralFormOther()))
      throw conflict("Destination identity collides with a different source");
  }

  private record PreparedTranslation(
      SourceChangeTranslation input,
      TMTextUnitVariant existing,
      TMTextUnitVariant.Status status,
      boolean included,
      String integrityError,
      SourceChangeTranslationOutcome outcome) {}
}
