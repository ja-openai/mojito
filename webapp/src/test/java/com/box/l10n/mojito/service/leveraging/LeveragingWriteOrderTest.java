package com.box.l10n.mojito.service.leveraging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.AddTMTextUnitCurrentVariantResult;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

public class LeveragingWriteOrderTest {
  private final TMService tm = mock(TMService.class);
  private final UserService users = mock(UserService.class);
  private ThreadBoundTransactionAdvice transactionAdvice;

  @Before
  public void setUp() {
    var transactions = mock(PlatformTransactionManager.class);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    transactionAdvice = new ThreadBoundTransactionAdvice(transactions);
    var current = new TMTextUnitCurrentVariant();
    current.setId(50L);
    when(tm.importTMTextUnitCurrentVariantWithResult(
            anyLong(), anyLong(), anyString(), any(), any(), anyBoolean(), any(), any()))
        .thenReturn(new AddTMTextUnitCurrentVariantResult(false, current));
  }

  @After
  public void restoreTransactions() {
    transactionAdvice.close();
  }

  @Test
  public void leveragingOrdersDestinationThenLocaleWithoutChangingChosenSource() {
    AbstractLeverager leverager =
        new AbstractLeverager() {
          @Override
          public List<TextUnitDTO> getLeveragingMatches(
              TMTextUnit unit, Long sourceTmId, Long sourceAssetId) {
            return new ArrayList<>(
                List.of(translation(90L, 20L), translation(90L, 10L), translation(80L, 5L)));
          }

          @Override
          public boolean isTranslationNeededIfUniqueMatch() {
            return false;
          }

          @Override
          public String getType() {
            return "test";
          }
        };
    leverager.tmService = tm;
    leverager.userService = users;
    var first = new TMTextUnit();
    first.setId(1L);
    var second = new TMTextUnit();
    second.setId(2L);
    var remaining = new ArrayList<>(List.of(second, first));

    leverager.performLeveragingFor(remaining, null, null);

    assertThat(remaining).isEmpty();
    assertOrderedImports();
  }

  @Test
  public void explicitCopyOrdersByDestinationRatherThanSourceMapOrder() {
    var service = new LeveragingService();
    service.tmService = tm;
    service.userService = users;
    service.textUnitSearcher = mock(TextUnitSearcher.class);
    when(service.textUnitSearcher.search(any()))
        .thenReturn(List.of(translation(90L, 20L), translation(90L, 10L)));
    var copies = new LinkedHashMap<Long, Long>();
    copies.put(90L, 2L);
    copies.put(100L, 1L);

    service.copyTranslationBetweenTextUnits(copies);

    assertOrderedImports();
  }

  private void assertOrderedImports() {
    var unitIds = ArgumentCaptor.forClass(Long.class);
    var localeIds = ArgumentCaptor.forClass(Long.class);
    verify(tm, times(4))
        .importTMTextUnitCurrentVariantWithResult(
            unitIds.capture(),
            localeIds.capture(),
            anyString(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any());
    assertThat(unitIds.getAllValues()).containsExactly(1L, 1L, 2L, 2L);
    assertThat(localeIds.getAllValues()).containsExactly(10L, 20L, 10L, 20L);
  }

  private static TextUnitDTO translation(Long sourceId, Long localeId) {
    var translation = new TextUnitDTO();
    translation.setTmTextUnitId(sourceId);
    translation.setLocaleId(localeId);
    translation.setTarget("Translated text");
    translation.setStatus(TMTextUnitVariant.Status.APPROVED);
    return translation;
  }
}
