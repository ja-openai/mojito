package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.okapi.TextUnitUtils;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitIntegrityCheckService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One source, selected targets and its successful receipt commit together. No leveraging runs. */
@Service
public class SourceChangeTransactionService {
  private final TMTextUnitRepository units;
  private final TMTextUnitCurrentVariantRepository currents;
  private final RepositoryLocaleRepository locales;
  private final TMService tm;
  private final TMTextUnitIntegrityCheckService integrity;
  private final TextUnitUtils textUnitUtils;
  private final EntityManager entities;
  private final SourceChangeReceiptRepository receipts;
  private final SourceChangeJson json;
  private final TMTextUnitRevisionService revisions;
  private final SourceChangeMetadataGuard metadata;

  public SourceChangeTransactionService(
      TMTextUnitRepository units,
      TMTextUnitCurrentVariantRepository currents,
      RepositoryLocaleRepository locales,
      TMService tm,
      TMTextUnitIntegrityCheckService integrity,
      TextUnitUtils textUnitUtils,
      EntityManager entities,
      SourceChangeReceiptRepository receipts,
      SourceChangeJson json,
      TMTextUnitRevisionService revisions,
      SourceChangeMetadataGuard metadata) {
    this.units = units;
    this.currents = currents;
    this.locales = locales;
    this.tm = tm;
    this.integrity = integrity;
    this.textUnitUtils = textUnitUtils;
    this.entities = entities;
    this.receipts = receipts;
    this.json = json;
    this.revisions = revisions;
    this.metadata = metadata;
  }

