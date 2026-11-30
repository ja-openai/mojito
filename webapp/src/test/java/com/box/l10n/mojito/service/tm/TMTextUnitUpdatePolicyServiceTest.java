package com.box.l10n.mojito.service.tm;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.TM;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

public class TMTextUnitUpdatePolicyServiceTest {
  private final EntityManager entities = mock(EntityManager.class);
  private final TMTextUnitRevisionService revisions = mock(TMTextUnitRevisionService.class);
  private final TMTextUnitCurrentVariantRepository currents =
      mock(TMTextUnitCurrentVariantRepository.class);
  private final TMTextUnitUpdatePolicyService policies =
      new TMTextUnitUpdatePolicyService(entities, currents, revisions);
  private final TMTextUnit unit = new TMTextUnit();
  private final Locale locale = new Locale();
  private ThreadBoundTransactionAdvice transactions;

  @Before
  public void setup() {
    when(revisions.watch(1L, 2L)).thenReturn(true);
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    transactions = new ThreadBoundTransactionAdvice(manager);
    unit.setId(1L);
    unit.setTm(new TM());
    unit.setAsset(new Asset());
    locale.setId(2L);
    when(entities.find(TMTextUnit.class, 1L)).thenReturn(unit);
    when(entities.getReference(TMTextUnit.class, 1L)).thenReturn(unit);
    when(entities.find(Locale.class, 2L)).thenReturn(locale);
  }

  @After
  public void tearDown() {
    transactions.close();
  }

  @Test
  public void absentTranslationDefaultsToNormalWithoutCreatingARow() {
    assertThat(policies.get(1L, 2L).updatePolicy()).isEqualTo(TranslationUpdatePolicy.NORMAL);
    verify(currents, never()).save(any());
  }

  @Test
  public void policyCanBeSetBeforeFirstTranslationAndWatchesBeforeReading() {
    policies.update(1L, 2L, TranslationUpdatePolicy.NORMAL, TranslationUpdatePolicy.READ_ONLY);
    var captor = ArgumentCaptor.forClass(TMTextUnitCurrentVariant.class);
    var order = inOrder(revisions, entities, currents);
    order.verify(revisions).watch(1L, 2L);
    order.verify(entities).find(TMTextUnit.class, 1L);
    order.verify(currents).findByLocale_IdAndTmTextUnit_Id(2L, 1L);
    verify(currents).save(captor.capture());
    assertThat(captor.getValue().getTmTextUnitVariant()).isNull();
    assertThat(captor.getValue().getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.READ_ONLY);
    assertThat(captor.getValue().getTmTextUnit()).isSameAs(unit);
  }

  @Test
  public void expectedPolicyRejectsStaleChangeAndLockedPolicyCanBeUnlocked() {
    var current = current(TranslationUpdatePolicy.READ_ONLY, false);
    when(currents.findByLocale_IdAndTmTextUnit_Id(2L, 1L)).thenReturn(current);
    assertThatThrownBy(
            () ->
                policies.update(
                    1L, 2L, TranslationUpdatePolicy.NORMAL, TranslationUpdatePolicy.PRESERVE))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    verify(currents, never()).save(any());
    policies.update(1L, 2L, TranslationUpdatePolicy.READ_ONLY, TranslationUpdatePolicy.NORMAL);
    assertThat(current.getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.NORMAL);
    assertThat(current.getTmTextUnitVariant()).isNull();
    verify(entities, atLeastOnce()).refresh(current);
  }

  @Test
  public void preserveAllowsFirstTranslationButNotAutomaticReplacement() {
    assertThat(
            TMTextUnitUpdatePolicyService.blocksAutomaticWrite(
                current(TranslationUpdatePolicy.PRESERVE, false)))
        .isFalse();
    assertThat(
            TMTextUnitUpdatePolicyService.blocksAutomaticWrite(
                current(TranslationUpdatePolicy.PRESERVE, true)))
        .isTrue();
    assertThat(
            TMTextUnitUpdatePolicyService.blocksAutomaticWrite(
                current(TranslationUpdatePolicy.READ_ONLY, false)))
        .isTrue();
    TMTextUnitUpdatePolicyService.requireEditable(current(TranslationUpdatePolicy.PRESERVE, true));
  }

  @Test
  public void nestedReadsKeepTheTransactionsOwnPolicyChange() {
    var current = current(TranslationUpdatePolicy.NORMAL, true);
    when(currents.findByLocale_IdAndTmTextUnit_Id(2L, 1L)).thenReturn(current);
    when(revisions.watch(1L, 2L)).thenReturn(true, false);

    policies.readCurrentForWrite(1L, 2L).setUpdatePolicy(TranslationUpdatePolicy.PRESERVE);
    assertThat(policies.readCurrentForWrite(1L, 2L).getUpdatePolicy())
        .isEqualTo(TranslationUpdatePolicy.PRESERVE);

    verify(entities, times(1)).refresh(current);
  }

