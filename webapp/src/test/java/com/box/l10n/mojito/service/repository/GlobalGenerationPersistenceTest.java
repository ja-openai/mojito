package com.box.l10n.mojito.service.repository;

import static org.junit.Assert.assertEquals;

import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import java.util.List;
import org.junit.After;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;

@TestPropertySource(
    properties = "spring.datasource.url=jdbc:hsqldb:mem:global-generation-persistence")
public class GlobalGenerationPersistenceTest extends ServiceTestBase {

  @Autowired GlobalGenerationService globalGenerationService;
  @Autowired GlobalGenerationSettingsRepository globalGenerationSettingsRepository;

  @After
  public void clearSettings() {
    globalGenerationSettingsRepository.deleteAll();
  }

  @Test
  public void emptyInstallationPersistsExclusionsOnTheFirstExplicitSave() {
    assertEquals(0, globalGenerationSettingsRepository.count());
    assertEquals(List.of(), globalGenerationService.getExcludedLocaleTags());
    assertEquals(0, globalGenerationSettingsRepository.count());

    globalGenerationService.updateExcludedLocaleTags(List.of("fr-FR"));
    assertEquals(List.of("fr-FR"), globalGenerationService.getExcludedLocaleTags());
    assertEquals(1, globalGenerationSettingsRepository.count());

    globalGenerationService.updateExcludedLocaleTags(List.of("de-DE"));
    assertEquals(List.of("de-DE"), globalGenerationService.getExcludedLocaleTags());
    globalGenerationService.updateExcludedLocaleTags(List.of());
    assertEquals(List.of(), globalGenerationService.getExcludedLocaleTags());
  }

  @Test
  @Sql(
      statements =
          """
          insert into generation_settings (id, excluded_locale_tags_json)
          values (1, '["fr-FR","de-DE"]');
          """)
  public void readsExclusionsStoredByAnExistingV129Installation() {
    assertEquals(List.of("fr-FR", "de-DE"), globalGenerationService.getExcludedLocaleTags());
  }
}
