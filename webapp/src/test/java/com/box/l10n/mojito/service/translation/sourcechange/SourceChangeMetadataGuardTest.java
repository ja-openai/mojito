package com.box.l10n.mojito.service.translation.sourcechange;

import static org.assertj.core.api.Assertions.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.test.LocalMySqlTestDatabase;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.flywaydb.core.Flyway;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real mappings, JPA writes and metadata CAS; HSQL by default, with opt-in isolated MySQL. */
public class SourceChangeMetadataGuardTest {
  private LocalMySqlTestDatabase mysql;
  private LocalContainerEntityManagerFactoryBean factory;
  private JpaTransactionManager manager;
  private JdbcTemplate jdbc;
  private EntityManager entities;
  private SourceChangeMetadataGuard guard;

  @Before
  public void setup() {
    mysql = LocalMySqlTestDatabase.openIfEnabled();
    var source =
        mysql != null
            ? mysql.dataSource()
            : new DriverManagerDataSource(
                "jdbc:hsqldb:mem:source-metadata-" + UUID.randomUUID() + ";sql.syntax_mys=true",
                "sa",
                "");
    jdbc = new JdbcTemplate(source);
    if (mysql == null) jdbc.execute("set database transaction control mvcc");
    else {
      var flyway =
          Flyway.configure()
              .dataSource(source)
              .locations("classpath:db/migration")
              .target("141")
              .cleanDisabled(true)
              .validateMigrationNaming(true)
              .load();
      flyway.migrate();
      flyway.validate();
      assertThat(flyway.info().current().getVersion().toString()).isEqualTo("141");
    }
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setPackagesToScan("com.box.l10n.mojito.entity");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(
        mysql == null
            ? Map.of("hibernate.hbm2ddl.auto", "create-drop")
            : Map.of(
                "hibernate.hbm2ddl.auto", "none",
                "hibernate.physical_naming_strategy",
                    "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy",
                "hibernate.implicit_naming_strategy",
                    "org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy",
                "hibernate.auto_quote_keyword", "true"));
    factory.afterPropertiesSet();
    manager = new JpaTransactionManager(factory.getObject());
    manager.setDataSource(source);
    manager.afterPropertiesSet();
    entities = SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
    guard = new SourceChangeMetadataGuard(jdbc, entities);
    if (mysql == null) {
      jdbc.update("insert into locale (id, bcp47_tag) values (10, 'en'), (11, 'fr')");
    }
    long sourceLocaleId =
        jdbc.queryForObject("select id from locale where bcp47_tag = 'en'", Long.class);
    long targetLocaleId =
        jdbc.queryForObject("select id from locale where bcp47_tag = 'fr'", Long.class);
    jdbc.update("insert into tm (id) values (1)");
    jdbc.update("insert into repository_statistic (id) values (1)");
    jdbc.update(
        "insert into repository (id, name, source_locale_id, tm_id, repository_statistic_id, deleted, checksla, hidden, target_locales_override, row_version) values (1, 'example-project', ?, 1, 1, false, false, false, false, 0)",
        sourceLocaleId);
    jdbc.update(
        "insert into asset (id, repository_id, path, deleted, `virtual`, row_version) values (2, 1, 'messages.json', false, false, 0)");
    jdbc.update(
        "insert into tm_text_unit (id, asset_id, tm_id, name, content, row_version) values (3, 2, 1, 'ready', 'It is ready', 0)");
    jdbc.update(
        "insert into repository_locale (id, repository_id, locale_id, to_be_fully_translated, row_version) values (4, 1, ?, true, 0)",
        targetLocaleId);
  }

  @After
  public void cleanup() {
    if (factory != null) factory.destroy();
    if (mysql != null) mysql.close();
    else if (jdbc != null) jdbc.execute("shutdown");
  }

