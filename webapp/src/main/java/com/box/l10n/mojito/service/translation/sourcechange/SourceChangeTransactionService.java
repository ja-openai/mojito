package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariantComment;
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
import com.box.l10n.mojito.service.tm.TMTextUnitVariantCommentService;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
  private final TMTextUnitVariantCommentService comments;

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
      SourceChangeMetadataGuard metadata,
      TMTextUnitVariantCommentService comments) {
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
    this.comments = comments;
  }

  @Transactional(
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.READ_COMMITTED,
      readOnly = true,
      rollbackFor = Exception.class)
  public SourceResult preview(String importId, SourceBundle source, User operator) {
    try {
      return prepare(importId, source, operator, true);
    } finally {
      // OSIV may reuse this persistence context for the next source in the HTTP batch.
      // Preview has no pending writes; release its loaded graph after each source.
      entities.clear();
    }
  }

  @Transactional(
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.READ_COMMITTED,
      rollbackFor = Exception.class)
  public SourceResult save(String importId, SourceBundle source, User operator) {
    return prepare(importId, source, operator, false);
  }

  private SourceResult prepare(
      String importId, SourceBundle source, User operator, boolean dryRun) {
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
    if (!dryRun) {
      // OSIV can retain metadata counters that the preceding source's final JDBC fence advanced.
      entities.refresh(original);
      entities.refresh(original.getAsset());
      entities.refresh(original.getAsset().getRepository());
    }
    validateOriginal(original, source);
    TMTextUnit proposed = proposed(original, source.newSource());
    TMTextUnit destination =
        units.findByMd5AndTmIdAndAssetId(
            proposed.getMd5(), proposed.getTm().getId(), proposed.getAsset().getId());
    if (!dryRun && destination != null) entities.refresh(destination);
    var extraction = original.getAsset().getLastSuccessfulAssetExtraction();
    if (!dryRun) {
      metadata.watch(original);
      if (destination != null) metadata.watch(destination);
      metadata.watch(original.getAsset());
      metadata.watch(original.getAsset().getRepository());
      if (extraction != null) {
        entities.refresh(extraction);
        metadata.watch(extraction);
      }
    }
    validateOriginal(original, source);
    if (destination != null) validateDestination(destination, proposed);
    var ordered =
        source.translations().stream().sorted(Comparator.comparing(Translation::localeId)).toList();
    var destinationCurrents = new HashMap<Long, TMTextUnitCurrentVariant>();
    var snapshots = new ArrayList<DestinationTranslation>();
    for (Translation translation : ordered) {
      boolean skipped = translation.decision() == Decision.SKIP;
      long revision =
          destination == null || skipped || !dryRun
              ? 0L
              : revisions.currentRevision(destination.getId(), translation.localeId());
      var existing =
          destination == null
              ? null
              : current(destination.getId(), translation.localeId(), dryRun || skipped);
      // Apply fingerprints the same revision that the final optimistic fence will validate.
      if (!dryRun && destination != null && !skipped)
        revision = revisions.currentRevision(destination.getId(), translation.localeId());
      destinationCurrents.put(translation.localeId(), existing);
      if (!skipped) snapshots.add(snapshot(translation.localeId(), existing, revision));
    }
    boolean destinationActive =
        destination != null && units.existsActiveMapping(destination.getId());
    String destinationFingerprint =
        json.hash(
            new DestinationSnapshot(
                proposed.getTm().getId(),
                proposed.getAsset().getId(),
                proposed.getMd5(),
                destination == null ? null : destination.getId(),
                extraction == null ? null : extraction.getId(),
                destinationActive,
                snapshots));
    boolean overwrite = source.existingTranslationPolicy() == ExistingTranslationPolicy.OVERWRITE;
    if (!dryRun && overwrite && source.destinationFingerprint() == null)
      throw invalid("Preview is required before overwriting existing translations");
    if (!dryRun
        && source.destinationFingerprint() != null
        && !source.destinationFingerprint().equals(destinationFingerprint))
      throw conflict("Destination changed since preview; build a new preview");
    var plans = new ArrayList<Plan>();
    for (Translation translation : ordered) {
      var configured =
          locales.findByRepositoryIdAndLocaleId(
              original.getAsset().getRepository().getId(), translation.localeId());
      if (!dryRun && configured != null) entities.refresh(configured);
      if (configured == null
          || !configured.getLocale().getBcp47Tag().equals(translation.locale())
          || translation
              .localeId()
              .equals(original.getAsset().getRepository().getSourceLocale().getId()))
        throw invalid("Locale must match a configured target locale: " + translation.locale());
      if (!dryRun) metadata.watch(configured);
      var existing = destinationCurrents.get(translation.localeId());
      var before = snapshot(translation.localeId(), existing, 0L);
      if (translation.decision() == Decision.SKIP) {
        if (!Objects.equals(translation.newTarget(), translation.target()))
          throw invalid("SKIP cannot contain an edited newTarget: " + translation.locale());
        plans.add(
            new Plan(
                translation,
                existing,
                before,
                null,
                null,
                null,
                false,
                before.updatePolicy(),
                TranslationOutcome.SKIPPED,
                null));
        continue;
      }
      var donor = current(original.getId(), translation.localeId(), dryRun);
      validateBaseline(donor, translation);
      if (!overwrite && existing != null && existing.getTmTextUnitVariant() != null) {
        plans.add(
            new Plan(
                translation,
                existing,
                before,
                before.target(),
                before.comment(),
                before.status(),
                before.included(),
                before.updatePolicy(),
                TranslationOutcome.KEPT,
                null));
        continue;
      }
      if (existing != null
          && (existing.getUpdatePolicy() == TranslationUpdatePolicy.READ_ONLY
              || (overwrite
                  && existing.getTmTextUnitVariant() != null
                  && existing.getUpdatePolicy() != TranslationUpdatePolicy.NORMAL)))
        throw conflict(
            "Destination translation is protected and cannot be overwritten: "
                + translation.locale());
      if (donor != null && donor.getTmTextUnitVariant() == null)
        throw conflict("Original translation is deleted; explicitly SKIP " + translation.locale());
      boolean protectedDonor =
          donor != null && donor.getUpdatePolicy() != TranslationUpdatePolicy.NORMAL;
      if (protectedDonor
          && (translation.decision() != Decision.REUSE
              || !Objects.equals(translation.newTarget(), translation.target())))
        throw invalid(
            "Protected translations can only be copied unchanged: " + translation.locale());
      if (translation.newTarget() == null) throw invalid("Selected translations require newTarget");
      if (translation.decision() == Decision.REUSE) {
        if (donor == null || donor.getTmTextUnitVariant() == null)
          throw invalid("REUSE requires an existing translation: " + translation.locale());
        if (!Objects.equals(translation.newTarget(), translation.target()))
          throw invalid("REUSE must preserve the exact target: " + translation.locale());
      }
      TranslationStatusPolicy statusPolicy = translation.statusPolicy();
      if (protectedDonor) statusPolicy = TranslationStatusPolicy.KEEP;
      else if (statusPolicy == null)
        statusPolicy =
            translation.decision() == Decision.REUSE
                ? TranslationStatusPolicy.KEEP
                : TranslationStatusPolicy.NEEDS_REVIEW;
      TMTextUnitVariant.Status status = TMTextUnitVariant.Status.REVIEW_NEEDED;
      boolean included = true;
      if (statusPolicy == TranslationStatusPolicy.KEEP && donor != null) {
        status = donor.getTmTextUnitVariant().getStatus();
        included = donor.getTmTextUnitVariant().isIncludedInLocalizedFile();
      } else if (statusPolicy == TranslationStatusPolicy.ACCEPTED) {
        status = TMTextUnitVariant.Status.APPROVED;
      }
      String integrityError = null;
      try {
        integrity.checkProspectiveTranslation(
            proposed, translation.newTarget(), translation.locale());
      } catch (IntegrityCheckException failure) {
        integrityError =
            failure.getMessage() == null
                ? "Translation failed integrity checks."
                : failure.getMessage();
        status = TMTextUnitVariant.Status.TRANSLATION_NEEDED;
        included = false;
      }
      var resultPolicy =
          existing != null && existing.getUpdatePolicy() != TranslationUpdatePolicy.NORMAL
              ? existing.getUpdatePolicy()
              : translation.updatePolicy();
      plans.add(
          new Plan(
              translation,
              existing,
              before,
              translation.newTarget(),
              translation.targetComment(),
              status,
              included,
              resultPolicy,
              existing != null && existing.getTmTextUnitVariant() != null
                  ? TranslationOutcome.REPLACED
                  : TranslationOutcome.ADDED,
              integrityError));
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
        if (!plan.write()) continue;
        var result =
            tm.importTMTextUnitCurrentVariantWithResult(
                destination.getId(),
                plan.input.localeId(),
                plan.target,
                plan.comment,
                plan.status,
                plan.included,
                null,
                operator);
        if (result == null
            || result.isSkippedByUpdatePolicy()
            || result.getTmTextUnitCurrentVariant() == null
            || result.getTmTextUnitCurrentVariant().getTmTextUnitVariant() == null)
          throw conflict("Destination changed or an update policy blocked the write");
        plan.current = result.getTmTextUnitCurrentVariant();
        // This newly prepared destination is guarded by the import's per-locale revision.
        // Copy protection with the target without changing or unlocking the donor.
        if (plan.current.getUpdatePolicy() != plan.before.updatePolicy()
            || !matches(result.getTmTextUnitCurrentVariant().getTmTextUnitVariant(), plan))
          throw conflict("Destination changed or an update policy blocked the write");
        plan.current.setUpdatePolicy(plan.updatePolicy);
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
            || plan.current.getUpdatePolicy() != plan.updatePolicy
            || !matches(plan.current.getTmTextUnitVariant(), plan))
          throw conflict("Stored destination differs from the validated source-change plan");
        var variant = plan.current.getTmTextUnitVariant();
        if (plan.integrityError != null
            && variant.getTmTextUnitVariantComments().stream()
                .noneMatch(
                    comment ->
                        comment.getType() == TMTextUnitVariantComment.Type.INTEGRITY_CHECK
                            && comment.getSeverity() == TMTextUnitVariantComment.Severity.ERROR
                            && Objects.equals(comment.getContent(), plan.integrityError))) {
          // The destination locale's optimistic revision also guards this comment repair.
          comments.addComment(
              variant,
              TMTextUnitVariantComment.Type.INTEGRITY_CHECK,
              TMTextUnitVariantComment.Severity.ERROR,
              plan.integrityError);
        }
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
                        (dryRun && plan.write())
                                || plan.current == null
                                || plan.current.getTmTextUnitVariant() == null
                            ? null
                            : plan.current.getTmTextUnitVariant().getId(),
                        plan.input.decision(),
                        plan.target,
                        plan.status,
                        plan.included,
                        plan.integrityError,
                        plan.outcome,
                        plan.before.target(),
                        plan.before.status(),
                        plan.before.variantId() == null ? null : plan.before.included(),
                        plan.before.updatePolicy(),
                        plan.updatePolicy))
            .toList();
    var result =
        new SourceResult(
            source.itemId(),
            source.tmTextUnitId(),
            destinationId,
            dryRun ? ItemStatus.PREVIEWED : ItemStatus.APPLIED,
            translations,
            null,
            destinationFingerprint,
            destinationActive);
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
        null,
        result.destinationFingerprint(),
        result.destinationActive());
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

  private static boolean matches(TMTextUnitVariant variant, Plan plan) {
    return variant != null
        && Objects.equals(variant.getContent(), plan.target)
        && Objects.equals(variant.getComment(), plan.comment)
        && variant.getStatus() == plan.status
        && variant.isIncludedInLocalizedFile() == plan.included;
  }

  private static DestinationTranslation snapshot(
      Long localeId, TMTextUnitCurrentVariant current, long revision) {
    var variant = current == null ? null : current.getTmTextUnitVariant();
    return new DestinationTranslation(
        localeId,
        current == null ? null : current.getId(),
        variant == null ? null : variant.getId(),
        variant == null ? null : variant.getContent(),
        variant == null ? null : variant.getComment(),
        variant == null ? null : variant.getStatus(),
        variant != null && variant.isIncludedInLocalizedFile(),
        current == null ? TranslationUpdatePolicy.NORMAL : current.getUpdatePolicy(),
        revision);
  }

  private record DestinationSnapshot(
      Long tmId,
      Long assetId,
      String proposedMd5,
      Long destinationId,
      Long extractionId,
      boolean active,
      List<DestinationTranslation> translations) {}

  private record DestinationTranslation(
      Long localeId,
      Long currentId,
      Long variantId,
      String target,
      String comment,
      TMTextUnitVariant.Status status,
      boolean included,
      TranslationUpdatePolicy updatePolicy,
      long revision) {}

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
    final DestinationTranslation before;
    final String target;
    final String comment;
    final TMTextUnitVariant.Status status;
    final boolean included;
    final TranslationUpdatePolicy updatePolicy;
    final TranslationOutcome outcome;
    final String integrityError;

    Plan(
        Translation input,
        TMTextUnitCurrentVariant current,
        DestinationTranslation before,
        String target,
        String comment,
        TMTextUnitVariant.Status status,
        boolean included,
        TranslationUpdatePolicy updatePolicy,
        TranslationOutcome outcome,
        String integrityError) {
      this.input = input;
      this.current = current;
      this.before = before;
      this.target = target;
      this.comment = comment;
      this.status = status;
      this.included = included;
      this.updatePolicy = updatePolicy;
      this.outcome = outcome;
      this.integrityError = integrityError;
    }

    boolean write() {
      return outcome == TranslationOutcome.ADDED || outcome == TranslationOutcome.REPLACED;
    }
  }
}
