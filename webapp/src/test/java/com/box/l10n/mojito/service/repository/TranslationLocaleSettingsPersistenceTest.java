package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

public class TranslationLocaleSettingsPersistenceTest {
  @Test
  public void migrationPreservesExistingListsAndDefaultsNewRepositoriesToInheritance() {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:translation-locale-migration-"
                + UUID.randomUUID()
                + ";sql.syntax_mys=true",
            "sa",
            "");
    var jdbc = new JdbcTemplate(source);
    try {
      jdbc.execute("create table repository (id bigint primary key)");
      jdbc.execute("create table repository_aud (id bigint primary key)");
      jdbc.update("insert into repository values (1)");
      jdbc.update("insert into repository_aud values (1)");
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V133__Translation_Locale_Defaults.sql"))
          .execute(source);
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository where id = 1", Boolean.class))
          .isTrue();
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository_aud where id = 1", Boolean.class))
          .isTrue();
      jdbc.update("insert into repository (id) values (2)");
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository where id = 2", Boolean.class))
          .isFalse();
      var settings = new TranslationLocaleSettingsStore(jdbc);
      assertThat(settings.getLocaleTags()).isEmpty();
      new TransactionTemplate(new DataSourceTransactionManager(source))
          .executeWithoutResult(status -> settings.saveLocaleTags(List.of("fr", "ja")));
      assertThat(new TranslationLocaleSettingsStore(new JdbcTemplate(source)).getLocaleTags())
          .containsExactly("fr", "ja");
    } finally {
      jdbc.execute("shutdown");
    }
  }

  @Test
  public void embeddedSchemaUpgradesAnExistingSettingsRowWithoutResettingItsList() {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:translation-locale-upgrade-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(source);
    try {
      jdbc.execute("create table repository (id bigint primary key)");
      jdbc.execute("create table review_project_request (id bigint primary key)");
      jdbc.execute(
          "create table translation_locale_settings (id bigint primary key, target_locale_tags_json longvarchar not null)");
      jdbc.update("insert into translation_locale_settings values (1, '[\"fr\"]')");
      new ResourceDatabasePopulator(new ClassPathResource("db/hsql/schema.sql")).execute(source);
      var settings = new TranslationLocaleSettingsStore(jdbc);
      assertThat(settings.getLocaleTags()).containsExactly("fr");
      assertThat(
              jdbc.queryForObject(
                  "select row_version from translation_locale_settings where id = 1", Long.class))
          .isZero();
      new TransactionTemplate(new DataSourceTransactionManager(source))
          .executeWithoutResult(status -> settings.saveLocaleTags(List.of("ja")));
      assertThat(settings.getLocaleTags()).containsExactly("ja");
    } finally {
      jdbc.execute("shutdown");
    }
  }

  @Test
  public void embeddedSchemaKeepsTheConfiguredGlobalListOnReinitialization() {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:translation-locale-schema-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(source);
    try {
      var schema = new ResourceDatabasePopulator(new ClassPathResource("db/hsql/schema.sql"));
      jdbc.execute("create table if not exists repository (id bigint primary key)");
      jdbc.execute("create table review_project_request (id bigint primary key)");
      schema.execute(source);
      var settings = new TranslationLocaleSettingsStore(jdbc);
      assertThat(settings.getLocaleTags()).isEmpty();
      new TransactionTemplate(new DataSourceTransactionManager(source))
          .executeWithoutResult(status -> settings.saveLocaleTags(List.of("fr")));
      schema.execute(source);
      assertThat(settings.getLocaleTags()).containsExactly("fr");
      assertThat(
              jdbc.queryForObject(
                  "select row_version from translation_locale_settings where id = 1", Long.class))
          .isEqualTo(1L);
    } finally {
      jdbc.execute("shutdown");
    }
  }
}
