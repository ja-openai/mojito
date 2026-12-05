package com.box.l10n.mojito.rest.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigRepository;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateRecommendationService;
import com.box.l10n.mojito.service.oaitranslate.RepositoryAiTranslateRecommendationRepository;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import java.util.List;
import java.util.Optional;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

public class RepositoryTranslationContextWSTest {
  private static final String DEFAULT_CONTEXT =
      """
      {"overrideMode":null,"defaultMode":"ASSET","recommendationMode":"INHERIT","defaultRecommendationMode":"AUTO","effectiveRecommendationMode":"AUTO","configuredTranslateType":null,"configuredRelatedStringsType":null,
       "recommendationStatus":null,"effectiveTranslateType":"TARGET_ONLY_NEW","effectiveRelatedStringsType":"ASSET",
       "recommendedTranslateType":null,"recommendedRelatedStringsType":null}
      """;
  private static final String PATH = "/api/repositories/7/translation-context";
  private final RepositoryRepository repositoryRepository = mock(RepositoryRepository.class);
  private final AiTranslateAutomationConfigEntity config = new AiTranslateAutomationConfigEntity();
  private final RepositoryAiTranslateRecommendationRepository recommendations =
      mock(RepositoryAiTranslateRecommendationRepository.class);
  private MockMvc mvc;

  @Before
  public void setUp() {
    var aiTranslateAutomationConfigRepository = mock(AiTranslateAutomationConfigRepository.class);
    when(aiTranslateAutomationConfigRepository.findFirstByOrderByIdAsc()).thenReturn(config);
    when(repositoryRepository.findNoGraphById(7L)).thenReturn(Optional.of(new Repository()));
    var service =
        new AiTranslateAutomationConfigService(
            aiTranslateAutomationConfigRepository,
            new ObjectMapper(),
            repositoryRepository,
            mock(LocaleService.class),
            recommendations,
            mock(AiTranslateRecommendationService.class));
    mvc = MockMvcBuilders.standaloneSetup(new RepositoryTranslationContextWS(service)).build();
  }

  @Test
  public void appliesAndClearsOnlyTheSelectedRepository() throws Exception {
    config.setRelatedStringsType("ASSET");
    config.setRelatedStringsTypeByRepositoryIdJson("{\"8\":\"ID_PREFIX\"}");
    mvc.perform(get(PATH))
        .andExpect(status().isOk())
        .andExpect(content().json(DEFAULT_CONTEXT, true));
    update("{\"overrideMode\":\"NONE\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.overrideMode").value("NONE"));
    mvc.perform(get(PATH)).andExpect(jsonPath("$.overrideMode").value("NONE"));
    update("{\"overrideMode\":null}")
        .andExpect(status().isOk())
        .andExpect(content().json(DEFAULT_CONTEXT, true));
    assertThat(config.getRelatedStringsTypeByRepositoryIdJson()).isEqualTo("{\"8\":\"ID_PREFIX\"}");
  }

  @Test
  public void changingToManualReplacesTheLegacyOverrideAndPinsBothChoices() throws Exception {
    var row = new RepositoryAiTranslateRecommendation(7L);
    row.setRecommendation("TARGET_ONLY_DOCUMENT_V1", "ASSET");
    when(recommendations.findById(7L)).thenReturn(Optional.of(row));
    when(recommendations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    config.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ID_PREFIX\"}");
    update(
            """
        {"overrideMode":null,"recommendationMode":"MANUAL","configuredTranslateType":"TARGET_ONLY_NEW",
         "configuredRelatedStringsType":"NONE"}
        """)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.recommendationMode").value("MANUAL"))
        .andExpect(jsonPath("$.effectiveTranslateType").value("TARGET_ONLY_NEW"))
        .andExpect(jsonPath("$.effectiveRelatedStringsType").value("NONE"));
    update("{\"overrideMode\":null}").andExpect(status().isOk());
    update("{\"overrideMode\":\"USAGES\"}").andExpect(status().isBadRequest());
    mvc.perform(get(PATH))
        .andExpect(jsonPath("$.configuredRelatedStringsType").value("NONE"))
        .andExpect(jsonPath("$.recommendationStatus").value("CONFIDENT"))
        .andExpect(jsonPath("$.recommendedTranslateType").value("TARGET_ONLY_DOCUMENT_V1"));
    update("{\"overrideMode\":\"ID_PREFIX\",\"recommendationMode\":\"AUTO\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.effectiveTranslateType").value("TARGET_ONLY_DOCUMENT_V1"))
        .andExpect(jsonPath("$.effectiveRelatedStringsType").value("ID_PREFIX"));
  }

  @Test
  public void resettingExplicitAutoImmediatelyUsesTheGlobalManualPair() throws Exception {
    config.setDefaultRecommendationMode(RepositoryAiTranslateRecommendation.Mode.MANUAL);
    var row = new RepositoryAiTranslateRecommendation(7L);
    row.setRecommendation("TARGET_ONLY_DOCUMENT_V1", "ASSET");
    when(recommendations.findById(7L)).thenReturn(Optional.of(row));
    when(recommendations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

    update("{\"overrideMode\":null,\"recommendationMode\":\"AUTO\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.effectiveRecommendationMode").value("AUTO"))
        .andExpect(jsonPath("$.effectiveRelatedStringsType").value("ASSET"));
    update("{\"overrideMode\":null,\"recommendationMode\":\"INHERIT\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.recommendationMode").value("INHERIT"))
        .andExpect(jsonPath("$.defaultRecommendationMode").value("MANUAL"))
        .andExpect(jsonPath("$.effectiveRecommendationMode").value("MANUAL"))
        .andExpect(jsonPath("$.effectiveRelatedStringsType").value("USAGES"));
  }

  @Test
  public void requiresOverrideFieldAndValidMode() throws Exception {
    config.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"NONE\"}");
    for (String body :
        List.of(
            "{}",
            "{\"overrideMode\":\"unknown\"}",
            "{\"overrideMode\":null,\"recommendationMode\":\"MANUAL\"}",
            "{\"overrideMode\":null,\"configuredRelatedStringsType\":\"ASSET\"}",
            "{\"overrideMode\":null,\"recommendationMode\":\"AUTO\",\"configuredRelatedStringsType\":\"ASSET\"}",
            "{\"overrideMode\":null,\"recommendationMode\":\"AUTO_WITH_HINT\",\"configuredTranslateType\":\"WITH_REVIEW\",\"configuredRelatedStringsType\":\"ASSET\"}")) {
      update(body).andExpect(status().isBadRequest());
    }
    assertThat(config.getRelatedStringsTypeByRepositoryIdJson()).isEqualTo("{\"7\":\"NONE\"}");
  }

  @Test
  public void rejectsMissingAndDeletedRepositories() throws Exception {
    var deleted = new Repository();
    deleted.setDeleted(true);
    for (Optional<Repository> missing :
        List.of(Optional.<Repository>empty(), Optional.of(deleted))) {
      when(repositoryRepository.findNoGraphById(7L)).thenReturn(missing);
      mvc.perform(get(PATH)).andExpect(status().isNotFound());
      update("{\"overrideMode\":\"ASSET\"}").andExpect(status().isNotFound());
    }
  }

  private ResultActions update(String json) throws Exception {
    return mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(json));
  }
}
