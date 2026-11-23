package db.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Converts repository additions to complete overrides without changing generated target files. */
public class V134__Repository_Generation_Overrides extends BaseJavaMigration {

  @Override
  public void migrate(Context context) throws Exception {
    JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(context.getConnection(), true));
    ObjectMapper json = new ObjectMapper();
    String globalJson = jdbc.queryForObject(
        "select excluded_locale_tags_json from generation_settings where id = 1", String.class);
    Set<String> global = new LinkedHashSet<>(Arrays.asList(json.readValue(globalJson, String[].class)));
    var rows = jdbc.query(
        """
        select repository_id, excluded_locale_tags_json from repository_generation_settings
        """,
        (row, index) -> new LegacySettings(row.getLong(1), row.getString(2)));
    for (LegacySettings row : rows) {
      String[] additions = json.readValue(row.exclusions(), String[].class);
      if (additions.length == 0) {
        // Absence means inherit; a retained row containing [] will now mean explicitly no exclusions.
        jdbc.update("delete from repository_generation_settings where repository_id = ?", row.id());
      } else {
        Set<String> effective = new LinkedHashSet<>(global);
        effective.addAll(Arrays.asList(additions));
        jdbc.update(
            "update repository_generation_settings set excluded_locale_tags_json = ? where repository_id = ?",
            json.writeValueAsString(effective), row.id());
      }
    }
  }

  private record LegacySettings(long id, String exclusions) {}
}