  @Transactional(
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.READ_COMMITTED,
      rollbackFor = Exception.class)
  public SourceResult save(String importId, SourceBundle source, User operator, boolean dryRun) {
    String hash = json.hash(source);
    SourceResult replay = replay(importId, source.itemId(), hash, operator);
    if (replay != null) return replay;
    if (Objects.equals(source.source(), source.newSource()))
      throw invalid(
          "newSource must change the source; use the translation editor for target-only edits");
    TMTextUnit original =
        units
            .findById(source.tmTextUnitId())
            .orElseThrow(() -> conflict("Original source no longer exists"));
    validateOriginal(original, source);
    TMTextUnit proposed = proposed(original, source.newSource());
    TMTextUnit destination =
        units.findByMd5AndTmIdAndAssetId(
            proposed.getMd5(), proposed.getTm().getId(), proposed.getAsset().getId());
    // Parsing is local and bounded by the envelope, before the final optimistic write phase.
    for (Translation translation : source.translations()) {
      if (translation.decision() == Decision.SKIP) continue;
      if (translation.newTarget() == null) throw invalid("Selected translations require newTarget");
      try {
        integrity.checkProspectiveTranslation(
            proposed, translation.newTarget(), translation.locale());
      } catch (IntegrityCheckException failure) {
        throw invalid(
            "Proposed target failed translation integrity checks: " + translation.locale());
      }
    }
    if (!dryRun) {
      metadata.watch(original);
      if (destination != null) metadata.watch(destination);
      metadata.watch(original.getAsset());
      metadata.watch(original.getAsset().getRepository());
    }
    validateOriginal(original, source);
    if (destination != null) validateDestination(destination, proposed);
    var plans = new ArrayList<Plan>();
    for (Translation translation :
        source.translations().stream()
            .sorted(Comparator.comparing(Translation::localeId))
            .toList()) {
      var configured =
          locales.findByRepositoryIdAndLocaleId(
              original.getAsset().getRepository().getId(), translation.localeId());
      if (configured == null
          || !configured.getLocale().getBcp47Tag().equals(translation.locale())
          || translation
              .localeId()
              .equals(original.getAsset().getRepository().getSourceLocale().getId()))
        throw invalid("Locale must match a configured target locale: " + translation.locale());
      if (!dryRun) metadata.watch(configured);
      if (translation.decision() == Decision.SKIP) {
        if (!Objects.equals(translation.newTarget(), translation.target()))
          throw invalid("SKIP cannot contain an edited newTarget: " + translation.locale());
        plans.add(new Plan(translation, null, null, false, false));
        continue;
      }
      var donor = current(original.getId(), translation.localeId(), dryRun);
      validateBaseline(donor, translation);
      if (donor != null
          && (donor.getTmTextUnitVariant() == null
              || donor.getUpdatePolicy() != TranslationUpdatePolicy.NORMAL))
        throw conflict(
            "Original translation is deleted or protected; explicitly SKIP "
                + translation.locale());
      if (translation.newTarget() == null) throw invalid("Selected translations require newTarget");
      TMTextUnitVariant.Status status;
      boolean included;
      if (translation.decision() == Decision.REUSE) {
        if (donor == null || donor.getTmTextUnitVariant() == null)
          throw invalid("REUSE requires an existing translation: " + translation.locale());
        if (!Objects.equals(translation.newTarget(), translation.target()))
          throw invalid("REUSE must preserve the exact target: " + translation.locale());
        status = donor.getTmTextUnitVariant().getStatus();
        included = donor.getTmTextUnitVariant().isIncludedInLocalizedFile();
      } else {
        status = TMTextUnitVariant.Status.REVIEW_NEEDED;
        included = false;
      }
      var existing =
          destination == null ? null : current(destination.getId(), translation.localeId(), dryRun);
      if (existing != null) {
        if (existing.getUpdatePolicy() != TranslationUpdatePolicy.NORMAL
            || !matches(existing.getTmTextUnitVariant(), translation, status, included))
          throw conflict(
              "Destination translation already exists with different content, metadata or policy: "
                  + translation.locale());
      }
      plans.add(new Plan(translation, existing, status, included, existing == null));
    }
    // All chosen locales have been validated before creating the destination or any translation.
    if (!dryRun) {
      if (destination == null) {
        destination =
            tm.addTMTextUnit(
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
      for (Plan plan : plans) {
        if (!plan.write) continue;
        var result =
            tm.importTMTextUnitCurrentVariantWithResult(
                destination.getId(),
                plan.input.localeId(),
                plan.input.newTarget(),
                plan.input.targetComment(),
                plan.status,
                plan.included,
                null,
                operator);
        if (result == null
            || !result.isTmTextUnitCurrentVariantUpdated()
            || result.getTmTextUnitCurrentVariant() == null)
          throw conflict("Destination changed or an update policy blocked the write");
        plan.current = result.getTmTextUnitCurrentVariant();
      }
      entities.flush();
      // Keep registered managed state through commit; refresh only the readback rows.
      for (Plan plan : plans) {
        if (plan.input.decision() == Decision.SKIP) continue;
        plan.current =
            currents.findByLocale_IdAndTmTextUnit_Id(plan.input.localeId(), destination.getId());
        if (plan.current != null) {
          entities.refresh(plan.current);
          if (plan.current.getTmTextUnitVariant() != null)
            entities.refresh(plan.current.getTmTextUnitVariant());
        }
        if (plan.current == null
            || plan.current.getUpdatePolicy() != TranslationUpdatePolicy.NORMAL
            || !matches(
                plan.current.getTmTextUnitVariant(), plan.input, plan.status, plan.included))
          throw conflict("Stored destination differs from the validated source-change plan");
      }
    }
    Long destinationId = destination == null ? null : destination.getId();
    List<TranslationResult> translations =
        plans.stream()
            .map(
                plan ->
                    new TranslationResult(
                        plan.input.localeId(),
                        plan.input.locale(),
                        destinationId,
                        plan.current == null || plan.current.getTmTextUnitVariant() == null
                            ? null
                            : plan.current.getTmTextUnitVariant().getId(),
                        plan.input.decision(),
                        plan.input.decision() == Decision.SKIP ? null : plan.input.newTarget(),
                        plan.status,
                        plan.included))
            .toList();
    var result =
        new SourceResult(
            source.itemId(),
            source.tmTextUnitId(),
            destinationId,
            dryRun ? ItemStatus.PREVIEWED : ItemStatus.APPLIED,
            translations,
            null);
    if (!dryRun)
      receipts.saveAndFlush(
          new SourceChangeReceipt(
              importId, source.itemId(), hash, json.write(result), operator.getId()));
    return result;
  }

  private SourceResult replay(String importId, String itemId, String hash, User operator) {
    var receipt = receipts.findByImportIdAndItemId(importId, itemId);
    if (receipt.isEmpty()) return null;
    if (!Objects.equals(receipt.get().getOperatorUserId(), operator.getId())
        || !receipt.get().getPayloadHash().equals(hash))
      throw conflict("itemId was already applied with a different payload; use a new importId");
    SourceResult result = json.read(receipt.get().getResultJson(), SourceResult.class);
    return new SourceResult(
        result.itemId(),
        result.tmTextUnitId(),
        result.newTmTextUnitId(),
        ItemStatus.REPLAYED,
        result.translations(),
        null);
  }

  /** Read a committed winner only after the losing write transaction has rolled back. */
  @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
  public SourceResult replayCommitted(String importId, SourceBundle source, User operator) {
    return replay(importId, source.itemId(), json.hash(source), operator);
  }

  private TMTextUnitCurrentVariant current(Long sourceId, Long localeId, boolean dryRun) {
    boolean firstRead = !dryRun && revisions.watch(sourceId, localeId);
    var current = currents.findByLocale_IdAndTmTextUnit_Id(localeId, sourceId);
    if (firstRead && current != null) {
      entities.refresh(current);
      if (current.getTmTextUnitVariant() != null) entities.refresh(current.getTmTextUnitVariant());
    }
    return current;
  }

  private static void validateBaseline(TMTextUnitCurrentVariant current, Translation input) {
    var variant = current == null ? null : current.getTmTextUnitVariant();
    if (!Objects.equals(
            input.tmTextUnitCurrentVariantId(), current == null ? null : current.getId())
        || !Objects.equals(input.tmTextUnitVariantId(), variant == null ? null : variant.getId())
        || !Objects.equals(input.target(), variant == null ? null : variant.getContent())
        || !Objects.equals(input.targetComment(), variant == null ? null : variant.getComment())
        || input.status() != (variant == null ? null : variant.getStatus())
        || input.includedInLocalizedFile()
            != (variant != null && variant.isIncludedInLocalizedFile())
        || input.updatePolicy()
            != (current == null ? TranslationUpdatePolicy.NORMAL : current.getUpdatePolicy()))
      throw conflict("Original translation changed; export again: " + input.locale());
  }

  private static boolean matches(
      TMTextUnitVariant variant,
      Translation input,
      TMTextUnitVariant.Status status,
      boolean included) {
    return variant != null
        && Objects.equals(variant.getContent(), input.newTarget())
        && Objects.equals(variant.getComment(), input.targetComment())
        && variant.getStatus() == status
        && variant.isIncludedInLocalizedFile() == included;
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

  static void validateAsset(Asset asset) {
    var repository = asset == null ? null : asset.getRepository();
    if (asset == null
        || !Boolean.FALSE.equals(asset.getDeleted())
        || repository == null
        || !Boolean.FALSE.equals(repository.getDeleted())
        || repository.getTm() == null
        || repository.getSourceLocale() == null)
      throw conflict("Asset or repository is unavailable");
  }

  private static void validateOriginal(TMTextUnit unit, SourceBundle source) {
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
      throw conflict("Original source identity changed; export again");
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

  private static final class Plan {
    final Translation input;
    TMTextUnitCurrentVariant current;
    final TMTextUnitVariant.Status status;
    final boolean included;
    final boolean write;

    Plan(
        Translation input,
        TMTextUnitCurrentVariant current,
        TMTextUnitVariant.Status status,
        boolean included,
        boolean write) {
      this.input = input;
      this.current = current;
      this.status = status;
      this.included = included;
      this.write = write;
    }
  }
}
