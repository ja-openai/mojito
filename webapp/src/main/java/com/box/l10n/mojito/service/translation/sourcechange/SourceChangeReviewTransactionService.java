package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;

import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnit;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.review.ReviewProjectNotificationOutboxService;
import com.box.l10n.mojito.service.review.ReviewProjectService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import jakarta.persistence.EntityManager;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One locale's project and receipt commit together, independently of the source writes. */
@Service
public class SourceChangeReviewTransactionService {
  private final EntityManager entities;
  private final TMTextUnitCurrentVariantRepository currents;
  private final SourceChangeReceiptRepository receipts;
  private final SourceChangeJson json;
  private final ReviewProjectService reviews;
  private final TMTextUnitRevisionService revisions;
  private final ReviewProjectNotificationOutboxService notifications;

  public SourceChangeReviewTransactionService(
      EntityManager entities,
      TMTextUnitCurrentVariantRepository currents,
      SourceChangeReceiptRepository receipts,
      SourceChangeJson json,
      ReviewProjectService reviews,
      TMTextUnitRevisionService revisions,
      ReviewProjectNotificationOutboxService notifications) {
    this.entities = entities;
    this.currents = currents;
    this.receipts = receipts;
    this.json = json;
    this.reviews = reviews;
    this.revisions = revisions;
    this.notifications = notifications;
  }

  @Transactional(
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.READ_COMMITTED,
      rollbackFor = Exception.class)
  public List<Long> create(
      String importId,
      String locale,
      ReviewProjectOptions options,
      List<TranslationResult> targets,
      User operator) {
    String itemId = "review:" + locale;
    String hash = json.hash(new ReviewPayload(options, targets));
    List<Long> replayed = replay(importId, itemId, hash, operator);
    if (replayed != null) return replayed;
    List<Long> ids =
        targets.stream().map(TranslationResult::tmTextUnitId).distinct().sorted().toList();
    if (ids.size() != targets.size() || ids.isEmpty()) {
      throw new IllegalArgumentException(
          "Review requires one saved translation per source and locale.");
    }
    for (TranslationResult target : targets) {
      boolean firstRead = revisions.watch(target.tmTextUnitId(), target.localeId());
      var current =
          currents.findByLocale_IdAndTmTextUnit_Id(target.localeId(), target.tmTextUnitId());
      if (firstRead && current != null) entities.refresh(current);
      var variant = current == null ? null : current.getTmTextUnitVariant();
      if (firstRead && variant != null) entities.refresh(variant);
      if (!Objects.equals(locale, target.locale())
          || variant == null
          || current.getUpdatePolicy() != TranslationUpdatePolicy.NORMAL
          || !Objects.equals(variant.getId(), target.tmTextUnitVariantId())
          || !Objects.equals(variant.getContent(), target.target())
          || variant.getStatus() != target.status()
          || variant.isIncludedInLocalizedFile() != target.includedInLocalizedFile()) {
        throw new IllegalStateException(
            "A saved translation changed before review creation; review it separately.");
      }
    }
    var result =
        reviews.createSnapshotReviewProject(
            options.name(),
            targets.getFirst().localeId(),
            options.teamId(),
            options.dueDate() == null
                ? ZonedDateTime.now(ZoneOffset.UTC).plusDays(7)
                : options.dueDate(),
            Boolean.TRUE.equals(options.assignTranslator()),
            operator.getId(),
            targets.stream()
                .map(
                    target ->
                        new ReviewProjectService.ReviewSnapshot(
                            target.tmTextUnitId(), target.tmTextUnitVariantId()))
                .toList());
    if (result == null
        || result.requestId() == null
        || result.projectIds() == null
        || result.projectIds().size() != 1) {
      throw new IllegalStateException(
          "The review project could not be created for all saved translations.");
    }
    var members =
        entities
            .createQuery(
                "select member from ReviewProjectTextUnit member where member.reviewProject.id in :ids",
                ReviewProjectTextUnit.class)
            .setParameter("ids", result.projectIds())
            .getResultList();
    Set<ReviewMember> expected =
        targets.stream()
            .map(
                target ->
                    new ReviewMember(
                        target.tmTextUnitId(), target.tmTextUnitVariantId(), target.localeId()))
            .collect(Collectors.toSet());
    Set<ReviewMember> actual =
        members.stream()
            .map(
                member ->
                    new ReviewMember(
                        member.getTmTextUnit().getId(),
                        member.getTmTextUnitVariant() == null
                            ? null
                            : member.getTmTextUnitVariant().getId(),
                        member.getReviewProject().getLocale().getId()))
            .collect(Collectors.toSet());
    if (members.size() != expected.size() || !actual.equals(expected)) {
      throw new IllegalStateException(
          "Review membership did not match the saved source and locale pairs.");
    }
    receipts.saveAndFlush(
        new SourceChangeReceipt(
            importId,
            itemId,
            hash,
            json.write(new ReviewResult("CREATED", result.projectIds(), null)),
            operator.getId()));
    notifications.enqueue(result.requestId());
    return result.projectIds();
  }

  /** Called by the facade only after the losing transaction has fully rolled back. */
  @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
  public List<Long> replayAfterFailure(
      String importId,
      String locale,
      ReviewProjectOptions options,
      List<TranslationResult> targets,
      User operator) {
    return replay(
        importId, "review:" + locale, json.hash(new ReviewPayload(options, targets)), operator);
  }

  private List<Long> replay(String importId, String itemId, String hash, User operator) {
    var previous = receipts.findByImportIdAndItemId(importId, itemId);
    if (previous.isEmpty()) return null;
    var receipt = previous.get();
    if (!Objects.equals(receipt.getOperatorUserId(), operator.getId())
        || !Objects.equals(receipt.getPayloadHash(), hash)) {
      throw new IllegalArgumentException(
          "This import already has a different review request for " + itemId);
    }
    return json.read(receipt.getResultJson(), ReviewResult.class).projectIds();
  }

  private record ReviewPayload(ReviewProjectOptions options, List<TranslationResult> targets) {}

  private record ReviewMember(Long sourceId, Long variantId, Long localeId) {}
}
