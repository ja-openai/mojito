package com.box.l10n.mojito.service.integrityconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** Exercises the embedded bootstrap used by service tests without starting external services. */
public class IntegrityConfigurationHsqlSchemaTest {
  @Test
  public void embeddedSchemaIncludesConfigurationHistoryAndIntegrityBindings() {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:integrity-schema-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(source);
    try {
      // Hibernate creates this entity table before the deferred HSQL bootstrap runs.
      jdbc.execute("create table repository (id bigint primary key)");
      jdbc.execute("create table review_project_request (id bigint primary key)");
      new ResourceDatabasePopulator(new ClassPathResource("db/hsql/schema.sql")).execute(source);
      jdbc.update("insert into repository (id) values (7)");
      jdbc.update(
          "insert into integrity_checker_configuration (name, rules_json) values ('sample-format', '[]')");
      Long configurationId =
          jdbc.queryForObject(
              "select id from integrity_checker_configuration where name = 'sample-format'",
              Long.class);
      assertThat(configurationId).isPositive();
      jdbc.update(
          "insert into repository_integrity_configuration (repository_id, configuration_id) values (7, ?)",
          configurationId);
      assertThat(
              jdbc.queryForObject(
                  "select configuration_id from repository_integrity_configuration where repository_id = 7",
                  Long.class))
          .isEqualTo(configurationId);
      assertThatThrownBy(
              () ->
                  jdbc.update(
                      "insert into integrity_checker_configuration (name, rules_json) values ('sample-format', '[]')"))
          .isInstanceOf(DataIntegrityViolationException.class);
      assertThatThrownBy(
              () ->
                  jdbc.update(
                      "insert into repository_integrity_configuration (repository_id, configuration_id) values (8, ?)",
                      configurationId))
          .isInstanceOf(DataIntegrityViolationException.class);
      jdbc.update(
          "insert into configuration_history (scope, subject_id, action, before_json, after_json, created_date) values ('REPOSITORY', 7, 'UPDATE', '{}', '{}', current_timestamp)");
      assertThat(
              jdbc.queryForObject(
                  "select subject_id from configuration_history where scope = 'REPOSITORY'",
                  Long.class))
          .isEqualTo(7L);
      assertThat(
              jdbc.queryForObject(
                  "select count(*) from translation_locale_settings", Integer.class))
          .isEqualTo(1);
    } finally {
      jdbc.execute("shutdown");
    }
  }
}
