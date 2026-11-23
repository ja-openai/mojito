package com.box.l10n.mojito.service.jsonconfiglocalization;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.AiTranslateRun;
import com.box.l10n.mojito.entity.JsonConfigLocalizationEntity;
import com.box.l10n.mojito.entity.JsonConfigLocalizationRunEntity;
import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.jsonconfiglocalization.JsonConfigLocalizationProcessorService.TranslationScope;
import com.box.l10n.mojito.service.jsonconfiglocalization.JsonConfigLocalizationService.JsonConfigLocalization;
import com.box.l10n.mojito.service.jsonconfiglocalization.JsonConfigLocalizationService.RepositoryRef;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigRepository;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateConfigurationProperties;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDefaults;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateRunService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateService.AiTranslateInput;
import com.box.l10n.mojito.service.pollableTask.PollableFutureTaskResult;
import com.box.l10n.mojito.service.pollableTask.PollableTaskService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

public class JsonConfigLocalizationAutomationServiceTest {

  @Test
  public void defaultsToUsagesWhenRepositoryHasNoOverride() throws InterruptedException {
    assertContextMode(Map.of(99L, "ASSET"), Map.of(), "USAGES");
  }

  @Test
  public void propagatesAssetOverrideToTranslationAndRunHistory() throws InterruptedException {
    assertContextMode(Map.of(2L, "ASSET"), Map.of("repository-a", "ID_PREFIX"), "ASSET");
  }

  @Test
  public void preservesNoneOverrideAsOptOut() throws InterruptedException {
    assertContextMode(Map.of(2L, "NONE"), Map.of("repository-a", "ASSET"), "NONE");
  }

  @Test
  public void applicationPropertyOverrideRemainsFallback() throws InterruptedException {
    assertContextMode(Map.of(), Map.of("repository-a", "ID_PREFIX"), "ID_PREFIX");
  }

  private void assertContextMode(
      Map<Long, String> savedOverrides, Map<String, String> propertyOverrides, String expectedMode)
      throws InterruptedException {
    JsonConfigLocalizationRepository setupRepository = mock(JsonConfigLocalizationRepository.class);
    JsonConfigLocalizationService setupService = mock(JsonConfigLocalizationService.class);
    JsonConfigLocalizationProcessorService processor =
        mock(JsonConfigLocalizationProcessorService.class);
    JsonConfigLocalizationRunService setupRunService = mock(JsonConfigLocalizationRunService.class);
    AiTranslateService aiTranslateService = mock(AiTranslateService.class);
    AiTranslateRunService aiTranslateRunService = mock(AiTranslateRunService.class);
    PollableTaskService pollableTaskService = mock(PollableTaskService.class);
    RepositoryRepository repositoryRepository = mock(RepositoryRepository.class);
    AiTranslateConfigurationProperties properties = new AiTranslateConfigurationProperties();
    properties.setRelatedStringsTypeByRepository(propertyOverrides);
    AiTranslateAutomationConfigRepository configRepository =
        mock(AiTranslateAutomationConfigRepository.class);
    ObjectMapper mapper = new ObjectMapper();
    AiTranslateAutomationConfigEntity automationConfig = new AiTranslateAutomationConfigEntity();
    automationConfig.setRelatedStringsTypeByRepositoryIdJson(
        mapper.writeValueAsStringUnchecked(savedOverrides));
    when(configRepository.findAllByOrderByIdAsc()).thenReturn(List.of(automationConfig));
    AiTranslateAutomationConfigService automationConfigService =
        new AiTranslateAutomationConfigService(
            configRepository, mapper, repositoryRepository, mock(LocaleService.class), properties);

    JsonConfigLocalizationEntity entity = new JsonConfigLocalizationEntity();
    entity.setAutomationEnabled(true);
    when(setupRepository.findById(1L)).thenReturn(Optional.of(entity));
    JsonConfigLocalization setup =
        new JsonConfigLocalization(
            1L,
            null,
            null,
            "Sample configuration",
            new RepositoryRef(2L, "repository-a", "en", 1),
            "strings.json",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            true,
            null,
            null,
            "{\"translate\":true,\"merge\":false,\"saveConfig\":false,\"push\":false}");
    when(setupService.getByIdForSystem(1L)).thenReturn(setup);
    JsonConfigLocalizationRunEntity run = new JsonConfigLocalizationRunEntity();
    run.setId(3L);
    when(setupRunService.createRunningRun(any(), any(), any())).thenReturn(run);
    when(processor.getTranslationScopeForSetupForSystem(1L))
        .thenReturn(new TranslationScope("repository-a", List.of("fr"), List.of(4L)));
    Repository repository = new Repository();
    repository.setId(2L);
    repository.setName("repository-a");
    when(repositoryRepository.findNoGraphById(2L)).thenReturn(Optional.of(repository));
    when(repositoryRepository.findByName("repository-a")).thenReturn(repository);
    PollableTask task = new PollableTask();
    task.setId(5L);
    PollableFutureTaskResult<Void> future = new PollableFutureTaskResult<>();
    future.setPollableTask(task);
    when(aiTranslateService.aiTranslateAsync(any(), anyString())).thenReturn(future);

    JsonConfigLocalizationAutomationService service =
        new JsonConfigLocalizationAutomationService(
            new ObjectMapper(),
            setupRepository,
            setupService,
            processor,
            mock(StatsigJsonConfigLocalizationService.class),
            setupRunService,
            properties,
            automationConfigService,
            aiTranslateService,
            aiTranslateRunService,
            pollableTaskService,
            repositoryRepository);
    service.runAutomationFromCron(1L);

    ArgumentCaptor<AiTranslateInput> input = ArgumentCaptor.forClass(AiTranslateInput.class);
    verify(aiTranslateService).aiTranslateAsync(input.capture(), eq("json-config-localization-1"));
    assertEquals(expectedMode, input.getValue().relatedStringsType());
    verify(aiTranslateRunService)
        .createScheduledRun(
            AiTranslateRun.TriggerSource.CRON,
            repository,
            null,
            task,
            properties.getModelName(),
            AiTranslateDefaults.TRANSLATE_TYPE,
            expectedMode,
            1);
    verify(pollableTaskService).waitForPollableTask(5L);
  }
}