  @Test
  public void firstReadRefreshesVariantMetadataWithoutDiscardingLaterLocalEdits() {
    var current = current(TranslationUpdatePolicy.NORMAL, true);
    var variant = current.getTmTextUnitVariant();
    when(currents.findByLocale_IdAndTmTextUnit_Id(2L, 1L)).thenReturn(current);
    when(revisions.watch(1L, 2L)).thenReturn(true, false);
    doAnswer(
            ignored -> {
              variant.setStatus(TMTextUnitVariant.Status.REVIEW_NEEDED);
              variant.setIncludedInLocalizedFile(false);
              return null;
            })
        .when(entities)
        .refresh(variant);

    policies.readCurrentForWrite(1L, 2L);
    assertThat(variant.getStatus()).isEqualTo(TMTextUnitVariant.Status.REVIEW_NEEDED);
    assertThat(variant.isIncludedInLocalizedFile()).isFalse();
    variant.setStatus(TMTextUnitVariant.Status.APPROVED);
    variant.setIncludedInLocalizedFile(true);
    policies.readCurrentForWrite(1L, 2L);
    assertThat(variant.getStatus()).isEqualTo(TMTextUnitVariant.Status.APPROVED);
    assertThat(variant.isIncludedInLocalizedFile()).isTrue();
    var order = inOrder(entities);
    order.verify(entities).refresh(current);
    order.verify(entities).refresh(variant);
    verify(entities, times(1)).refresh(current);
    verify(entities, times(1)).refresh(variant);
  }

  @Test
  public void directCurrentCreationRegistersRevisionBeforeSaving() {
    var service = new TMService();
    service.entityManager = entities;
    service.tmTextUnitCurrentVariantRepository = currents;
    service.updatePolicies = mock(TMTextUnitUpdatePolicyService.class);
    service.makeTMTextUnitVariantCurrent(3L, 1L, 2L, 9L, 4L);
    var order = inOrder(service.updatePolicies, currents);
    order.verify(service.updatePolicies).readCurrentForWrite(1L, 2L);
    order.verify(currents).save(any(TMTextUnitCurrentVariant.class));
  }

  @Test
  public void sourceLocaleCannotReceiveATranslationPolicy() {
    var repository = new com.box.l10n.mojito.entity.Repository();
    repository.setSourceLocale(locale);
    unit.getAsset().setRepository(repository);
    assertThatThrownBy(
            () ->
                policies.update(
                    1L, 2L, TranslationUpdatePolicy.NORMAL, TranslationUpdatePolicy.READ_ONLY))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    verify(currents, never()).save(any());
  }

  @Test
  public void terminalPersistenceRechecksPolicyInsteadOfTrustingPreloadedRow() {
    var service = new TMService();
    service.updatePolicies = mock(TMTextUnitUpdatePolicyService.class);
    service.tmTextUnitVariantRepository = mock(TMTextUnitVariantRepository.class);
    var locked = current(TranslationUpdatePolicy.READ_ONLY, false);
    when(service.updatePolicies.readCurrentForWrite(1L, 2L)).thenReturn(locked);
    var result =
        service.importTMTextUnitCurrentVariantWithResult(
            current(TranslationUpdatePolicy.NORMAL, true),
            3L,
            4L,
            1L,
            2L,
            "candidate",
            null,
            TMTextUnitVariant.Status.APPROVED,
            true,
            null,
            null);
    assertThat(result.isSkippedByUpdatePolicy()).isTrue();
    assertThat(result.isTmTextUnitCurrentVariantUpdated()).isFalse();
    assertThat(result.getTmTextUnitCurrentVariant()).isSameAs(locked);
    assertThatThrownBy(
            () ->
                service.addTMTextUnitCurrentVariantWithResult(
                    null,
                    3L,
                    4L,
                    1L,
                    2L,
                    "manual edit",
                    null,
                    TMTextUnitVariant.Status.APPROVED,
                    true,
                    null,
                    null))
        .isInstanceOf(ResponseStatusException.class);
    verifyNoInteractions(service.tmTextUnitVariantRepository);
  }

