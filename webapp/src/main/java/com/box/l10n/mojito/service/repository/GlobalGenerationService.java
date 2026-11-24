package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GenerationExcludedLocaleTagsConverter;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryPage;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GlobalGenerationService {

  private final JdbcTemplate jdbcTemplate;
  private final LocaleService localeService;
  @Autowired TranslationLocaleSettingsStore translationLocaleSettings;
  @Autowired RepositoryRepository repositories;
  @Autowired ConfigurationHistoryService history;
  private final GenerationExcludedLocaleTagsConverter converter =
      new GenerationExcludedLocaleTagsConverter();

  public GlobalGenerationService(JdbcTemplate jdbcTemplate, LocaleService localeService) {
    this.jdbcTemplate = jdbcTemplate;
    this.localeService = localeService;
  }

  @Transactional(readOnly = true)
  public List<String> getExcludedLocaleTags() {
    return converter.convertToEntityAttribute(
        jdbcTemplate.queryForObject(
            "select excluded_locale_tags_json from generation_settings where id = 1",
            String.class));
  }

  @Transactional
  public List<String> updateExcludedLocaleTags(List<String> localeTags) {
    translationLocaleSettings.watchLocaleTags();
    List<String> before =
        converter.convertToEntityAttribute(
            jdbcTemplate.queryForObject(
                "select excluded_locale_tags_json from generation_settings where id = 1",
                String.class));
    List<String> exclusions =
        GenerationExcludedLocaleTags.normalize(localeTags, localeService, null);
    if (before.equals(exclusions)) return exclusions;
    List<Long> inheritingIds = repositories.findIdsInheritingGenerationExclusions();
    int updated =
        jdbcTemplate.update(
            "update generation_settings set excluded_locale_tags_json = ? where id = 1",
            converter.convertToDatabaseColumn(exclusions));
    if (updated != 1) {
      throw new IllegalStateException("Global generation settings are missing");
    }
    history.record(
        "GENERATION_EXCLUSIONS",
        null,
        "GLOBAL_GENERATION_EXCLUSIONS_UPDATED",
        Map.of("generationExcludedLocaleTags", before),
        Map.of("generationExcludedLocaleTags", exclusions));
    for (Long id : inheritingIds) {
      history.record(
          "REPOSITORY",
          id,
          "GLOBAL_GENERATION_EXCLUSIONS_INHERITED",
          RepositoryGenerationService.snapshot(
              new RepositoryGenerationService.Settings(before, null, before)),
          RepositoryGenerationService.snapshot(
              new RepositoryGenerationService.Settings(exclusions, null, exclusions)));
    }
    return exclusions;
  }

  @Transactional(readOnly = true)
  public HistoryPage getHistory(Long beforeId) {
    return history.page("GENERATION_EXCLUSIONS", null, beforeId);
  }
}
