package com.box.l10n.mojito.service.tm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.PluralForm;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerFactory;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.PluralIntegrityCheckerRelaxer;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.PrintfLikeIntegrityChecker;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.TextUnitIntegrityChecker;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import com.google.common.collect.Sets;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.hibernate.LazyInitializationException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@RunWith(MockitoJUnitRunner.class)
public class TMTextUnitIntegrityCheckTransactionTest {
  @InjectMocks TMTextUnitIntegrityCheckService integrityCheckService;
  @Mock IntegrityCheckerFactory integrityCheckerFactory;
  @Mock TMTextUnitRepository tmTextUnitRepository;
  @Mock PluralIntegrityCheckerRelaxer pluralIntegrityCheckerRelaxer;

  @Test
  public void expectedProspectiveIntegrityFailureAllowsRejectedOutcomeToCommit() {
    var source =
        new DriverManagerDataSource("jdbc:hsqldb:mem:integrity-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(source);
    jdbc.execute("create table rejected_translation (id bigint primary key, reason varchar(255))");
    var transactions = new DataSourceTransactionManager(source);
    Asset asset = new Asset();
    TMTextUnit proposed = new TMTextUnit();
    proposed.setAsset(asset);
    proposed.setContent("Ready: %1$s");
    Mockito.when(integrityCheckerFactory.getTextUnitCheckers(asset))
        .thenReturn(Set.of(new PrintfLikeIntegrityChecker()));
    var service = transactional(transactions);

    try (var ignored = new ThreadBoundTransactionAdvice(transactions)) {
      new TransactionTemplate(transactions)
          .executeWithoutResult(
              status -> {
                var error =
                    assertThrows(
                        IntegrityCheckException.class,
                        () -> service.checkProspectiveTranslation(proposed, "Prêt", "fr"));
                assertFalse(status.isRollbackOnly());
                jdbc.update(
                    "insert into rejected_translation values (?, ?)", 1, error.getMessage());
              });
      assertEquals(
          "PrintfLike placeholders are different in source and target",
          jdbc.queryForObject(
              "select reason from rejected_translation where id = 1", String.class));
    } finally {
      jdbc.execute("shutdown");
    }
  }

  @Test
  public void unexpectedProspectiveCheckerFailureStillMarksTheCallerForRollback() {
    var source =
        new DriverManagerDataSource("jdbc:hsqldb:mem:integrity-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(source);
    jdbc.execute("create table synthetic_write (id bigint primary key)");
    var transactions = new DataSourceTransactionManager(source);
    Asset asset = new Asset();
    TMTextUnit proposed = new TMTextUnit();
    proposed.setAsset(asset);
    Mockito.when(integrityCheckerFactory.getTextUnitCheckers(asset))
        .thenThrow(new IllegalStateException("Checker configuration unavailable"));
    var service = transactional(transactions);

    try (var ignored = new ThreadBoundTransactionAdvice(transactions)) {
      assertThrows(
          UnexpectedRollbackException.class,
          () ->
              new TransactionTemplate(transactions)
                  .executeWithoutResult(
                      status -> {
                        jdbc.update("insert into synthetic_write values (1)");
                        assertThrows(
                            IllegalStateException.class,
                            () -> service.checkProspectiveTranslation(proposed, "Prêt", "fr"));
                      }));
      assertEquals(
          Integer.valueOf(0),
          jdbc.queryForObject("select count(*) from synthetic_write", Integer.class));
    } finally {
      jdbc.execute("shutdown");
    }
  }

  private TMTextUnitIntegrityCheckService transactional(DataSourceTransactionManager transactions) {
    ProxyFactory proxy = new ProxyFactory(integrityCheckService);
    proxy.addAdvice(
        new TransactionInterceptor(transactions, new AnnotationTransactionAttributeSource()));
    return (TMTextUnitIntegrityCheckService) proxy.getProxy();
  }

  @Test
  public void nonWebCallKeepsPluralContextInsideATransaction() {
    Asset asset = Mockito.mock(Asset.class);
    TMTextUnit unit = Mockito.mock(TMTextUnit.class);
    PluralForm plural = Mockito.mock(PluralForm.class);
    TextUnitIntegrityChecker checker = Mockito.mock(TextUnitIntegrityChecker.class);
    IntegrityCheckException failure = new IntegrityCheckException("Missing required placeholder");
    Mockito.when(tmTextUnitRepository.findById(42L)).thenReturn(Optional.of(unit));
    Mockito.when(unit.getAsset()).thenReturn(asset);
    Mockito.when(unit.getContent()).thenReturn("{count} items");
    Mockito.when(unit.getPluralForm()).thenReturn(plural);
    Mockito.when(integrityCheckerFactory.getTextUnitCheckers(asset))
        .thenReturn(Sets.newHashSet(checker));
    Mockito.doThrow(failure).when(checker).check("{count} items", "articles", "fr");
    Mockito.when(plural.getName())
        .thenAnswer(
            invocation -> {
              if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new LazyInitializationException(
                    "Plural context needs the service transaction");
              }
              return "other";
            });

    // Apply Spring's real annotation-driven transaction advice without a servlet/session.
    ProxyFactory proxy = new ProxyFactory(integrityCheckService);
    proxy.addAdvice(
        new TransactionInterceptor(
            new TestTransactionManager(), new AnnotationTransactionAttributeSource()));
    TMTextUnitIntegrityCheckService service = (TMTextUnitIntegrityCheckService) proxy.getProxy();
    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
    assertSame(
        failure,
        assertThrows(
            IntegrityCheckException.class,
            () -> service.checkTMTextUnitIntegrityForLocale(42L, "articles", "fr")));
    Mockito.verify(pluralIntegrityCheckerRelaxer)
        .shouldRelaxIntegrityCheck("{count} items", "articles", "other", checker);
    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
  }

  private static class TestTransactionManager extends AbstractPlatformTransactionManager {
    @Override
    protected Object doGetTransaction() {
      return new Object();
    }

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {}

    @Override
    protected void doCommit(DefaultTransactionStatus status) {}

    @Override
    protected void doRollback(DefaultTransactionStatus status) {}
  }
}
