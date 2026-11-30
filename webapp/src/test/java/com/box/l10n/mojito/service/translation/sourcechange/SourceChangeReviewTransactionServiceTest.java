package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.entity.review.ReviewProject;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnit;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.review.ReviewProjectNotificationOutboxService;
import com.box.l10n.mojito.service.review.ReviewProjectService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.Before;
import org.junit.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public class SourceChangeReviewTransactionServiceTest {
  private final EntityManager entities = mock(EntityManager.class);
  private final TMTextUnitCurrentVariantRepository currents =
      mock(TMTextUnitCurrentVariantRepository.class);
  private final SourceChangeReceiptRepository receipts = mock(SourceChangeReceiptRepository.class);
  private final SourceChangeJson json = mock(SourceChangeJson.class);
  private final ReviewProjectService reviews = mock(ReviewProjectService.class);
  private final TMTextUnitRevisionService revisions = mock(TMTextUnitRevisionService.class);
  private final ReviewProjectNotificationOutboxService notifications =
      mock(ReviewProjectNotificationOutboxService.class);
  private final SourceChangeReviewTransactionService service =
      new SourceChangeReviewTransactionService(
          entities, currents, receipts, json, reviews, revisions, notifications);
  private final User operator = new User();
  private final ReviewProjectOptions options =
      new ReviewProjectOptions(
          "Source correction", null, null, ZonedDateTime.parse("2030-01-01T12:00:00Z"), false);
  private final TranslationResult target =
      new TranslationResult(
          2L,
          "fr",
          11L,
          21L,
          Decision.REUSE,
          "Example target",
          TMTextUnitVariant.Status.APPROVED,
          true);
  private final TMTextUnitCurrentVariant current = new TMTextUnitCurrentVariant();
  private final TMTextUnit unit = new TMTextUnit();
  private final TMTextUnitVariant variant = new TMTextUnitVariant();

  @Before
  public void setup() {
    operator.setId(7L);
    unit.setId(11L);
    variant.setId(21L);
    variant.setContent("Example target");
    variant.setStatus(TMTextUnitVariant.Status.APPROVED);
    variant.setIncludedInLocalizedFile(true);
    current.setTmTextUnitVariant(variant);
    when(revisions.watch(11L, 2L)).thenReturn(true);
    when(json.hash(any())).thenReturn("payload");
    when(json.write(any())).thenReturn("receipt");
    when(receipts.findByImportIdAndItemId("import", "review:fr")).thenReturn(Optional.empty());
    when(currents.findByLocale_IdAndTmTextUnit_Id(2L, 11L)).thenReturn(current);
  }

  @Test
  public void replayReturnsSavedIdsWithoutCreatingOrReadingTranslations() {
    when(receipts.findByImportIdAndItemId("import", "review:fr"))
        .thenReturn(
            Optional.of(new SourceChangeReceipt("import", "review:fr", "payload", "receipt", 7L)));
    when(json.read("receipt", ReviewResult.class))
        .thenReturn(new ReviewResult("CREATED", List.of(9L), null));
    assertThat(apply()).containsExactly(9L);
    verifyNoInteractions(entities, currents, reviews, revisions, notifications);
    verify(receipts, never()).saveAndFlush(any());
  }

  @Test
  public void changedPayloadOrOwnerCannotReuseReceipt() {
    for (var receipt :
        List.of(
            new SourceChangeReceipt("import", "review:fr", "different", "receipt", 7L),
            new SourceChangeReceipt("import", "review:fr", "payload", "receipt", 8L))) {
      when(receipts.findByImportIdAndItemId("import", "review:fr"))
          .thenReturn(Optional.of(receipt));
      assertThatThrownBy(this::apply).isInstanceOf(IllegalArgumentException.class);
    }
    verifyNoInteractions(reviews, currents);
  }

  @Test
  public void changedStatusInclusionPolicyOrVersionBlocksReviewCreation() {
    variant.setStatus(TMTextUnitVariant.Status.REVIEW_NEEDED);
    assertThatThrownBy(this::apply).isInstanceOf(IllegalStateException.class);
    variant.setStatus(TMTextUnitVariant.Status.APPROVED);
    variant.setIncludedInLocalizedFile(false);
    assertThatThrownBy(this::apply).isInstanceOf(IllegalStateException.class);
    variant.setIncludedInLocalizedFile(true);
    current.setUpdatePolicy(TranslationUpdatePolicy.READ_ONLY);
    assertThatThrownBy(this::apply).isInstanceOf(IllegalStateException.class);
    current.setUpdatePolicy(TranslationUpdatePolicy.NORMAL);
    variant.setId(22L);
    assertThatThrownBy(this::apply).isInstanceOf(IllegalStateException.class);
    verifyNoInteractions(reviews);
    verify(receipts, never()).saveAndFlush(any());
  }

  @Test
  public void exactMembershipCreatesReceiptAndMissingMembershipFails() {
    when(reviews.createSnapshotReviewProject(
            anyString(), anyLong(), isNull(), any(), anyBoolean(), anyLong(), anyList()))
        .thenReturn(new ReviewProjectService.SnapshotReviewResult(8L, List.of(9L)));
    @SuppressWarnings("unchecked")
    TypedQuery<ReviewProjectTextUnit> query = mock(TypedQuery.class);
    when(entities.createQuery(anyString(), eq(ReviewProjectTextUnit.class))).thenReturn(query);
    when(query.setParameter("ids", List.of(9L))).thenReturn(query);
    var locale = new Locale();
    locale.setId(2L);
    var project = new ReviewProject();
    project.setLocale(locale);
    var member = new ReviewProjectTextUnit();
    member.setTmTextUnit(unit);
    member.setTmTextUnitVariant(variant);
    member.setReviewProject(project);
    when(query.getResultList()).thenReturn(List.of(member));
    assertThat(apply()).containsExactly(9L);
    verify(receipts).saveAndFlush(any(SourceChangeReceipt.class));
    verify(notifications).enqueue(8L);
    var order = inOrder(revisions, currents, reviews, receipts, notifications);
    order.verify(revisions).watch(11L, 2L);
    order.verify(currents).findByLocale_IdAndTmTextUnit_Id(2L, 11L);
    order
        .verify(reviews)
        .createSnapshotReviewProject(
            "Source correction",
            2L,
            null,
            options.dueDate(),
            false,
            7L,
            List.of(new ReviewProjectService.ReviewSnapshot(11L, 21L)));
    order.verify(receipts).saveAndFlush(any());
    order.verify(notifications).enqueue(8L);
    verifyNoMoreInteractions(notifications);
    clearInvocations(receipts, notifications);
    when(query.getResultList()).thenReturn(List.of());
    assertThatThrownBy(this::apply)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("membership");
    verify(receipts, never()).saveAndFlush(any());
    verifyNoInteractions(notifications);
  }

  @Test
  public void recoveryReadsWinningReceiptInASeparateReadTransaction() throws Exception {
    when(receipts.findByImportIdAndItemId("import", "review:fr"))
        .thenReturn(
            Optional.of(new SourceChangeReceipt("import", "review:fr", "payload", "receipt", 7L)));
    when(json.read("receipt", ReviewResult.class))
        .thenReturn(new ReviewResult("CREATED", List.of(9L), null));
    assertThat(service.replayAfterFailure("import", "fr", options, List.of(target), operator))
        .containsExactly(9L);
    var annotation =
        SourceChangeReviewTransactionService.class
            .getMethod(
                "replayAfterFailure",
                String.class,
                String.class,
                ReviewProjectOptions.class,
                List.class,
                User.class)
            .getAnnotation(Transactional.class);
    assertThat(annotation.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    assertThat(annotation.readOnly()).isTrue();
    verifyNoInteractions(entities, currents, reviews, revisions, notifications);
  }

  @Test
  public void reviewAndReceiptUseIndependentRollbackTransaction() throws Exception {
    var annotation =
        SourceChangeReviewTransactionService.class
            .getMethod(
                "create",
                String.class,
                String.class,
                ReviewProjectOptions.class,
                List.class,
                User.class)
            .getAnnotation(Transactional.class);
    assertThat(annotation.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
    assertThat(annotation.rollbackFor()).contains(Exception.class);
  }

  private List<Long> apply() {
    return service.create("import", "fr", options, List.of(target), operator);
  }
}
