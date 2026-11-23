package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

public class TranslationLocaleSettingsPersistenceTest {
  @Test
  public void migrationPreservesExplicitLocalesForExistingRepositoriesAndLegacyInserts() {
    // HSQLDB parses MySQL expression defaults with Oracle syntax compatibility enabled.
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:translation-locale-migration-"
                + UUID.randomUUID()
                + ";sql.syntax_mys=true;sql.syntax_ora=true",
            "sa",
            "");
    var jdbc = new JdbcTemplate(source);
    try {
      jdbc.execute("create table repository (id bigint primary key)");
      jdbc.execute("create table repository_aud (id bigint primary key)");
      jdbc.update("insert into repository values (1)");
      jdbc.update("insert into repository_aud values (1)");
      new ResourceDatabasePopulator(
              new ClassPathResource("db/fixtures/envers-revisions-hsql.sql"),
              new ClassPathResource("db/migration/V129__Generation_Settings.sql"))
          .execute(source);
      new ResourceDatabasePopulator(new ClassPathResource("db/migration/V135__Global_Settings.sql"))
          .execute(source);
      jdbc.update(
          "update global_settings set generation_excluded_locale_tags_json = ? where id = 1",
          "[\"fr-FR\"]");
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V137__Translation_Locale_Defaults.sql"))
          .execute(source);
      assertThat(
              jdbc.queryForObject(
                  "select translation_target_locale_tags_json from global_settings where id = 1",
                  String.class))
          .isEqualTo("[]");
      assertThat(
              jdbc.queryForObject(
                  "select generation_excluded_locale_tags_json from global_settings where id = 1",
                  String.class))
          .isEqualTo("[\"fr-FR\"]");
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository where id = 1", Boolean.class))
          .isTrue();
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository_aud where id = 1", Boolean.class))
          .isTrue();
      assertThat(
              jdbc.queryForObject(
                  "select translation_target_locale_tags_json from global_settings_aud"
                      + " where revtype = 0 and translation_target_locale_tags_mod = true",
                  String.class))
          .isEqualTo("[]");
      jdbc.update("insert into repository (id) values (2)");
      jdbc.update("insert into repository_aud (id) values (2)");
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository where id = 2", Boolean.class))
          .isTrue();
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository_aud where id = 2", Boolean.class))
          .isTrue();

      jdbc.update("insert into repository (id, target_locales_override) values (3, false)");
      assertThat(
              jdbc.queryForObject(
                  "select target_locales_override from repository where id = 3", Boolean.class))
          .isFalse();
    } finally {
      jdbc.execute("shutdown");
    }
  }
}
