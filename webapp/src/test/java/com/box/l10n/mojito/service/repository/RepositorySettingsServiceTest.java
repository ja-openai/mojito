package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.ConfigurationHistory;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.rest.repository.RepositorySettingsWS;
import com.box.l10n.mojito.rest.repository.RepositoryTargetLocalesResponse;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.security.AuditorAwareImpl;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryRepository;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.ContextSource;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.RepositoryContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

public class RepositorySettingsServiceTest {
  private static final String PATH = "/api/repositories/7/settings";
  private static final String UPDATE =
      "{\"targetLocaleTags\":[\"ja\"],\"contextMode\":\"NONE\",\"generationExcludedLocaleTags\":[]}";
  private final TranslationLocaleSettingsStore global = mock(TranslationLocaleSettingsStore.class);
  private final RepositoryRepository repositories = mock(RepositoryRepository.class);
  private final RepositoryTargetLocalesService targets = mock(RepositoryTargetLocalesService.class);
  private final AiTranslateAutomationConfigService context =
      mock(AiTranslateAutomationConfigService.class);
  private final RepositoryGenerationService generation = mock(RepositoryGenerationService.class);
  private final ConfigurationHistoryRepository rows = mock(ConfigurationHistoryRepository.class);
  private final com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService
      integrity =
          mock(
              com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService
                  .class);
  private final ObjectMapper json = new ObjectMapper();
  private final ConfigurationHistoryService history =
      new ConfigurationHistoryService(rows, json, mock(AuditorAwareImpl.class));
  private final RepositorySettingsService service =
      new RepositorySettingsService(
          global, repositories, targets, context, generation, history, integrity);
  private final RepositoryTargetLocalesResponse initialTargets =
      new RepositoryTargetLocalesResponse("en", List.of("fr"), List.of("fr"), null);
  private final RepositoryContext initialContext =
      new RepositoryContext(null, "USAGES", ContextSource.DEFAULT, "USAGES", ContextSource.DEFAULT);
  private final RepositoryGenerationService.Settings initialGeneration =
      new RepositoryGenerationService.Settings(List.of("fr"), null, List.of("fr"));
  private MockMvc mvc;

  @Before
  public void setup() throws Exception {
    var integritySettings =
        new com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService
            .Settings(null, null, List.of(), List.of());
    when(integrity.getSettings(7L)).thenReturn(integritySettings);
    when(integrity.updateSelectionWithoutHistory(7L, null)).thenReturn(integritySettings);
    Repository repository = new Repository();
    repository.setId(7L);
    when(repositories.findNoGraphById(7L)).thenReturn(Optional.of(repository));
    when(targets.getTargetLocales(7L)).thenReturn(initialTargets);
    when(context.getRepositoryContext(7L)).thenReturn(initialContext);
    when(generation.getSettings(7L)).thenReturn(initialGeneration);
    when(targets.updateOverrideWithoutHistory(7L, List.of("ja")))
        .thenReturn(
            new RepositoryTargetLocalesResponse("en", List.of("ja"), List.of("fr"), List.of("ja")));
    when(context.updateRepositoryContextWithoutHistory(7L, "NONE"))
        .thenReturn(
            new RepositoryContext(
                "NONE", "USAGES", ContextSource.DEFAULT, "NONE", ContextSource.REPOSITORY));
    when(generation.updateOverrideWithoutHistory(7L, List.of()))
        .thenReturn(new RepositoryGenerationService.Settings(List.of("fr"), List.of(), List.of()));
    mvc = MockMvcBuilders.standaloneSetup(new RepositorySettingsWS(service)).build();
  }

