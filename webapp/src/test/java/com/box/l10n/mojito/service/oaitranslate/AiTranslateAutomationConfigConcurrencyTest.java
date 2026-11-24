package com.box.l10n.mojito.service.oaitranslate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.TranslationLocaleSettingsStore;
import com.box.l10n.mojito.test.LocalMySqlTestDatabase;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Overlapping settings reads conflict atomically; retry merges the newly committed settings. */
public class AiTranslateAutomationConfigConcurrencyTest {

  private LocalContainerEntityManagerFactoryBean factory;
  private JpaTransactionManager transactions;
  private JdbcTemplate jdbc;
  private LocalMySqlTestDatabase mysql;

  @Before
  public void setUp() {
    mysql = LocalMySqlTestDatabase.openIfEnabled();
    DataSource source =
        mysql != null
            ? mysql.dataSource()
            : new DriverManagerDataSource(
                "jdbc:hsqldb:mem:ai-translation-context-race-"
                    + UUID.randomUUID()
                    + ";sql.syntax_mys=true",
                "sa",
                "");
    jdbc = new JdbcTemplate(source);
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V75__AI_Translate_Automation_Config.sql"),
            new ClassPathResource(
                "db/migration/V98__AI_Translate_Automation_Excluded_Repositories.sql"),
            new ClassPathResource(
                "db/migration/V125__AI_Translate_Automation_Locale_Exclusions.sql"),
            new ClassPathResource("db/migration/V130__AI_Translate_Repository_Context.sql"),
            new ClassPathResource("db/migration/V132__AI_Translate_Automation_Config_Seed.sql"))
        .execute(source);
    jdbc.execute("create table repository (id bigint primary key)");
    jdbc.execute("create table repository_aud (id bigint primary key)");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V133__Translation_Locale_Defaults.sql"))
        .execute(source);
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setManagedTypes(
        PersistenceManagedTypes.of(AiTranslateAutomationConfigEntity.class.getName()));
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(
        Map.of("hibernate.hbm2ddl.auto", "none", "hibernate.jdbc.time_zone", "UTC"));
    factory.afterPropertiesSet();
    transactions = new JpaTransactionManager(factory.getObject());
    transactions.setDataSource(source);
    transactions.afterPropertiesSet();
  }

  @After
  public void tearDown() {
    if (factory != null) {
      factory.destroy();
    }
    if (mysql != null) mysql.close();
    else if (jdbc != null) jdbc.execute("shutdown");
  }

  @Test
  public void concurrentContextWritesRetainBothRepositories() throws Exception {
    race(
        service -> service.updateRepositoryContext(7L, "ASSET"),
        service -> service.updateRepositoryContext(8L, "NONE"),
        null);

    assertEquals("{\"7\":\"ASSET\",\"8\":\"NONE\"}", storedContexts());
    assertEquals(
        Boolean.FALSE,
        jdbc.queryForObject("select enabled from ai_translate_automation_config", Boolean.class));
  }

  @Test
  public void automationSaveAfterContextSavePreservesTheNewOverride() throws Exception {
    race(
        service -> service.updateRepositoryContext(7L, "ASSET"),
        service -> service.updateConfig(automationConfig(null)),
        null);

    assertEquals("{\"7\":\"ASSET\"}", storedContexts());
    assertAutomationSettings();
  }

  @Test
  public void contextSaveAfterAutomationSavePreservesSchedulerSettings() throws Exception {
    race(
        service -> service.updateConfig(automationConfig(null)),
        service -> service.updateRepositoryContext(7L, "ASSET"),
        null);

    assertEquals("{\"7\":\"ASSET\"}", storedContexts());
    assertAutomationSettings();
  }

  @Test
  public void staleAutomationContextMapIsRejectedOnRetryAfterConcurrentSave() throws Exception {
    race(
        service -> service.updateRepositoryContext(7L, "ASSET"),
        service -> service.updateConfig(automationConfig(Map.of())),
        RepositoryTranslationContextConflictException.class);

    assertEquals("{\"7\":\"ASSET\"}", storedContexts());
    assertEquals(
        Boolean.FALSE,
        jdbc.queryForObject("select enabled from ai_translate_automation_config", Boolean.class));
    assertEquals(
        Integer.valueOf(100),
        jdbc.queryForObject(
            "select source_text_max_count_per_locale from ai_translate_automation_config",
            Integer.class));
  }

  @Test
  public void contextChangesPersistEligibilityTimestampAndUnchangedSaveDoesNot() {
    var previous = Timestamp.valueOf("2000-01-01 00:00:00");
    jdbc.update("update ai_translate_automation_config set last_modified_date = ?", previous);
    try (var advice = new ThreadBoundTransactionAdvice(transactions)) {
      update(service -> service.updateRepositoryContext(7L, "ASSET"), () -> {}, () -> {});
      Timestamp changed = lastModifiedDate();
      assertNotNull(changed);
      assertTrue(changed.after(previous));

      update(service -> service.updateRepositoryContext(7L, "ASSET"), () -> {}, () -> {});
      assertEquals(changed, lastModifiedDate());

      jdbc.update("update ai_translate_automation_config set last_modified_date = ?", previous);
      update(service -> service.updateRepositoryContext(7L, null), () -> {}, () -> {});
      assertTrue(lastModifiedDate().after(previous));
      assertEquals("{}", storedContexts());
    }
  }

  @Test
  public void requestCachedConfigIsRefreshedBeforeTakingTheWriteSnapshot() {
    var em = factory.getObject().createEntityManager();
    TransactionSynchronizationManager.bindResource(
        factory.getObject(), new EntityManagerHolder(em));
    try (var advice = new ThreadBoundTransactionAdvice(transactions)) {
      new TransactionTemplate(transactions)
          .executeWithoutResult(
              status ->
                  em.createQuery(
                          "select c from AiTranslateAutomationConfigEntity c",
                          AiTranslateAutomationConfigEntity.class)
                      .getSingleResult());
      // Simulate a settings commit after the request populated its persistence context.
      jdbc.update("update ai_translate_automation_config set cron_expression = '0 15 * * * ?'");
      jdbc.update(
          "update translation_locale_settings set row_version = row_version + 1 where id = 1");
      update(service -> service.updateRepositoryContext(7L, "ASSET"), () -> {}, () -> {});
      assertEquals(
          "0 15 * * * ?",
          jdbc.queryForObject(
              "select cron_expression from ai_translate_automation_config", String.class));
      assertEquals("{\"7\":\"ASSET\"}", storedContexts());
    } finally {
      TransactionSynchronizationManager.unbindResource(factory.getObject());
      em.close();
    }
  }

  @Test
  public void nestedWritersDoNotRefreshAwayTheirOwnPendingContextChange() {
    try (var advice = new ThreadBoundTransactionAdvice(transactions)) {
      update(
          service -> {
            service.prepareForRepositorySettings();
            service.updateRepositoryContext(7L, "ASSET");
            service.updateConfig(automationConfig(null));
          },
          () -> {},
          () -> {});
    }
    assertEquals("{\"7\":\"ASSET\"}", storedContexts());
    assertAutomationSettings();
    assertEquals(
        Long.valueOf(1),
        jdbc.queryForObject(
            "select row_version from translation_locale_settings where id = 1", Long.class));
  }

  private void race(Update firstUpdate, Update secondUpdate, Class<?> expectedSecondFailure)
      throws Exception {
    var firstUpdated = new CountDownLatch(1);
    var secondUpdated = new CountDownLatch(1);
    var firstCommitted = new CountDownLatch(1);
    var fixtureThreads = new HashSet<Thread>();
    var workers =
        (ThreadPoolExecutor)
            Executors.newFixedThreadPool(
                2,
                task -> {
                  var thread = new Thread(task, "repository-context-settings-race");
                  fixtureThreads.add(thread);
                  return thread;
                });
    workers.prestartAllCoreThreads();
    try (var advice = new ThreadBoundTransactionAdvice(transactions, fixtureThreads);
        workers) {
      var first =
          workers.submit(
              () ->
                  update(
                      firstUpdate,
                      () -> {},
                      () -> {
                        firstUpdated.countDown();
                        await(secondUpdated);
                      }));
      try {
        if (!firstUpdated.await(10, TimeUnit.SECONDS)) {
          first.get(1, TimeUnit.SECONDS);
          throw new AssertionError("First update did not finish reading");
        }
        var second =
            workers.submit(
                () ->
                    update(
                        secondUpdate,
                        () -> {},
                        () -> {
                          secondUpdated.countDown();
                          await(firstCommitted);
                        }));
        assertTrue(
            "Both transactions must finish reading before either commits",
            secondUpdated.await(10, TimeUnit.SECONDS));
        first.get(10, TimeUnit.SECONDS);
        firstCommitted.countDown();
        var conflict =
            assertThrows(ExecutionException.class, () -> second.get(10, TimeUnit.SECONDS));
        assertTrue(
            "Unexpected concurrent save failure: " + conflict.getCause(),
            conflict.getCause() instanceof ObjectOptimisticLockingFailureException);
        var retry = workers.submit(() -> update(secondUpdate, () -> {}, () -> {}));
        if (expectedSecondFailure == null) retry.get(10, TimeUnit.SECONDS);
        else {
          var failure =
              assertThrows(ExecutionException.class, () -> retry.get(10, TimeUnit.SECONDS));
          assertTrue(
              "Unexpected retry failure: " + failure.getCause(),
              expectedSecondFailure.isInstance(failure.getCause()));
        }
      } finally {
        secondUpdated.countDown();
        firstCommitted.countDown();
      }
    }
    assertEquals(
        Integer.valueOf(1),
        jdbc.queryForObject("select count(*) from ai_translate_automation_config", Integer.class));
  }

  private void update(Update update, Runnable beforeRead, Runnable beforeCommit) {
    var transaction = new TransactionTemplate(transactions);
    transaction.setIsolationLevel(
        mysql == null
            ? TransactionDefinition.ISOLATION_READ_COMMITTED
            : TransactionDefinition.ISOLATION_REPEATABLE_READ);
    transaction.executeWithoutResult(
        status -> {
          EntityManager entityManager =
              EntityManagerFactoryUtils.getTransactionalEntityManager(factory.getObject());
          assertNotNull(entityManager);
          var configRepository =
              new JpaRepositoryFactory(entityManager)
                  .getRepository(AiTranslateAutomationConfigRepository.class);
          var proxy = new ProxyFactory(configRepository);
          proxy.addAdvice(
              (MethodInterceptor)
                  invocation -> {
                    if ("findAllByOrderByIdAsc".equals(invocation.getMethod().getName())) {
                      beforeRead.run();
                    }
                    return invocation.proceed();
                  });
          var repositories = mock(RepositoryRepository.class);
          for (long repositoryId : List.of(7L, 8L)) {
            var repository = new Repository();
            repository.setId(repositoryId);
            repository.setName("example-project-" + repositoryId);
            when(repositories.findNoGraphById(repositoryId)).thenReturn(Optional.of(repository));
          }
          var service =
              new AiTranslateAutomationConfigService(
                  (AiTranslateAutomationConfigRepository) proxy.getProxy(),
                  new ObjectMapper(),
                  repositories,
                  mock(LocaleService.class),
                  new AiTranslateConfigurationProperties());
          // Repository metadata is mocked; the configuration and revision use the real database.
          var settings =
              org.mockito.Mockito.spy(new TranslationLocaleSettingsStore(jdbc, entityManager));
          org.mockito.Mockito.doNothing()
              .when(settings)
              .refreshForWrite(org.mockito.ArgumentMatchers.isA(Repository.class));
          org.springframework.test.util.ReflectionTestUtils.setField(
              service, "translationLocaleSettings", settings);
          org.springframework.test.util.ReflectionTestUtils.setField(
              service,
              "history",
              mock(com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.class));
          try {
            update.apply(service);
          } catch (RuntimeException failure) {
            throw failure;
          } catch (Exception failure) {
            throw new IllegalStateException(failure);
          }
          beforeCommit.run();
        });
  }

  private String storedContexts() {
    return jdbc.queryForObject(
        "select related_strings_type_by_repository_id_json from ai_translate_automation_config",
        String.class);
  }

  private Timestamp lastModifiedDate() {
    return jdbc.queryForObject(
        "select last_modified_date from ai_translate_automation_config", Timestamp.class);
  }

  private void assertAutomationSettings() {
    assertEquals(
        Boolean.TRUE,
        jdbc.queryForObject("select enabled from ai_translate_automation_config", Boolean.class));
    assertEquals(
        "[7,8]",
        jdbc.queryForObject(
            "select repository_ids_json from ai_translate_automation_config", String.class));
    assertEquals(
        "0 0 * * * ?",
        jdbc.queryForObject(
            "select cron_expression from ai_translate_automation_config", String.class));
    assertEquals(
        Integer.valueOf(25),
        jdbc.queryForObject(
            "select source_text_max_count_per_locale from ai_translate_automation_config",
            Integer.class));
  }

  private AiTranslateAutomationConfigService.Config automationConfig(Map<Long, String> context) {
    return new AiTranslateAutomationConfigService.Config(
        true, List.of(7L, 8L), List.of(), 25, "0 0 * * * ?", Map.of(), context);
  }

  private static void await(CountDownLatch latch) {
    try {
      assertTrue(latch.await(10, TimeUnit.SECONDS));
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }

  @FunctionalInterface
  private interface Update {
    void apply(AiTranslateAutomationConfigService service) throws Exception;
  }
}
