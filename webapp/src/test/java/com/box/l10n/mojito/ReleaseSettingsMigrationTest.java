package com.box.l10n.mojito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assume.assumeTrue;

import com.box.l10n.mojito.test.LocalMySqlTestDatabase;
import java.util.List;
import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationState;
import org.junit.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.flyway.FlywayAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

/** Opt-in rehearsal of the application migration chain, without application workers. */
public class ReleaseSettingsMigrationTest {
  @Test
  public void freshInstallValidatesAndRestartsWithoutChangingHistory() {
    assumeTrue(Boolean.getBoolean("mojito.test.localMysql"));
    try (LocalMySqlTestDatabase database = LocalMySqlTestDatabase.openIfEnabled()) {
      migrate(database.dataSource(), "141");
      JdbcTemplate jdbc = new JdbcTemplate(database.dataSource());
      var installed = history(jdbc);
      assertThat(
              jdbc.queryForObject(
                  "select row_version from translation_locale_settings where id = 1", Long.class))
          .isZero();
      migrate(database.dataSource(), "141");
      assertThat(history(jdbc)).isEqualTo(installed);
    }
  }

  @Test
  public void populatedV129UpgradePreservesTargetsAndEffectiveSettings() {
    assumeTrue(Boolean.getBoolean("mojito.test.localMysql"));
    try (LocalMySqlTestDatabase database = LocalMySqlTestDatabase.openIfEnabled()) {
      migrate(database.dataSource(), "129");
      JdbcTemplate jdbc = new JdbcTemplate(database.dataSource());
      seed(jdbc);
      var beforeHistory = history(jdbc);
      var beforeTargets = targets(jdbc);
      migrate(database.dataSource(), "141");
      var upgradedHistory = history(jdbc);
      assertThat(upgradedHistory).hasSize(beforeHistory.size() + 12);
      assertThat(upgradedHistory.subList(0, beforeHistory.size())).isEqualTo(beforeHistory);
      assertThat(targets(jdbc)).isEqualTo(beforeTargets);
      assertThat(
              jdbc.queryForObject(
                  "select excluded_locale_tags_json from repository_generation_settings where repository_id = 900001",
                  String.class))
          .isEqualTo("[\"de\",\"fr\"]");
      assertThat(
              jdbc.queryForObject(
                  "select count(*) from repository_generation_settings where repository_id in (900002, 900003)",
                  Integer.class))
          .isZero();
      assertThat(
              jdbc.queryForObject(
                  "select count(*) from repository where target_locales_override = true",
                  Integer.class))
          .isEqualTo(3);
      jdbc.update(
          "insert into repository (id, name, checksla) values (900004, 'new-repository', false)");
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository where id = 900004",
                  Boolean.class))
          .isFalse();
      for (String table : List.of("repository", "asset", "tm_text_unit", "repository_locale")) {
        assertThat(jdbc.queryForList("select row_version from " + table, Long.class))
            .isNotEmpty()
            .allMatch(version -> version == 0L);
      }
      assertThat(
              jdbc.queryForObject(
                  "select update_policy from tm_text_unit_current_variant where id = 900001",
                  String.class))
          .isEqualTo("NORMAL");
      assertThat(
              jdbc.queryForObject(
                  "select context_position from asset_text_unit where id = 900001", Integer.class))
          .isNull();
      assertThat(
              jdbc.queryForObject(
                  "select row_version from translation_locale_settings where id = 1", Long.class))
          .isZero();
      migrate(database.dataSource(), "141");
      assertThat(history(jdbc)).isEqualTo(upgradedHistory);
      assertThat(targets(jdbc)).isEqualTo(beforeTargets);
    }
  }

  private void migrate(DataSource dataSource, String target) {
    new ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(FlywayAutoConfiguration.class))
        .withUserConfiguration(FlyWayConfig.class)
        .withBean(DataSource.class, () -> dataSource)
        .withPropertyValues(
            "spring.flyway.enabled=true",
            "spring.flyway.locations=classpath:db/migration",
            "spring.flyway.target=" + target,
            "spring.flyway.validate-migration-naming=true",
            "spring.flyway.clean-disabled=true",
            "spring.flyway.baseline-on-migrate=false",
            "l10n.flyway.clean=false",
            "l10n.flyway.repair=false")
        .run(
            context -> {
              assertThat(context).hasNotFailed().hasSingleBean(Flyway.class);
              Flyway flyway = context.getBean(Flyway.class);
              flyway.validate();
              assertThat(flyway.info().current().getVersion().toString()).isEqualTo(target);
              assertThat(flyway.info().applied())
                  .allSatisfy(
                      migration ->
                          assertThat(migration.getState()).isEqualTo(MigrationState.SUCCESS));
            });
  }

  private void seed(JdbcTemplate jdbc) {
    for (long id = 900001; id <= 900003; id++) {
      jdbc.update(
          "insert into repository (id, name, checksla) values (?, ?, false)", id, "sample-" + id);
    }
    long locale = jdbc.queryForObject("select id from locale where bcp47_tag = 'fr'", Long.class);
    jdbc.update(
        "insert into repository_locale (id, repository_id, locale_id) values (900001, 900001, ?)",
        locale);
    jdbc.update(
        "update generation_settings set excluded_locale_tags_json = '[\"de\"]' where id = 1");
    jdbc.update(
        "insert into repository_generation_settings values (900001, '[\"fr\"]'), (900002, '[]')");
    jdbc.update(
        "insert into asset (id, path, repository_id, `virtual`) values (900001, 'messages.json', 900001, false)");
    jdbc.update(
        "insert into asset_text_unit (id, name, content) values (900001, 'welcome', 'Welcome')");
    jdbc.update(
        "insert into tm_text_unit (id, asset_id, name, content) values (900001, 900001, 'welcome', 'Welcome')");
    jdbc.update(
        "insert into tm_text_unit_variant (id, tm_text_unit_id, locale_id, content, status, included_in_localized_file)"
            + " values (900001, 900001, ?, 'Bienvenue', 'APPROVED', true)",
        locale);
    jdbc.update(
        "insert into tm_text_unit_current_variant (id, tm_text_unit_id, locale_id, tm_text_unit_variant_id)"
            + " values (900001, 900001, ?, 900001)",
        locale);
  }

  private List<Map<String, Object>> targets(JdbcTemplate jdbc) {
    return jdbc.queryForList(
        "select c.id, c.tm_text_unit_id, c.locale_id, c.tm_text_unit_variant_id,"
            + " v.content, v.status, v.included_in_localized_file from tm_text_unit_current_variant c"
            + " join tm_text_unit_variant v on v.id = c.tm_text_unit_variant_id order by c.id");
  }

  private List<Map<String, Object>> history(JdbcTemplate jdbc) {
    return jdbc.queryForList("select * from flyway_schema_history order by installed_rank");
  }
}
