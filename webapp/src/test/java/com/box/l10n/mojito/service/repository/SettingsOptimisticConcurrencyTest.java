package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.ConfigurationHistory;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.security.AuditorAwareImpl;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryRepository;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.test.LocalMySqlTestDatabase;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Real conditional writes and history rollback, with an optional isolated native MySQL schema. */
public class SettingsOptimisticConcurrencyTest {
  private LocalMySqlTestDatabase mysql;
  private ThreadBoundTransactionAdvice advice;
  private JdbcTemplate jdbc;
  private TranslationLocaleSettingsStore settings;
  private TransactionTemplate transaction;
  private TransactionTemplate competing;
  private GlobalGenerationService generation;
  private Runnable afterMembershipRead = () -> {};

  @Before
  public void setUp() {
    mysql = LocalMySqlTestDatabase.openIfEnabled();
    DataSource source =
        mysql != null
            ? mysql.dataSource()
            : new DriverManagerDataSource(
                "jdbc:hsqldb:mem:settings-optimistic-" + UUID.randomUUID() + ";sql.syntax_mys=true",
                "sa",
                "");
    jdbc = new JdbcTemplate(source);
    jdbc.execute("create table repository (id bigint primary key)");
    jdbc.execute("create table repository_aud (id bigint primary key)");
    jdbc.execute(
        "create table example_repository (id bigint primary key, inheriting boolean not null)");
    jdbc.update("insert into example_repository values (7, true)");
    jdbc.execute("create table example_history (subject_id bigint, action varchar(64))");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V129__Generation_Settings.sql"),
            new ClassPathResource("db/migration/V133__Translation_Locale_Defaults.sql"))
        .execute(source);
    settings = new TranslationLocaleSettingsStore(jdbc);
    var manager = new DataSourceTransactionManager(source);
    advice = new ThreadBoundTransactionAdvice(manager);
    transaction = new TransactionTemplate(manager);
    competing = new TransactionTemplate(manager);
    competing.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    var locales = mock(LocaleService.class);
    var french = new Locale();
    french.setBcp47Tag("fr");
    when(locales.findByBcp47Tag("fr")).thenReturn(french);
    generation = new GlobalGenerationService(jdbc, locales);
    generation.translationLocaleSettings = settings;
    generation.repositories = mock(RepositoryRepository.class);
    when(generation.repositories.findIdsInheritingGenerationExclusions())
        .thenAnswer(
            call -> {
              var ids =
                  jdbc.queryForList(
                      "select id from example_repository where inheriting = true order by id",
                      Long.class);
              afterMembershipRead.run();
              return ids;
            });
    var history = mock(ConfigurationHistoryRepository.class);
    when(history.save(any()))
        .thenAnswer(
            call -> {
              ConfigurationHistory row = call.getArgument(0);
              jdbc.update(
                  "insert into example_history values (?, ?)", row.getSubjectId(), row.getAction());
              return row;
            });
    generation.history =
        new ConfigurationHistoryService(history, new ObjectMapper(), mock(AuditorAwareImpl.class));
  }

  @After
  public void close() {
    if (advice != null) advice.close();
    if (mysql != null) mysql.close();
    else if (jdbc != null) jdbc.execute("shutdown");
  }

  @Test
  public void newInheritorInvalidatesGlobalChangeAndItsHistoryUntilRetry() {
    membershipRace("insert into example_repository values (8, true)", List.of(7L, 8L));
  }

  @Test
  public void deletedInheritorInvalidatesGlobalChangeAndItsHistoryUntilRetry() {
    membershipRace("delete from example_repository where id = 7", List.of());
  }

  @Test
  public void newOverrideInvalidatesGlobalChangeAndItsHistoryUntilRetry() {
    membershipRace("update example_repository set inheriting = false where id = 7", List.of());
  }

  private void membershipRace(String membershipWrite, List<Long> inheritedHistoryIds) {
    afterMembershipRead =
        () ->
            competing.executeWithoutResult(
                status -> {
                  settings.watch();
                  jdbc.update(membershipWrite);
                });
    assertThrows(
        ObjectOptimisticLockingFailureException.class,
        () ->
            transaction.executeWithoutResult(
                status -> generation.updateExcludedLocaleTags(List.of("fr"))));
    assertThat(generation.getExcludedLocaleTags()).isEmpty();
    assertThat(jdbc.queryForObject("select count(*) from example_history", Integer.class)).isZero();
    assertThat(revision()).isEqualTo(1);

    afterMembershipRead = () -> {};
    transaction.executeWithoutResult(status -> generation.updateExcludedLocaleTags(List.of("fr")));
    assertThat(generation.getExcludedLocaleTags()).containsExactly("fr");
    assertThat(
            jdbc.queryForList(
                "select subject_id from example_history where subject_id is not null order by subject_id",
                Long.class))
        .isEqualTo(inheritedHistoryIds);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from example_history where subject_id is null", Integer.class))
        .isEqualTo(1);
    assertThat(revision()).isEqualTo(2);
  }

  @Test
  public void absentOverrideAndHistoryRollbackTogetherAfterCompetingSettingsCommit() {
    assertThrows(
        ObjectOptimisticLockingFailureException.class,
        () ->
            transaction.executeWithoutResult(
                status -> {
                  settings.watch();
                  assertThat(
                          jdbc.queryForObject(
                              "select count(*) from repository_generation_settings where repository_id = 7",
                              Integer.class))
                      .isZero();
                  competing.executeWithoutResult(other -> settings.saveLocaleTags(List.of("fr")));
                  jdbc.update("insert into repository_generation_settings values (7, '[]')");
                  jdbc.update(
                      "insert into example_history values (7, 'GENERATION_EXCLUSIONS_UPDATED')");
                }));
    assertThat(settings.getLocaleTags()).containsExactly("fr");
    assertThat(
            jdbc.queryForObject(
                "select count(*) from repository_generation_settings", Integer.class))
        .isZero();
    assertThat(jdbc.queryForObject("select count(*) from example_history", Integer.class)).isZero();
    transaction.executeWithoutResult(
        status -> {
          settings.watch();
          jdbc.update("insert into repository_generation_settings values (7, '[]')");
        });
    assertThat(revision()).isEqualTo(2);
  }

  @Test
  public void competingAbsentOverrideInsertPreservesTheWinnerAndRollsBackPartialHistory() {
    assertThrows(
        org.springframework.dao.DuplicateKeyException.class,
        () ->
            transaction.executeWithoutResult(
                status -> {
                  settings.watch();
                  assertThat(
                          jdbc.queryForObject(
                              "select count(*) from repository_generation_settings where repository_id = 7",
                              Integer.class))
                      .isZero();
                  competing.executeWithoutResult(
                      other -> {
                        settings.watch();
                        jdbc.update(
                            "insert into repository_generation_settings values (7, '[\"fr\"]')");
                        jdbc.update("insert into example_history values (7, 'WINNING_OVERRIDE')");
                      });
                  jdbc.update("insert into example_history values (7, 'LOSING_OVERRIDE')");
                  jdbc.update("insert into repository_generation_settings values (7, '[]')");
                }));
    assertThat(
            jdbc.queryForObject(
                "select excluded_locale_tags_json from repository_generation_settings where repository_id = 7",
                String.class))
        .isEqualTo("[\"fr\"]");
    assertThat(jdbc.queryForList("select action from example_history", String.class))
        .containsExactly("WINNING_OVERRIDE");
    assertThat(revision()).isEqualTo(1);
  }

  @Test
  public void nestedSettingsWritersShareOneEpochAndRollbackDoesNotLeakState() {
    transaction.executeWithoutResult(
        status -> {
          settings.watch();
          settings.watchLocaleTags();
          settings.saveLocaleTags(List.of("fr"));
          generation.updateExcludedLocaleTags(List.of("fr"));
        });
    assertThat(revision()).isEqualTo(1);
    assertThrows(
        IllegalStateException.class,
        () ->
            transaction.executeWithoutResult(
                status -> {
                  settings.watch();
                  settings.saveLocaleTags(List.of());
                  throw new IllegalStateException("synthetic failure");
                }));
    assertThat(settings.getLocaleTags()).containsExactly("fr");
    transaction.executeWithoutResult(status -> settings.watch());
    assertThat(revision()).isEqualTo(2);
  }

  private long revision() {
    return jdbc.queryForObject(
        "select row_version from translation_locale_settings where id = 1", Long.class);
  }
}
