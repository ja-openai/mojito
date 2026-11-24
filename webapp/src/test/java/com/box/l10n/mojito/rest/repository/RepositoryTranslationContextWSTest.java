package com.box.l10n.mojito.rest.repository;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigRepository;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateConfigurationProperties;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

public class RepositoryTranslationContextWSTest {

  private static final String PATH = "/api/repositories/7/translation-context";
  private final RepositoryRepository repositories = mock(RepositoryRepository.class);
  private final AiTranslateAutomationConfigRepository configs =
      mock(AiTranslateAutomationConfigRepository.class);
  private final AiTranslateAutomationConfigEntity config = new AiTranslateAutomationConfigEntity();
  private final AiTranslateConfigurationProperties properties =
      new AiTranslateConfigurationProperties();
  private final Repository repository = new Repository();
  private MockMvc mvc;

  @Before
  public void setUp() {
    repository.setId(7L);
    repository.setName("example-project");
    when(repositories.findNoGraphById(7L)).thenReturn(Optional.of(repository));
    when(configs.findAllByOrderByIdAsc()).thenReturn(List.of(config));
    var service =
        new AiTranslateAutomationConfigService(
            configs, new ObjectMapper(), repositories, mock(LocaleService.class), properties);
    org.springframework.test.util.ReflectionTestUtils.setField(
        service,
        "translationLocaleSettings",
        mock(com.box.l10n.mojito.service.repository.TranslationLocaleSettingsStore.class));
    org.springframework.test.util.ReflectionTestUtils.setField(
        service,
        "history",
        mock(com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.class));
    mvc = MockMvcBuilders.standaloneSetup(new RepositoryTranslationContextWS(service)).build();
  }

  @Test
  public void returnsFallbackAndEffectiveProvenanceAndExplicitNullOverride() throws Exception {
    var result =
        mvc.perform(get(PATH))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.fallbackMode").value("USAGES"))
            .andExpect(jsonPath("$.fallbackSource").value("DEFAULT"))
            .andExpect(jsonPath("$.effectiveMode").value("USAGES"))
            .andExpect(jsonPath("$.effectiveSource").value("DEFAULT"))
            .andReturn();
    assertEquals(
        true,
        new ObjectMapper()
            .readTree(result.getResponse().getContentAsString())
            .get("overrideMode")
            .isNull());
    verify(configs, never()).save(any());
  }

  @Test
  public void savesExplicitNoneAndResetRestoresDeploymentFallback() throws Exception {
    properties.setRelatedStringsTypeByRepository(Map.of("example-project", "ASSET"));
    config.setRelatedStringsTypeByRepositoryIdJson("{\"8\":\"ID_PREFIX\"}");
    mvc.perform(
            put(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"overrideMode\":\" none \"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.overrideMode").value("NONE"))
        .andExpect(jsonPath("$.fallbackMode").value("ASSET"))
        .andExpect(jsonPath("$.fallbackSource").value("DEPLOYMENT"))
        .andExpect(jsonPath("$.effectiveMode").value("NONE"))
        .andExpect(jsonPath("$.effectiveSource").value("REPOSITORY"));
    mvc.perform(
            put(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"overrideMode\":null}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.fallbackMode").value("ASSET"))
        .andExpect(jsonPath("$.effectiveMode").value("ASSET"))
        .andExpect(jsonPath("$.effectiveSource").value("DEPLOYMENT"));
    assertEquals("{\"8\":\"ID_PREFIX\"}", config.getRelatedStringsTypeByRepositoryIdJson());
  }

  @Test
  public void missingAndInvalidModesCannotAccidentallyClearOverride() throws Exception {
    config.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    for (String payload :
        List.of(
            "{}",
            "null",
            "{\"overrideMode\":\"\"}",
            "{\"overrideMode\":\" \"}",
            "{\"overrideMode\":\"unknown\"}",
            "{\"overrideMode\":[]}")) {
      mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(payload))
          .andExpect(status().isBadRequest());
      assertEquals("{\"7\":\"ASSET\"}", config.getRelatedStringsTypeByRepositoryIdJson());
    }
    verify(configs, never()).save(any());
  }

  @Test
  public void missingAndDeletedRepositoriesReturnNotFound() throws Exception {
    when(repositories.findNoGraphById(7L)).thenReturn(Optional.empty());
    mvc.perform(get(PATH)).andExpect(status().isNotFound());
    mvc.perform(
            put(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"overrideMode\":null}"))
        .andExpect(status().isNotFound());
    when(repositories.findNoGraphById(7L)).thenReturn(Optional.of(repository));
    repository.setDeleted(true);
    mvc.perform(get(PATH)).andExpect(status().isNotFound());
    mvc.perform(
            put(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"overrideMode\":\"NONE\"}"))
        .andExpect(status().isNotFound());
    verify(configs, never()).save(any());
  }
}
