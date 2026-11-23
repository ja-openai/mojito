package com.box.l10n.mojito.service.repository;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import db.migration.V134__Repository_Generation_Overrides;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.api.migration.Context;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

public class RepositoryGenerationOverrideMigrationTest {

  @Test
  public void migrationPreservesEffectiveExclusionsIncludingSourceAndKeepsEmptyRowsInherited()
      throws Exception {
    var dataSource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:generation-override-" + UUID.randomUUID() + ";sql.syntax_mys=true",
            "sa",
            "");
    var jdbc = new JdbcTemplate(dataSource);
    try {
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V129__Generation_Settings.sql"))
          .execute(dataSource);
      jdbc.update(
          "update generation_settings set excluded_locale_tags_json = ? where id = 1",
          "[\"en\",\"ja-JP\"]");
      jdbc.update("insert into repository_generation_settings values (?, ?)", 7L, "[]");
      jdbc.update(
          "insert into repository_generation_settings values (?, ?)", 8L, "[\"fr-FR\",\"ja-JP\"]");
      jdbc.update("insert into repository_generation_settings values (?, ?)", 9L, "[\"en\"]");

      try (var connection = dataSource.getConnection()) {
        Context context = mock(Context.class);
        when(context.getConnection()).thenReturn(connection);
        new V134__Repository_Generation_Overrides().migrate(context);
      }

      assertEquals(
          Integer.valueOf(0),
          jdbc.queryForObject(
              "select count(*) from repository_generation_settings where repository_id = 7",
              Integer.class));
      assertEquals("[\"en\",\"ja-JP\",\"fr-FR\"]", exclusions(jdbc, 8L));
      assertEquals("[\"en\",\"ja-JP\"]", exclusions(jdbc, 9L));
      assertEquals(
          "[\"en\",\"ja-JP\"]",
          jdbc.queryForObject(
              "select excluded_locale_tags_json from generation_settings where id = 1",
              String.class));

      // Future global edits do not change the newly frozen full-list overrides.
      jdbc.update("update generation_settings set excluded_locale_tags_json = '[]' where id = 1");
      assertEquals("[\"en\",\"ja-JP\",\"fr-FR\"]", exclusions(jdbc, 8L));
      assertEquals(
          List.of(8L, 9L),
          jdbc.queryForList(
              "select repository_id from repository_generation_settings order by repository_id",
              Long.class));
    } finally {
      jdbc.execute("shutdown");
    }
  }

  private String exclusions(JdbcTemplate jdbc, long id) {
    return jdbc.queryForObject(
        "select excluded_locale_tags_json from repository_generation_settings where repository_id = ?",
        String.class,
        id);
  }
}