  @Test
  public void metadataMigrationBackfillsExistingRowsAndDefaultsNewRows() {
    var migrationMysql = LocalMySqlTestDatabase.openIfEnabled();
    var source =
        migrationMysql != null
            ? migrationMysql.dataSource()
            : new DriverManagerDataSource(
                "jdbc:hsqldb:mem:metadata-migration-" + UUID.randomUUID(), "sa", "");
    var migrationJdbc = new JdbcTemplate(source);
    var tables = java.util.List.of("tm_text_unit", "asset", "repository", "repository_locale");
    try {
      for (String table : tables) {
        migrationJdbc.execute("create table " + table + " (id bigint primary key)");
        migrationJdbc.update("insert into " + table + " (id) values (1)");
      }
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V141__Source_Metadata_Revisions.sql"))
          .execute(source);
      for (String table : tables) {
        migrationJdbc.update("insert into " + table + " (id) values (2)");
        assertThat(
                migrationJdbc.queryForList(
                    "select row_version from " + table + " order by id", Long.class))
            .containsExactly(0L, 0L);
        assertThatThrownBy(
                () ->
                    migrationJdbc.update(
                        "insert into " + table + " (id, row_version) values (3, null)"))
            .isInstanceOf(DataIntegrityViolationException.class);
      }
    } finally {
      if (migrationMysql != null) migrationMysql.close();
      else migrationJdbc.execute("shutdown");
    }
  }

