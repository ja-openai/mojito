package db.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashSet;
import java.util.List;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Keeps the effective generation exclusions when repository additions become complete overrides. */
public class V136__Repository_Generation_Overrides extends BaseJavaMigration {

  @Override
  public void migrate(Context context) throws Exception {
    var jdbc = new JdbcTemplate(new SingleConnectionDataSource(context.getConnection(), true));
    var json = new ObjectMapper();
    String globalJson =
        jdbc.queryForObject(
            "select generation_excluded_locale_tags_json from global_settings where id = 1",
            String.class);
    List<String> global = List.of(json.readValue(globalJson, String[].class));
    List<RepositoryExclusions> overrides =
        jdbc.query(
            "select repository_id, excluded_locale_tags_json from repository_generation_settings",
            (row, index) -> new RepositoryExclusions(row.getLong(1), row.getString(2)));

    for (RepositoryExclusions override : overrides) {
      List<String> additions = List.of(json.readValue(override.localeTagsJson(), String[].class));
      if (additions.isEmpty()) {
        jdbc.update(
            "delete from repository_generation_settings where repository_id = ?",
            override.repositoryId());
      } else if (!global.isEmpty()) {
        var effective = new LinkedHashSet<>(global);
        effective.addAll(additions);
        jdbc.update(
            "update repository_generation_settings set excluded_locale_tags_json = ? where repository_id = ?",
            json.writeValueAsString(effective),
            override.repositoryId());
      }
    }
  }

  private record RepositoryExclusions(long repositoryId, String localeTagsJson) {}
}
