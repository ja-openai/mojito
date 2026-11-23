package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GenerationExcludedLocaleTagsConverter;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Global list storage and the lock shared by all translation-locale membership writers. */
@Repository
public class TranslationLocaleSettingsStore {
  private final JdbcTemplate jdbc;
  private final GenerationExcludedLocaleTagsConverter converter =
      new GenerationExcludedLocaleTagsConverter();

  public TranslationLocaleSettingsStore(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  public List<String> getLocaleTags() {
    return read("");
  }

  /** Call inside the membership writer's transaction, before acquiring any repository lock. */
  public List<String> lockLocaleTags() {
    return read(" for update");
  }

  private List<String> read(String lockingClause) {
    return converter.convertToEntityAttribute(
        jdbc.queryForObject(
            "select target_locale_tags_json from translation_locale_settings where id = 1"
                + lockingClause,
            String.class));
  }

  public void saveLocaleTags(List<String> tags) {
    if (jdbc.update(
            "update translation_locale_settings set target_locale_tags_json = ? where id = 1",
            converter.convertToDatabaseColumn(tags))
        != 1) {
      throw new IllegalStateException("Global translation locale settings are missing");
    }
  }
}
