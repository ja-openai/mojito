package com.box.l10n.mojito.service.repository;

import static org.junit.Assert.assertEquals;

import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import java.util.List;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(
    properties = "spring.datasource.url=jdbc:hsqldb:mem:global-generation-persistence")
public class GlobalGenerationPersistenceTest extends ServiceTestBase {

  @Autowired GlobalGenerationService globalGenerationService;

  @Test
  public void replacesAndClearsTheSeededGenerationExclusions() {
    assertEquals(List.of(), globalGenerationService.getExcludedLocaleTags());
    globalGenerationService.updateExcludedLocaleTags(List.of("fr-FR"));
    assertEquals(List.of("fr-FR"), globalGenerationService.getExcludedLocaleTags());

    globalGenerationService.updateExcludedLocaleTags(List.of("de-DE"));
    assertEquals(List.of("de-DE"), globalGenerationService.getExcludedLocaleTags());
    globalGenerationService.updateExcludedLocaleTags(List.of());
    assertEquals(List.of(), globalGenerationService.getExcludedLocaleTags());
  }
}