  @Test
  public void savesAllSectionsWithOneHistoryEntryAndRefreshesBeforeTakingTheSnapshot()
      throws Exception {
    mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(UPDATE))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.targetLocales.targetLocaleTags[0]").value("ja"))
        .andExpect(jsonPath("$.translationContext.overrideMode").value("NONE"))
        .andExpect(jsonPath("$.generationExclusions.overrideLocaleTags").isEmpty());
    var order = inOrder(global, repositories, targets, context, generation, rows);
    order.verify(global).watchLocaleTags();
    order.verify(repositories).findNoGraphById(7L);
    order.verify(context).prepareForRepositorySettings();
    order.verify(generation).prepareForRepositorySettings(7L);
    order.verify(targets).getTargetLocales(7L);
    order.verify(context).getRepositoryContext(7L);
    order.verify(generation).getSettings(7L);
    order.verify(targets).updateOverrideWithoutHistory(7L, List.of("ja"));
    order.verify(context).updateRepositoryContextWithoutHistory(7L, "NONE");
    order.verify(generation).updateOverrideWithoutHistory(7L, List.of());
    ArgumentCaptor<ConfigurationHistory> entry =
        ArgumentCaptor.forClass(ConfigurationHistory.class);
    order.verify(rows).save(entry.capture());
    assertThat(entry.getValue().getAction()).isEqualTo("SETTINGS_UPDATED");
    assertThat(entry.getValue().getSubjectId()).isEqualTo(7L);
    var before = json.readTree(entry.getValue().getBeforeJson());
    var after = json.readTree(entry.getValue().getAfterJson());
    assertThat(before.get("targetLocaleTags").isNull()).isTrue();
    assertThat(before.get("contextMode").isNull()).isTrue();
    assertThat(before.get("generationExcludedLocaleTags").isNull()).isTrue();
    assertThat(after.get("targetLocaleTags").get(0).asText()).isEqualTo("ja");
    assertThat(after.get("contextMode").asText()).isEqualTo("NONE");
    assertThat(after.get("generationExcludedLocaleTags").isArray()).isTrue();
    assertThat(after.get("effectiveGenerationExcludedLocaleTags").isEmpty()).isTrue();
  }

  @Test
  public void combinedHistoryUsesTheRefreshedGenerationOverride() throws Exception {
    var current =
        new RepositoryGenerationService.Settings(List.of("fr"), List.of("ja"), List.of("ja"));
    org.mockito.Mockito.doAnswer(
            call -> {
              when(generation.getSettings(7L)).thenReturn(current);
              return null;
            })
        .when(generation)
        .prepareForRepositorySettings(7L);
    mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(UPDATE))
        .andExpect(status().isOk());
    var captured = ArgumentCaptor.forClass(ConfigurationHistory.class);
    verify(rows).save(captured.capture());
    assertThat(
            json.readTree(captured.getValue().getBeforeJson())
                .get("generationExcludedLocaleTags")
                .get(0)
                .asText())
        .isEqualTo("ja");
  }

  @Test
  public void namedConfigurationSelectionIsSavedWithTheOtherSectionsAndRecorded() throws Exception {
    var selection =
        new com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService
            .Selection(3L);
    var configured =
        new com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService
            .Settings(3L, "web-messages", List.of(), List.of());
    when(integrity.updateSelectionWithoutHistory(7L, selection)).thenReturn(configured);
    mvc.perform(
            put(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    UPDATE.substring(0, UPDATE.length() - 1)
                        + ",\"integrityCheckers\":{\"configurationId\":3}}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.integrityCheckers.configurationId").value(3));
    verify(integrity).updateSelectionWithoutHistory(7L, selection);
    var captured = ArgumentCaptor.forClass(ConfigurationHistory.class);
    verify(rows).save(captured.capture());
    assertThat(
            json.readTree(captured.getValue().getBeforeJson())
                .get("integrityCheckerConfigurationId")
                .isNull())
        .isTrue();
    assertThat(
            json.readTree(captured.getValue().getAfterJson())
                .get("integrityCheckerConfigurationName")
                .asText())
        .isEqualTo("web-messages");
  }

  @Test
  public void optionalSelectionDistinguishesOmittedFromExplicitLocalAndRequiresNestedId()
      throws Exception {
    var local =
        new com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService
            .Selection(null);
    when(integrity.updateSelectionWithoutHistory(7L, local))
        .thenReturn(
            new com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService
                .Settings(null, null, List.of(), List.of()));
    mvc.perform(
            put(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    UPDATE.substring(0, UPDATE.length() - 1)
                        + ",\"integrityCheckers\":{\"configurationId\":null}}"))
        .andExpect(status().isOk());
    verify(integrity).updateSelectionWithoutHistory(7L, local);
    mvc.perform(
            put(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(UPDATE.substring(0, UPDATE.length() - 1) + ",\"integrityCheckers\":{}}"))
        .andExpect(status().isBadRequest());
  }

  @Test
  public void explicitNullInheritsAndUnchangedEffectiveSettingsDoNotCreateHistory()
      throws Exception {
    when(targets.updateOverrideWithoutHistory(7L, null)).thenReturn(initialTargets);
    when(context.updateRepositoryContextWithoutHistory(7L, null)).thenReturn(initialContext);
    when(generation.updateOverrideWithoutHistory(7L, null)).thenReturn(initialGeneration);

    mvc.perform(
            put(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"targetLocaleTags\":null,\"contextMode\":null,\"generationExcludedLocaleTags\":null}"))
        .andExpect(status().isOk());

    verify(targets).updateOverrideWithoutHistory(7L, null);
    verify(context).updateRepositoryContextWithoutHistory(7L, null);
    verify(generation).updateOverrideWithoutHistory(7L, null);
    verify(rows, never()).save(any());
  }

  @Test
  public void everyFieldIsRequiredSoAnOmittedFieldCannotSilentlyResetASetting() throws Exception {
    for (String body :
        List.of(
            "{}",
            "null",
            "{\"contextMode\":null,\"generationExcludedLocaleTags\":null}",
            "{\"targetLocaleTags\":null,\"generationExcludedLocaleTags\":null}",
            "{\"targetLocaleTags\":null,\"contextMode\":null}")) {
      mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(global, repositories, targets, context, generation, rows);
  }

  @Test
  public void lateValidationAndCheckedFailuresRollBackAllEarlierSections() throws Exception {
    var source =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:repository-settings-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(source);
    try {
      jdbc.execute(
          "create table settings_marker (id bigint primary key, targets varchar(20), context_mode varchar(20))");
      jdbc.update("insert into settings_marker values (7, 'fr', 'USAGES')");
      var updatedTargets =
          new RepositoryTargetLocalesResponse("en", List.of("ja"), List.of("fr"), List.of("ja"));
      when(targets.updateOverrideWithoutHistory(7L, List.of("ja")))
          .thenAnswer(
              invocation -> {
                jdbc.update("update settings_marker set targets = 'ja' where id = 7");
                return updatedTargets;
              });
      when(context.updateRepositoryContextWithoutHistory(7L, "NONE"))
          .thenAnswer(
              invocation -> {
                jdbc.update("update settings_marker set context_mode = 'NONE' where id = 7");
                return new RepositoryContext(
                    "NONE", "USAGES", ContextSource.DEFAULT, "NONE", ContextSource.REPOSITORY);
              });
      var transactions = new TransactionInterceptor();
      transactions.setTransactionManager(new DataSourceTransactionManager(source));
      transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
      var proxy = new ProxyFactory(service);
      proxy.setProxyTargetClass(true);
      proxy.addAdvice(transactions);
      var transactionalMvc =
          MockMvcBuilders.standaloneSetup(
                  new RepositorySettingsWS((RepositorySettingsService) proxy.getProxy()))
              .build();
      for (Exception failure :
          List.of(
              new IllegalArgumentException("Invalid generation locale"),
              new RepositoryWithIdNotFoundException(7L))) {
        org.mockito.Mockito.doThrow(failure)
            .when(generation)
            .updateOverrideWithoutHistory(7L, List.of());
        transactionalMvc
            .perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(UPDATE))
            .andExpect(
                failure instanceof IllegalArgumentException
                    ? status().isBadRequest()
                    : status().isNotFound());
        assertThat(
                jdbc.queryForObject(
                    "select targets from settings_marker where id = 7", String.class))
            .isEqualTo("fr");
        assertThat(
                jdbc.queryForObject(
                    "select context_mode from settings_marker where id = 7", String.class))
            .isEqualTo("USAGES");
      }
      org.mockito.Mockito.doReturn(initialGeneration)
          .when(generation)
          .updateOverrideWithoutHistory(7L, List.of());
      var selected =
          new com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService
              .Selection(999L);
      org.mockito.Mockito.doThrow(new IllegalArgumentException("Unknown integrity configuration"))
          .when(integrity)
          .updateSelectionWithoutHistory(7L, selected);
      transactionalMvc
          .perform(
              put(PATH)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      UPDATE.substring(0, UPDATE.length() - 1)
                          + ",\"integrityCheckers\":{\"configurationId\":999}}"))
          .andExpect(status().isBadRequest());
      assertThat(
              jdbc.queryForObject("select targets from settings_marker where id = 7", String.class))
          .isEqualTo("fr");
      assertThat(
              jdbc.queryForObject(
                  "select context_mode from settings_marker where id = 7", String.class))
          .isEqualTo("USAGES");
      verify(rows, never()).save(any());
    } finally {
      jdbc.execute("shutdown");
    }
  }
}
