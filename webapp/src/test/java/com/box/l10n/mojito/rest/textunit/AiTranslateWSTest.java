package com.box.l10n.mojito.rest.textunit;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.AiTranslateRun;
import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.security.AuditorAwareImpl;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigRepository;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateConfigurationProperties;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateRecommendationService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateRunService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateService;
import com.box.l10n.mojito.service.oaitranslate.RepositoryAiTranslateRecommendationRepository;
import com.box.l10n.mojito.service.pollableTask.PollableFuture;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

public class AiTranslateWSTest {
  private final AiTranslateRecommendationService recommendations =
      mock(AiTranslateRecommendationService.class);
  private final RepositoryAiTranslateRecommendationRepository stored =
      mock(RepositoryAiTranslateRecommendationRepository.class);

  @Test
  public void repositoryDefaultsPreviewIsReadOnlyAndShowsAPendingHint() throws Exception {
    var ws = new AiTranslateWS();
    ws.repositoryRepository = mock(RepositoryRepository.class);
    configureSavedContext(ws, Map.of());
    when(ws.repositoryRepository.findNoGraphById(7L)).thenReturn(Optional.of(new Repository()));
    var row = new RepositoryAiTranslateRecommendation(7L);
    row.configure(Mode.AUTO_WITH_HINT, "TARGET_ONLY_DOCUMENT_V1", "ASSET");
    when(stored.findById(7L)).thenReturn(Optional.of(row));
    assertEquals(
        new AiTranslateWS.RepositoryDefaults(
            Mode.AUTO_WITH_HINT, null, "TARGET_ONLY_DOCUMENT_V1", "ASSET"),
        ws.getRepositoryDefaults(7L));
    verifyNoInteractions(recommendations);
  }

  @Test
  public void aiTranslateRecordsManualRunHistory() {
    AiTranslateWS ws = new AiTranslateWS();
    ws.aiTranslateService = mock(AiTranslateService.class);
    ws.repositoryRepository = mock(RepositoryRepository.class);
    ws.aiTranslateConfigurationProperties = new AiTranslateConfigurationProperties();
    configureSavedContext(ws, Map.of()).setTranslateType("TARGET_ONLY_DOCUMENT_V1");
    ws.aiTranslateRunService = mock(AiTranslateRunService.class);
    ws.auditorAwareImpl = mock(AuditorAwareImpl.class);

    Repository repository = new Repository();
    repository.setId(7L);
    repository.setName("repo");
    PollableTask pollableTask = new PollableTask();
    pollableTask.setId(42L);
    User user = new User();
    user.setId(5L);
    PollableFuture<Void> pollableFuture = mock(PollableFuture.class);

    when(ws.aiTranslateService.aiTranslateAsync(any())).thenReturn(pollableFuture);
    when(pollableFuture.getPollableTask()).thenReturn(pollableTask);
    when(ws.repositoryRepository.findByName("repo")).thenReturn(repository);
    when(ws.auditorAwareImpl.getCurrentAuditor()).thenReturn(Optional.of(user));

    ws.aiTranslate(
        new AiTranslateWS.ProtoAiTranslateRequest(
            "repo",
            List.of("fr-FR"),
            25,
            null,
            false,
            "model-name",
            null,
            "USAGES",
            "WITH_REVIEW",
            "FOR_TRANSLATION",
            "REVIEW_NEEDED",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            false,
            false,
            false,
            false,
            null));

    ArgumentCaptor<AiTranslateService.AiTranslateInput> input =
        ArgumentCaptor.forClass(AiTranslateService.AiTranslateInput.class);
    verify(ws.aiTranslateService).aiTranslateAsync(input.capture());
    assertEquals("USAGES", input.getValue().relatedStringsType());
    assertEquals("WITH_REVIEW", input.getValue().translateType());

    verify(ws.aiTranslateRunService)
        .createScheduledRun(
            eq(AiTranslateRun.TriggerSource.MANUAL),
            eq(repository),
            eq(5L),
            eq(pollableTask),
            eq("model-name"),
            eq("WITH_REVIEW"),
            eq("USAGES"),
            eq(25));
    verifyNoInteractions(recommendations);
  }

