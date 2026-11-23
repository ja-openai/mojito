package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

public class GlobalSettingsMigrationTest {

  @Test
  public void carriesForwardSavedGenerationExclusions() {
    assertMigratedExclusions("[\"fr-FR\",\"de-DE\"]");
  }

  @Test
  public void createsEmptySettingsWhenTheOldRowIsMissing() {
    assertMigratedExclusions(null);
  }

  private void assertMigratedExclusions(String exclusions) {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:global-settings-migration-"
                + UUID.randomUUID()
                + ";sql.syntax_mys=true",
            "sa",
            "");
    var jdbc = new JdbcTemplate(source);
    try {
      new ResourceDatabasePopulator(
              new ClassPathResource("db/fixtures/envers-revisions-hsql.sql"),
              new ClassPathResource("db/migration/V129__Generation_Settings.sql"))
          .execute(source);
      if (exclusions == null) {
        jdbc.update("delete from generation_settings where id = 1");
      } else {
        jdbc.update(
            "update generation_settings set excluded_locale_tags_json = ? where id = 1",
            exclusions);
      }

      new ResourceDatabasePopulator(new ClassPathResource("db/migration/V135__Global_Settings.sql"))
          .execute(source);

      assertThat(
              jdbc.queryForList(
                  "select excluded_locale_tags_json from generation_settings where id = 1",
                  String.class))
          .isEqualTo(exclusions == null ? List.of() : List.of(exclusions));
      assertThat(
              jdbc.queryForObject(
                  "select generation_excluded_locale_tags_json from global_settings where id = 1",
                  String.class))
          .isEqualTo(exclusions == null ? "[]" : exclusions);
      assertThat(
              jdbc.queryForObject(
                  "select generation_excluded_locale_tags_json from global_settings_aud"
                      + " where id = 1 and revtype = 0 and generation_excluded_locale_tags_mod = true",
                  String.class))
          .isEqualTo(exclusions == null ? "[]" : exclusions);
    } finally {
      jdbc.execute("shutdown");
    }
  }
}
