package com.box.l10n.mojito.service.rollback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitUpdatePolicyService;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

public class CurrentVariantRollbackPolicyTest {
  private final CurrentVariantRollbackService service = spy(new CurrentVariantRollbackService());
  private final TMTextUnitCurrentVariantRepository currents =
      mock(TMTextUnitCurrentVariantRepository.class);
  private final TMTextUnitUpdatePolicyService policies = mock(TMTextUnitUpdatePolicyService.class);
  private final ZonedDateTime rollbackDate = ZonedDateTime.parse("2026-01-01T00:00:00Z");
  private final CurrentVariantRollbackParameters parameters =
      new CurrentVariantRollbackParameters();
  private ThreadBoundTransactionAdvice transactionAdvice;

  @Before
  public void setUp() {
    var transactions = mock(PlatformTransactionManager.class);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    transactionAdvice = new ThreadBoundTransactionAdvice(transactions);
    service.tmTextUnitCurrentVariantRepository = currents;
    service.updatePolicyService = policies;
  }

  @After
  public void restoreTransactions() {
    transactionAdvice.close();
  }

  @Test
  public void rechecksReadOnlyPolicyAfterReadingScopeAndRollsBackOtherTargets() {
    var initiallyNormal = current(1L, 10L, 101L, TranslationUpdatePolicy.NORMAL);
    var nowLocked = current(1L, 10L, 101L, TranslationUpdatePolicy.READ_ONLY);
    var editable = current(2L, 10L, 202L, TranslationUpdatePolicy.NORMAL);
    var firstHistorical = current(1L, 10L, 100L, TranslationUpdatePolicy.NORMAL);
    var secondHistorical = current(2L, 10L, 200L, TranslationUpdatePolicy.NORMAL);
    scope(List.of(initiallyNormal, editable), List.of(firstHistorical, secondHistorical));
    when(policies.readCurrentForWrite(1L, 10L)).thenReturn(nowLocked);
    when(policies.readCurrentForWrite(2L, 10L)).thenReturn(editable);

    rollback();

    assertThat(nowLocked.getTmTextUnitVariant().getId()).isEqualTo(101L);
    assertThat(nowLocked.getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.READ_ONLY);
    assertThat(editable.getTmTextUnitVariant().getId()).isEqualTo(200L);
    verify(currents, never()).save(nowLocked);
    verify(currents, never()).delete(any());
    verify(currents).save(editable);
  }

  @Test
  public void preservesPresentPolicyAndRowIdentityWhenRestoringHistoricalTarget() {
    var present = current(1L, 10L, 101L, TranslationUpdatePolicy.PRESERVE);
    present.setId(42L);
    var historical = current(1L, 10L, 100L, TranslationUpdatePolicy.READ_ONLY);
    scope(List.of(present), List.of(historical));
    when(policies.readCurrentForWrite(1L, 10L)).thenReturn(present);

    rollback();

    assertThat(present.getId()).isEqualTo(42L);
    assertThat(present.getTmTextUnitVariant().getId()).isEqualTo(100L);
    assertThat(present.getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.PRESERVE);
    verify(currents).save(present);
    verify(currents, never()).delete(any());
  }

  @Test
  public void retainsPoliciesWhenRollingBackToBeforeTranslationExisted() {
    var preserved = current(2L, 10L, 201L, TranslationUpdatePolicy.PRESERVE);
    var normal = current(1L, 10L, 101L, TranslationUpdatePolicy.NORMAL);
    var readOnlyWithoutTarget = current(3L, 10L, null, TranslationUpdatePolicy.READ_ONLY);
    var preservedWithoutTarget = current(4L, 10L, null, TranslationUpdatePolicy.PRESERVE);
    scope(List.of(preserved, readOnlyWithoutTarget, preservedWithoutTarget, normal), List.of());
    when(policies.readCurrentForWrite(1L, 10L)).thenReturn(normal);
    when(policies.readCurrentForWrite(2L, 10L)).thenReturn(preserved);
    when(policies.readCurrentForWrite(3L, 10L)).thenReturn(readOnlyWithoutTarget);
    when(policies.readCurrentForWrite(4L, 10L)).thenReturn(preservedWithoutTarget);

    rollback();

    assertThat(preserved.getTmTextUnitVariant()).isNull();
    assertThat(preserved.getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.PRESERVE);
    assertThat(readOnlyWithoutTarget.getUpdatePolicy())
        .isEqualTo(TranslationUpdatePolicy.READ_ONLY);
    assertThat(preservedWithoutTarget.getUpdatePolicy())
        .isEqualTo(TranslationUpdatePolicy.PRESERVE);
    verify(currents).delete(normal);
    verify(currents).save(preserved);
    verify(currents, never()).delete(preserved);
    verify(currents, never()).delete(readOnlyWithoutTarget);
    verify(currents, never()).delete(preservedWithoutTarget);
    var order = inOrder(policies);
    order.verify(policies).readCurrentForWrite(1L, 10L);
    order.verify(policies).readCurrentForWrite(2L, 10L);
    order.verify(policies).readCurrentForWrite(3L, 10L);
    order.verify(policies).readCurrentForWrite(4L, 10L);
  }

  @Test
  public void doesNotResurrectHistoricalPolicyWhenRestoringMissingCurrentRow() {
    var historical = current(1L, 10L, 100L, TranslationUpdatePolicy.READ_ONLY);
    scope(List.of(), List.of(historical));
    when(policies.readCurrentForWrite(1L, 10L)).thenReturn(null);

    rollback();

    var restored = ArgumentCaptor.forClass(TMTextUnitCurrentVariant.class);
    verify(currents).save(restored.capture());
    assertThat(restored.getValue().getTmTextUnitVariant().getId()).isEqualTo(100L);
    assertThat(restored.getValue().getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.NORMAL);
  }

  @Test
  public void doesNotWriteUnchangedTargetsOrRevertPoliciesFromHistory() {
    var present = current(1L, 10L, 101L, TranslationUpdatePolicy.NORMAL);
    var historical = current(1L, 10L, 101L, TranslationUpdatePolicy.PRESERVE);
    scope(List.of(present), List.of(historical));
    when(policies.readCurrentForWrite(1L, 10L)).thenReturn(present);

    rollback();

    assertThat(present.getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.NORMAL);
    verify(currents, never()).save(any());
    verify(currents, never()).delete(any());
  }

  private void scope(
      List<TMTextUnitCurrentVariant> current, List<TMTextUnitCurrentVariant> historical) {
    doReturn(current).when(service).findCurrentVariants(1L, parameters);
    doReturn(historical).when(service).findHistoricalVariants(rollbackDate, 1L, parameters);
  }

  private void rollback() {
    service.rollbackCurrentVariantsFromTMToDate(rollbackDate, 1L, parameters);
  }

  private static TMTextUnitCurrentVariant current(
      Long unitId, Long localeId, Long variantId, TranslationUpdatePolicy policy) {
    var unit = new TMTextUnit();
    unit.setId(unitId);
    var locale = new Locale();
    locale.setId(localeId);
    var current = new TMTextUnitCurrentVariant();
    current.setTmTextUnit(unit);
    current.setLocale(locale);
    current.setUpdatePolicy(policy);
    if (variantId != null) {
      var variant = new TMTextUnitVariant();
      variant.setId(variantId);
      current.setTmTextUnitVariant(variant);
    }
    return current;
  }
}