  @Test
  public void actualJpaMetadataEditsAdvanceEveryMappedVersion() {
    tx().executeWithoutResult(
            status -> {
              entities.find(TMTextUnit.class, 3L).setComment("A readiness message");
              entities.find(Asset.class, 2L).setPath("ready.json");
              entities.find(Repository.class, 1L).setDescription("Synthetic project");
              entities.find(RepositoryLocale.class, 4L).setToBeFullyTranslated(false);
            });
    assertThat(version("tm_text_unit", 3)).isEqualTo(1);
    assertThat(version("asset", 2)).isEqualTo(1);
    assertThat(version("repository", 1)).isEqualTo(1);
    assertThat(version("repository_locale", 4)).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from information_schema.columns where table_schema = "
                    + (mysql == null ? "current_schema" : "database()")
                    + " and lower(table_name) in ('repository_aud', 'repository_locale_aud')"
                    + " and lower(column_name)='row_version'",
                Integer.class))
        .isZero();
  }

  @Test
  public void concurrentSourceMetadataEditRollsBackPreparedSourceAndReceipt() throws Exception {
    concurrentChange(em -> em.find(TMTextUnit.class, 3L).setComment("Changed context"));
    assertThat(version("tm_text_unit", 3)).isEqualTo(1);
    assertThat(version("asset", 2)).isZero();
    assertThat(version("repository", 1)).isZero();
    assertThat(version("repository_locale", 4)).isZero();
  }

  @Test
  public void concurrentAssetDeletionRollsBackPreparedSourceAndReceipt() throws Exception {
    concurrentChange(em -> em.find(Asset.class, 2L).setDeleted(true));
    assertThat(jdbc.queryForObject("select deleted from asset where id=2", Boolean.class)).isTrue();
    assertThat(version("asset", 2)).isEqualTo(1);
    assertThat(version("tm_text_unit", 3)).isZero();
  }

  @Test
  public void concurrentLocaleRemovalRollsBackEarlierFencesAndPreparedWrites() throws Exception {
    concurrentChange(em -> em.remove(em.find(RepositoryLocale.class, 4L)));
    assertThat(jdbc.queryForObject("select count(*) from repository_locale", Integer.class))
        .isZero();
    assertThat(version("asset", 2)).isZero();
    assertThat(version("repository", 1)).isZero();
    assertThat(version("tm_text_unit", 3)).isZero();
  }

  @Test
  public void repeatedSourceRegistrationProducesOnlyOneFinalIncrement() {
    tx().executeWithoutResult(
            status -> {
              var source = entities.find(TMTextUnit.class, 3L);
              guard.watch(source);
              guard.watch(source);
              prepare(source);
            });
    assertThat(version("tm_text_unit", 3)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from source_change_receipt", Integer.class))
        .isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from tm_text_unit", Integer.class))
        .isEqualTo(2);
  }

  @Test
  public void requiresNewSuspendsAndRestoresOuterMetadataRegistration() {
    tx().executeWithoutResult(
            status -> {
              var source = entities.find(TMTextUnit.class, 3L);
              guard.watch(source);
              var inner = tx();
              inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
              inner.executeWithoutResult(ignored -> guard.watch(entities.find(Asset.class, 2L)));
              guard.watch(source);
            });
    assertThat(version("tm_text_unit", 3)).isEqualTo(1);
    assertThat(version("asset", 2)).isEqualTo(1);
  }

  @Test
  public void registeringARefreshedRevisionCannotReplaceTheOriginalBaseline() {
    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          var source = entities.find(TMTextUnit.class, 3L);
                          guard.watch(source);
                          var inner = tx();
                          inner.setPropagationBehavior(
                              TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                          inner.executeWithoutResult(
                              ignored ->
                                  entities.find(TMTextUnit.class, 3L).setComment("New context"));
                          entities.refresh(source);
                          guard.watch(source);
                        }))
        .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    assertThat(version("tm_text_unit", 3)).isEqualTo(1);
  }

  @Test
  public void registrationAfterFinalFencingCannotCommitUnvalidatedMetadata() {
    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          guard.watch(entities.find(TMTextUnit.class, 3L));
                          TransactionSynchronizationManager.registerSynchronization(
                              new TransactionSynchronization() {
                                @Override
                                public void beforeCommit(boolean readOnly) {
                                  guard.watch(entities.find(Asset.class, 2L));
                                }
                              });
                        }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(version("tm_text_unit", 3)).isZero();
    assertThat(version("asset", 2)).isZero();
  }

  private void concurrentChange(Consumer<EntityManager> change) throws Exception {
    var read = new CountDownLatch(1);
    var changed = new CountDownLatch(1);
    try (var worker = Executors.newSingleThreadExecutor()) {
      var importing =
          worker.submit(
              () ->
                  tx().executeWithoutResult(
                          status -> {
                            var source = entities.find(TMTextUnit.class, 3L);
                            guard.watch(source);
                            guard.watch(source.getAsset());
                            guard.watch(source.getAsset().getRepository());
                            guard.watch(entities.find(RepositoryLocale.class, 4L));
                            read.countDown();
                            await(changed);
                            prepare(source);
                          }));
      try {
        await(read);
        tx().executeWithoutResult(status -> change.accept(entities));
        changed.countDown();
        assertThatThrownBy(() -> importing.get(10, TimeUnit.SECONDS))
            .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
      } finally {
        changed.countDown();
      }
    }
    assertThat(jdbc.queryForObject("select count(*) from source_change_receipt", Integer.class))
        .isZero();
    assertThat(jdbc.queryForObject("select count(*) from tm_text_unit", Integer.class))
        .isEqualTo(1);
  }

  private void prepare(TMTextUnit source) {
    var prepared = new TMTextUnit();
    prepared.setAsset(source.getAsset());
    prepared.setTm(source.getTm());
    prepared.setName(source.getName());
    prepared.setContent("It’s ready");
    prepared.setMd5("a".repeat(32));
    entities.persist(prepared);
    entities.persist(
        new SourceChangeReceipt(
            "4c3de911-a34e-4f75-9466-815b80e503a4",
            "source:3",
            "b".repeat(64),
            "{\"status\":\"APPLIED\"}",
            7L));
  }

  private TransactionTemplate tx() {
    var transaction = new TransactionTemplate(manager);
    transaction.setIsolationLevel(
        mysql == null
            ? TransactionDefinition.ISOLATION_READ_COMMITTED
            : TransactionDefinition.ISOLATION_REPEATABLE_READ);
    transaction.setTimeout(20);
    return transaction;
  }

  private long version(String table, long id) {
    return jdbc.queryForObject("select row_version from " + table + " where id=?", Long.class, id);
  }

  private static void await(CountDownLatch latch) {
    try {
      assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }
}