  @Test
  public void firstRunAssessesRepositoryDefaultsBeforeQueueingAndRecordingThem() {
    AiTranslateWS ws = new AiTranslateWS();
    ws.aiTranslateService = mock(AiTranslateService.class);
    ws.repositoryRepository = mock(RepositoryRepository.class);
    ws.aiTranslateConfigurationProperties = new AiTranslateConfigurationProperties();
    var config = configureSavedContext(ws, Map.of());
    config.setTranslateType("TARGET_ONLY_NEW");
    config.setRelatedStringsType("USAGES");
    var assessment = new RepositoryAiTranslateRecommendation(7L);
    assessment.setRecommendation("TARGET_ONLY_DOCUMENT_V1", "ASSET");
    when(recommendations.assessOnFirstUse(7L)).thenReturn(assessment);
    ws.aiTranslateRunService = mock(AiTranslateRunService.class);
    ws.auditorAwareImpl = mock(AuditorAwareImpl.class);

    Repository repository = new Repository();
    repository.setId(7L);
    repository.setName("repo");
    PollableTask pollableTask = new PollableTask();
    PollableFuture<Void> pollableFuture = mock(PollableFuture.class);

    when(ws.aiTranslateService.aiTranslateAsync(any())).thenReturn(pollableFuture);
    when(pollableFuture.getPollableTask()).thenReturn(pollableTask);
    when(ws.repositoryRepository.findByName("repo")).thenReturn(repository);
    ws.aiTranslateConfigurationProperties.setModelName("default-model");
    when(ws.auditorAwareImpl.getCurrentAuditor()).thenReturn(Optional.empty());

    ws.aiTranslate(
        new AiTranslateWS.ProtoAiTranslateRequest(
            "repo",
            List.of("fr-FR"),
            25,
            null,
            false,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            false,
            false,
            false,
            false,
            null));

    ArgumentCaptor<AiTranslateService.AiTranslateInput> input =
        ArgumentCaptor.forClass(AiTranslateService.AiTranslateInput.class);
    verify(ws.aiTranslateService).aiTranslateAsync(input.capture());
    assertEquals("ASSET", input.getValue().relatedStringsType());
    assertEquals("USAGES", ws.getConfig().relatedStringsType());

    assertEquals("TARGET_ONLY_DOCUMENT_V1", input.getValue().translateType());
    assertEquals("TARGET_ONLY_NEW", ws.getConfig().translateType());
    verify(recommendations).assessOnFirstUse(7L);
    verify(ws.aiTranslateRunService)
        .createScheduledRun(
            eq(AiTranslateRun.TriggerSource.MANUAL),
            eq(repository),
            isNull(),
            eq(pollableTask),
            eq("default-model"),
            eq("TARGET_ONLY_DOCUMENT_V1"),
            eq("ASSET"),
            eq(25));
  }

  @Test
  public void repositoryContextAndExplicitChoicesAreCapturedInTaskAndHistory() {
    for (boolean useBatch : List.of(false, true)) {
      for (String requestedType : new String[] {null, "NONE", "USAGES", "ID_PREFIX", "ASSET"}) {
        AiTranslateWS ws = new AiTranslateWS();
        ws.aiTranslateService = mock(AiTranslateService.class);
        ws.repositoryRepository = mock(RepositoryRepository.class);
        ws.aiTranslateConfigurationProperties = new AiTranslateConfigurationProperties();
        configureSavedContext(ws, Map.of(7L, "ASSET"));
        ws.aiTranslateRunService = mock(AiTranslateRunService.class);
        ws.auditorAwareImpl = mock(AuditorAwareImpl.class);

        Repository repository = new Repository();
        repository.setId(7L);
        repository.setName("repository-a");
        PollableTask task = new PollableTask();
        PollableFuture<Void> future = mock(PollableFuture.class);
        when(ws.aiTranslateService.aiTranslateAsync(any())).thenReturn(future);
        when(future.getPollableTask()).thenReturn(task);
        when(ws.repositoryRepository.findByName("repository-a")).thenReturn(repository);
        when(ws.auditorAwareImpl.getCurrentAuditor()).thenReturn(Optional.empty());

        ws.aiTranslate(
            new AiTranslateWS.ProtoAiTranslateRequest(
                "repository-a",
                List.of("fr"),
                25,
                null,
                useBatch,
                "model",
                null,
                requestedType,
                "TARGET_ONLY_NEW",
                "FOR_TRANSLATION",
                "REVIEW_NEEDED",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                false,
                false,
                false,
                null));

        String expectedType = requestedType == null ? "ASSET" : requestedType;
        ArgumentCaptor<AiTranslateService.AiTranslateInput> input =
            ArgumentCaptor.forClass(AiTranslateService.AiTranslateInput.class);
        verify(ws.aiTranslateService).aiTranslateAsync(input.capture());
        assertEquals(expectedType, input.getValue().relatedStringsType());
        assertEquals(useBatch, input.getValue().useBatch());
        verify(ws.aiTranslateRunService)
            .createScheduledRun(
                eq(AiTranslateRun.TriggerSource.MANUAL),
                eq(repository),
                isNull(),
                eq(task),
                eq("model"),
                eq("TARGET_ONLY_NEW"),
                eq(expectedType),
                eq(25));
      }
    }
    verifyNoInteractions(recommendations);
  }

  private AiTranslateAutomationConfigEntity configureSavedContext(
      AiTranslateWS ws, Map<Long, String> overrides) {
    AiTranslateAutomationConfigRepository configRepository =
        mock(AiTranslateAutomationConfigRepository.class);
    ObjectMapper mapper = new ObjectMapper();
    AiTranslateAutomationConfigEntity config = new AiTranslateAutomationConfigEntity();
    config.setRelatedStringsTypeByRepositoryIdJson(mapper.writeValueAsStringUnchecked(overrides));
    when(configRepository.findFirstByOrderByIdAsc()).thenReturn(config);
    ws.aiTranslateAutomationConfigService =
        new AiTranslateAutomationConfigService(
            configRepository,
            mapper,
            ws.repositoryRepository,
            mock(LocaleService.class),
            stored,
            recommendations);
    return config;
  }
}
