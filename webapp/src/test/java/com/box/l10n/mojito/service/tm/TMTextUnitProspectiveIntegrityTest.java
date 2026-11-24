package com.box.l10n.mojito.service.tm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.PluralForm;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerFactory;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.MessageFormatIntegrityChecker;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.PluralIntegrityCheckerRelaxer;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.TextUnitIntegrityChecker;
import com.box.l10n.mojito.service.locale.LocaleRepository;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

public class TMTextUnitProspectiveIntegrityTest {

  private final TMTextUnitIntegrityCheckService service = new TMTextUnitIntegrityCheckService();
  private final IntegrityCheckerFactory factory = mock(IntegrityCheckerFactory.class);
  private final TextUnitIntegrityChecker checker = mock(TextUnitIntegrityChecker.class);
  private final PluralIntegrityCheckerRelaxer relaxer = mock(PluralIntegrityCheckerRelaxer.class);
  private final TMTextUnitRepository units = mock(TMTextUnitRepository.class);
  private final LocaleRepository locales = mock(LocaleRepository.class);
  private final Asset asset = new Asset();
  private final TMTextUnit proposed = new TMTextUnit();
  private ThreadBoundTransactionAdvice transactionAdvice;

  @Before
  public void setup() {
    var transactions = mock(PlatformTransactionManager.class);
    when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    transactionAdvice = new ThreadBoundTransactionAdvice(transactions);
    service.integrityCheckerFactory = factory;
    service.pluralIntegrityCheckerRelaxer = relaxer;
    service.tmTextUnitRepository = units;
    service.localeRepository = locales;
    proposed.setAsset(asset);
    proposed.setContent("Welcome, {visitor}");
    when(factory.getTextUnitCheckers(asset)).thenReturn(Set.of(checker));
  }

  @After
  public void restoreTransactions() {
    transactionAdvice.close();
  }

  @Test
  public void unpersistedSourceUsesItsAssetAndAuthoritativeTargetLocaleWithoutDatabaseLookup() {
    service.checkProspectiveTranslation(proposed, "Bienvenue, {visitor}", "fr-CA");

    verify(factory).getTextUnitCheckers(asset);
    verify(checker).check("Welcome, {visitor}", "Bienvenue, {visitor}", "fr-CA");
    verifyNoMoreInteractions(checker);
    verifyNoInteractions(units, locales, relaxer);
    assertThat(proposed.getId()).isNull();
    assertThat(proposed.getContent()).isEqualTo("Welcome, {visitor}");
  }

  @Test
  public void configuredMessageFormatCheckerRejectsTargetForTheOldSource() {
    when(factory.getTextUnitCheckers(asset))
        .thenReturn(Set.of(new MessageFormatIntegrityChecker()));
    proposed.setContent("Welcome, {guest}");

    assertThatThrownBy(
            () -> service.checkProspectiveTranslation(proposed, "Bienvenue, {visitor}", "fr"))
        .isInstanceOf(IntegrityCheckException.class);

    verifyNoInteractions(units, locales, relaxer);
  }

  @Test
  public void ordinaryCheckerFailureIsPropagatedWithoutPluralRelaxation() {
    var failure = new IntegrityCheckException("Invalid candidate");
    doThrow(failure).when(checker).check(proposed.getContent(), "candidate", "fr");

    assertThatThrownBy(() -> service.checkProspectiveTranslation(proposed, "candidate", "fr"))
        .isSameAs(failure);

    verifyNoInteractions(units, locales, relaxer);
  }

  @Test
  public void allowedPluralRelaxationDoesNotSkipOtherConfiguredCheckers() {
    PluralForm plural = new PluralForm();
    plural.setName("one");
    proposed.setPluralForm(plural);
    proposed.setContent("{count} items");
    TextUnitIntegrityChecker other = mock(TextUnitIntegrityChecker.class);
    when(factory.getTextUnitCheckers(asset))
        .thenReturn(new LinkedHashSet<>(List.of(checker, other)));
    doThrow(new IntegrityCheckException("Missing count"))
        .when(checker)
        .check("{count} items", "un article", "fr");
    when(relaxer.shouldRelaxIntegrityCheck("{count} items", "un article", "one", checker))
        .thenReturn(true);

    service.checkProspectiveTranslation(proposed, "un article", "fr");

    verify(relaxer).shouldRelaxIntegrityCheck("{count} items", "un article", "one", checker);
    verify(other).check("{count} items", "un article", "fr");
    verifyNoInteractions(units, locales);
  }

  @Test
  public void rejectedPluralRelaxationRetainsOriginalCheckerFailure() {
    PluralForm plural = new PluralForm();
    plural.setName("other");
    proposed.setPluralForm(plural);
    proposed.setContent("{count} items");
    var failure = new IntegrityCheckException("Missing count");
    doThrow(failure).when(checker).check("{count} items", "articles", "fr");

    assertThatThrownBy(() -> service.checkProspectiveTranslation(proposed, "articles", "fr"))
        .isSameAs(failure);

    verify(relaxer).shouldRelaxIntegrityCheck("{count} items", "articles", "other", checker);
    verifyNoInteractions(units, locales);
  }

  @Test
  public void absentLocaleUsesTheLegacyCheckerContract() {
    service.checkProspectiveTranslation(proposed, "Bienvenue, {visitor}", null);

    verify(checker).check("Welcome, {visitor}", "Bienvenue, {visitor}");
    verifyNoMoreInteractions(checker);
    verifyNoInteractions(units, locales, relaxer);
  }
}