  @Test
  public void preserveSkipsImportEvenWhenItClaimsAlwaysImport() {
    var service = new TMService();
    service.updatePolicies = mock(TMTextUnitUpdatePolicyService.class);
    var current = current(TranslationUpdatePolicy.PRESERVE, true);
    when(service.updatePolicies.readCurrentForWrite(1L, 2L)).thenReturn(current);
    var result =
        service.importTMTextUnitCurrentVariantWithResult(
            null,
            3L,
            4L,
            1L,
            2L,
            "replacement",
            null,
            TMTextUnitVariant.Status.APPROVED,
            true,
            null,
            null);
    assertThat(result.isSkippedByUpdatePolicy()).isTrue();
    assertThat(current.getTmTextUnitVariant().getContent()).isEqualTo("saved");
  }

  @Test
  public void readOnlyAllowsExactNoOpButNoTargetOrStatusChange() {
    var service = new TMService();
    service.updatePolicies = mock(TMTextUnitUpdatePolicyService.class);
    var current = current(TranslationUpdatePolicy.READ_ONLY, true);
    when(service.updatePolicies.readCurrentForWrite(1L, 2L)).thenReturn(current);
    var noOp =
        service.addTMTextUnitCurrentVariantWithResult(
            null,
            3L,
            4L,
            1L,
            2L,
            "saved",
            null,
            TMTextUnitVariant.Status.APPROVED,
            true,
            null,
            null);
    assertThat(noOp.isTmTextUnitCurrentVariantUpdated()).isFalse();
    assertThat(noOp.isSkippedByUpdatePolicy()).isFalse();
    assertThatThrownBy(
            () ->
                service.addTMTextUnitCurrentVariantWithResult(
                    null,
                    3L,
                    4L,
                    1L,
                    2L,
                    "saved",
                    null,
                    TMTextUnitVariant.Status.REVIEW_NEEDED,
                    true,
                    null,
                    null))
        .isInstanceOf(ResponseStatusException.class);
  }

  @Test
  public void preserveAllowsExplicitReplacementWithoutChangingPolicy() {
    var service = spy(new TMService());
    service.updatePolicies = mock(TMTextUnitUpdatePolicyService.class);
    service.tmTextUnitCurrentVariantRepository = currents;
    var current = current(TranslationUpdatePolicy.PRESERVE, true);
    when(service.updatePolicies.readCurrentForWrite(1L, 2L)).thenReturn(current);
    var replacement = new TMTextUnitVariant();
    replacement.setId(9L);
    replacement.setContent("edited");
    doReturn(replacement)
        .when(service)
        .addTMTextUnitVariant(
            1L, 2L, "edited", null, TMTextUnitVariant.Status.APPROVED, true, null, null);
    var result =
        service.addTMTextUnitCurrentVariantWithResult(
            null,
            3L,
            4L,
            1L,
            2L,
            "edited",
            null,
            TMTextUnitVariant.Status.APPROVED,
            true,
            null,
            null);
    assertThat(result.isTmTextUnitCurrentVariantUpdated()).isTrue();
    assertThat(current.getTmTextUnitVariant()).isSameAs(replacement);
    assertThat(current.getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.PRESERVE);
    verify(currents).save(current);
  }

  @Test
  public void deleteAndBulkStatusCannotBypassReadOnly() {
    var service = new TMTextUnitCurrentVariantService();
    service.tmTextUnitCurrentVariantRepository = currents;
    service.updatePolicies = policies;
    service.tmService = mock(TMService.class);
    var current = current(TranslationUpdatePolicy.READ_ONLY, true);
    when(currents.findById(8L)).thenReturn(java.util.Optional.of(current));
    when(currents.findByLocale_IdAndTmTextUnit_Id(2L, 1L)).thenReturn(current);
    assertThatThrownBy(() -> service.removeCurrentVariant(8L))
        .isInstanceOf(ResponseStatusException.class);
    assertThatThrownBy(
            () ->
                service.updateCurrentVariantStatuses(
                    java.util.List.of(8L), TMTextUnitVariant.Status.REVIEW_NEEDED, true))
        .isInstanceOf(ResponseStatusException.class);
    assertThat(current.getTmTextUnitVariant()).isNotNull();
    verify(currents, never()).save(any());
    verifyNoInteractions(service.tmService);
  }

  private TMTextUnitCurrentVariant current(TranslationUpdatePolicy policy, boolean translated) {
    var current = new TMTextUnitCurrentVariant();
    current.setTmTextUnit(unit);
    current.setLocale(locale);
    current.setUpdatePolicy(policy);
    if (translated) {
      var variant = new TMTextUnitVariant();
      variant.setContent("saved");
      variant.setContentMD5(org.apache.commons.codec.digest.DigestUtils.md5Hex("saved"));
      variant.setStatus(TMTextUnitVariant.Status.APPROVED);
      variant.setIncludedInLocalizedFile(true);
      current.setTmTextUnitVariant(variant);
    }
    return current;
  }
}
