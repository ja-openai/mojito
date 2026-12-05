package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.AiTranslateRun;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.pollableTask.PollableFutureTaskResult;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTestData;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantService;
import com.box.l10n.mojito.test.TestIdWatcher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Timestamp;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

public class AiTranslateAutomationWatermarkTest extends ServiceTestBase {

  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();

  @Autowired AiTranslateRunRepository aiTranslateRunRepository;

  @Autowired AiTranslateRunService aiTranslateRunService;

  @Autowired TMService tmService;

  @Autowired TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository;

  @Autowired TMTextUnitCurrentVariantService tmTextUnitCurrentVariantService;

  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired RepositoryService repositoryService;
  @Autowired RepositoryRepository repositoryRepository;
  @Autowired RepositoryLocaleRepository repositoryLocaleRepository;

  @Test
  public void schedulesRepositoriesWithoutPreviousCompletedRuns() {
    TMTestData data = new TMTestData(testIdWatcher);

    assertThat(data.repository.getRepositoryStatistic().getRepositoryLocaleStatistics()).isEmpty();
    assertThat(aiTranslateRunService.getLatestCompletedRunStarts(List.of(data.repository.getId())))
        .isEmpty();
    assertThat(hasChangesSinceLastCompletedRun(data)).isTrue();
  }

  @Test
  public void skipsRepositoriesWithoutChangesSinceTheirLastCompletedRun() {
    TMTestData data = new TMTestData(testIdWatcher);
    recordCompletedRunAfterExistingCurrentVariants(data);

    assertThat(hasChangesSinceLastCompletedRun(data)).isFalse();
  }

  @Test
  public void detectsDeletedCurrentTranslationsSinceTheLastCompletedRun() {
    TMTestData data = new TMTestData(testIdWatcher);
    recordCompletedRunAfterExistingCurrentVariants(data);
    TMTextUnitCurrentVariant currentVariant =
        tmTextUnitCurrentVariantRepository.findByLocale_IdAndTmTextUnit_Id(
            data.frFR.getId(), data.addTMTextUnit1.getId());

    tmTextUnitCurrentVariantService.removeCurrentVariant(currentVariant.getId());

    assertThat(hasChangesSinceLastCompletedRun(data)).isTrue();
  }

  @Test
  public void detectsTargetVariantUpdatesSinceTheLastCompletedRun() {
    TMTestData data = new TMTestData(testIdWatcher);
    recordCompletedRunAfterExistingCurrentVariants(data);
    tmService.addCurrentTMTextUnitVariant(
        data.addTMTextUnit1.getId(), data.frFR.getId(), "Updated translation");

    assertThat(hasChangesSinceLastCompletedRun(data)).isTrue();
  }

  @Test
  public void detectsSourceVariantUpdatesSinceTheLastCompletedRun() {
    TMTestData data = new TMTestData(testIdWatcher);
    recordCompletedRunAfterExistingCurrentVariants(data);
    tmService.addTMTextUnit(
        data.tm.getId(), data.asset.getId(), "new-source-string", "New source string", null);

    assertThat(hasChangesSinceLastCompletedRun(data)).isTrue();
  }

  @Test
  public void schedulesOnlyTheRepositoryWithATargetAddedAfterItsRunWasQueued() throws Exception {
    Repository changed = repositoryService.createRepository(testIdWatcher.getEntityName("changed"));
    Repository unchanged =
        repositoryService.createRepository(testIdWatcher.getEntityName("unchanged"));
    repositoryService.addRepositoryLocale(changed, "fr-FR");
    List<Long> repositoryIds = List.of(changed.getId(), unchanged.getId());
    ZonedDateTime queuedBeforeAddition = ZonedDateTime.now().minusHours(1);
    ZonedDateTime startedAfterAddition = ZonedDateTime.now().plusMinutes(1);
    for (Repository repository : List.of(changed, unchanged)) {
      AiTranslateRun run = recordCompletedRun(repository, startedAfterAddition);
      run.setCreatedDate(queuedBeforeAddition);
      aiTranslateRunRepository.saveAndFlush(run);
    }

    var configService = mock(AiTranslateAutomationConfigService.class);
    when(configService.automationModes(any(), any()))
        .thenReturn(
            id ->
                new AiTranslateAutomationConfigService.Modes(
                    AiTranslateDefaults.TRANSLATE_TYPE, "USAGES"));
    when(configService.getConfig())
        .thenReturn(
            new AiTranslateAutomationConfigService.Config(
                true,
                repositoryIds,
                List.of(),
                10,
                null,
                Map.of(),
                Map.of(),
                AiTranslateDefaults.TRANSLATE_TYPE,
                "USAGES",
                null,
                null));
    var translateService = mock(AiTranslateService.class);
    when(translateService.aiTranslateAsync(any(), anyString()))
        .thenReturn(new PollableFutureTaskResult<>());
    var scheduler =
        new AiTranslateAutomationSchedulerService(
            configService,
            new AiTranslateConfigurationProperties(),
            translateService,
            aiTranslateRunService,
            repositoryRepository,
            repositoryLocaleRepository,
            tmTextUnitCurrentVariantRepository,
            new SimpleMeterRegistry());

    assertThat(scheduler.scheduleConfiguredRepositories("cron", true).scheduledRepositoryCount())
        .isEqualTo(1);
    assertThat(aiTranslateRunService.getRecentRuns(repositoryIds, 10))
        .filteredOn(run -> "SCHEDULED".equals(run.status()))
        .extracting(AiTranslateRunService.RunSummary::repositoryId)
        .containsExactly(changed.getId());

    AiTranslateRun laterRun = recordCompletedRun(changed, startedAfterAddition.plusMinutes(1));
    laterRun.setCreatedDate(startedAfterAddition);
    aiTranslateRunRepository.saveAndFlush(laterRun);
    assertThat(scheduler.scheduleConfiguredRepositories("cron", true).scheduledRepositoryCount())
        .isZero();
  }

  private boolean hasChangesSinceLastCompletedRun(TMTestData data) {
    ZonedDateTime lastCompletedRunStart =
        aiTranslateRunService
            .getLatestCompletedRunStarts(List.of(data.repository.getId()))
            .get(data.repository.getId());
    if (lastCompletedRunStart == null) {
      return true;
    }

    return tmTextUnitCurrentVariantRepository
        .findFirstChangeSince(data.tm.getId(), lastCompletedRunStart)
        .isPresent();
  }

  private void recordCompletedRunAfterExistingCurrentVariants(TMTestData data) {
    ZonedDateTime startedAt = ZonedDateTime.now().minusSeconds(1);
    jdbcTemplate.update(
        "update tm_text_unit_current_variant set last_modified_date = ? where tm_id = ?",
        Timestamp.from(startedAt.minusSeconds(1).toInstant()),
        data.tm.getId());

    recordCompletedRun(data.repository, startedAt);
  }

  private AiTranslateRun recordCompletedRun(Repository repository, ZonedDateTime startedAt) {
    AiTranslateRun completedRun = new AiTranslateRun();
    completedRun.setTriggerSource(AiTranslateRun.TriggerSource.CRON);
    completedRun.setRepository(repository);
    completedRun.setModel("test-model");
    completedRun.setTranslateType("TRANSLATE");
    completedRun.setRelatedStringsType("NONE");
    completedRun.setSourceTextMaxCountPerLocale(10);
    completedRun.setStatus(AiTranslateRun.Status.COMPLETED);
    completedRun.setStartedAt(startedAt);
    completedRun.setFinishedAt(startedAt.plusNanos(1));
    return aiTranslateRunRepository.saveAndFlush(completedRun);
  }
}
