package com.box.l10n.mojito.rest.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.repository.GlobalGenerationService;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.repository.RepositoryTargetLocalesService;
import com.box.l10n.mojito.test.TestIdWatcher;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@TestPropertySource(properties = "spring.datasource.url=jdbc:hsqldb:mem:global-repository-locales")
public class GlobalRepositoryLocalesWSTest extends ServiceTestBase {
  @Autowired GlobalRepositoryLocalesWS globalRepositoryLocalesWS;
  @Autowired GlobalGenerationService globalGenerationService;
  @Autowired RepositoryTargetLocalesService repositoryTargetLocalesService;
  @Autowired RepositoryService repositoryService;
  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();
  private MockMvc mvc;

  @Before
  public void setUpMvc() {
    mvc = MockMvcBuilders.standaloneSetup(globalRepositoryLocalesWS).build();
  }

  @Test
  public void savesBothCanonicalListsAndClearsOnlyTheSubmittedField() throws Exception {
    save("""
        {"targetLocaleTags":["ja-JP", " fr-FR ", "fr-FR"], "generationExcludedLocaleTags":["de-DE"]}
        """)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.targetLocaleTags", contains("fr-FR", "ja-JP")))
        .andExpect(jsonPath("$.generationExcludedLocaleTags", contains("de-DE")));
    save("{\"generationExcludedLocaleTags\":[]}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.generationExcludedLocaleTags").isEmpty())
        .andExpect(jsonPath("$.targetLocaleTags").doesNotHaveJsonPath());
    assertThat(globalGenerationService.getExcludedLocaleTags()).isEmpty();
    assertThat(repositoryTargetLocalesService.getGlobalLocaleTags())
        .containsExactly("fr-FR", "ja-JP");
  }

  @Test
  public void invalidExclusionsRollBackBothTheGlobalListAndInheritedLocales() throws Exception {
    save("{\"targetLocaleTags\":[\"fr-FR\"], \"generationExcludedLocaleTags\":[\"de-DE\"]}")
        .andExpect(status().isOk());
    long id = repositoryService.createRepository(testIdWatcher.getEntityName("catalog")).getId();
    save("{\"targetLocaleTags\":[], \"generationExcludedLocaleTags\":[\"unknown\"]}")
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("Unknown excluded locale")));
    assertThat(repositoryTargetLocalesService.getGlobalLocaleTags()).containsExactly("fr-FR");
    assertThat(repositoryTargetLocalesService.getTargetLocales(id).targetLocaleTags())
        .containsExactly("fr-FR");
    assertThat(globalGenerationService.getExcludedLocaleTags()).containsExactly("de-DE");
    save("{\"targetLocaleTags\":[]}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.targetLocaleTags").isEmpty())
        .andExpect(jsonPath("$.generationExcludedLocaleTags").doesNotHaveJsonPath());
    assertThat(repositoryTargetLocalesService.getTargetLocales(id).targetLocaleTags()).isEmpty();
    assertThat(globalGenerationService.getExcludedLocaleTags()).containsExactly("de-DE");
  }

  private ResultActions save(String body) throws Exception {
    return mvc.perform(
        patch("/api/global-settings/repository-locales")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }
}
