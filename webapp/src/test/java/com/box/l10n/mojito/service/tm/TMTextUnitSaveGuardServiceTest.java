package com.box.l10n.mojito.service.tm;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.function.Supplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

public class TMTextUnitSaveGuardServiceTest {
  private ThreadBoundTransactionAdvice transactionAdvice;
  private final UserService userService = mock(UserService.class);
  private final EntityManager entityManager = mock(EntityManager.class);
  private final TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository =
      mock(TMTextUnitCurrentVariantRepository.class);
  private final TMTextUnitSaveGuardService tmTextUnitSaveGuardService =
      new TMTextUnitSaveGuardService(
          userService, entityManager, tmTextUnitCurrentVariantRepository);
  private final TMTextUnit unit = new TMTextUnit();

  @SuppressWarnings("unchecked")
  private final Supplier<TextUnitDTO> write = mock(Supplier.class);

  @Before
  public void setup() {
    var transactions = mock(PlatformTransactionManager.class);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    transactionAdvice = new ThreadBoundTransactionAdvice(transactions);
    when(entityManager.find(TMTextUnit.class, 1L, LockModeType.PESSIMISTIC_WRITE)).thenReturn(unit);
  }

  @After
  public void restoreTransactions() {
    transactionAdvice.close();
  }

  @Test
  public void absentBaselineIsCheckedUnderParentLockBeforeWriting() {
    TextUnitDTO saved = new TextUnitDTO();
    when(write.get()).thenReturn(saved);
    assertThat(tmTextUnitSaveGuardService.save(1L, 2L, null, write)).isSameAs(saved);
    var order = inOrder(userService, entityManager, tmTextUnitCurrentVariantRepository, write);
    order.verify(userService).checkUserCanEditLocale(2L);
    order.verify(entityManager).find(TMTextUnit.class, 1L, LockModeType.PESSIMISTIC_WRITE);
    order.verify(entityManager).refresh(unit, LockModeType.PESSIMISTIC_WRITE);
    order.verify(tmTextUnitCurrentVariantRepository).findForUpdateByLocaleIdAndTmTextUnitId(2L, 1L);
    order.verify(write).get();
  }

  @Test
  public void acceptsOnlyTheExactCurrentVariantAndRefreshesLockedEntity() {
    var current = current(9L);
    when(tmTextUnitCurrentVariantRepository.findForUpdateByLocaleIdAndTmTextUnitId(2L, 1L))
        .thenReturn(current);
    tmTextUnitSaveGuardService.save(1L, 2L, 9L, write);
    verify(entityManager).refresh(current, LockModeType.PESSIMISTIC_WRITE);
    verify(write).get();
    reset(write);
    conflict(8L);
    conflict(null);
    verifyNoInteractions(write);
  }

  @Test
  public void removedTranslationConflictsWithItsOldBaselineButCanBeRecreated() {
    conflict(9L);
    var tombstone = new TMTextUnitCurrentVariant();
    when(tmTextUnitCurrentVariantRepository.findForUpdateByLocaleIdAndTmTextUnitId(2L, 1L))
        .thenReturn(tombstone);
    conflict(9L);
    tmTextUnitSaveGuardService.save(1L, 2L, null, write);
    verify(write).get();
    reset(write);
    var recreated = new TMTextUnitVariant();
    recreated.setId(10L);
    tombstone.setTmTextUnitVariant(recreated);
    conflict(null);
    verifyNoInteractions(write);
  }

  @Test
  public void authorizationAndInvalidBaselineCannotInvokeWriter() {
    doThrow(new AccessDeniedException("denied")).when(userService).checkUserCanEditLocale(2L);
    assertThatThrownBy(() -> tmTextUnitSaveGuardService.save(1L, 2L, null, write))
        .isInstanceOf(AccessDeniedException.class);
    assertThatThrownBy(() -> tmTextUnitSaveGuardService.save(1L, 2L, -1L, write))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
    verifyNoInteractions(entityManager, tmTextUnitCurrentVariantRepository, write);
  }

  private void conflict(Long baseline) {
    assertThatThrownBy(() -> tmTextUnitSaveGuardService.save(1L, 2L, baseline, write))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
  }

  private TMTextUnitCurrentVariant current(Long variantId) {
    var variant = new TMTextUnitVariant();
    variant.setId(variantId);
    var current = new TMTextUnitCurrentVariant();
    current.setTmTextUnitVariant(variant);
    return current;
  }
}
