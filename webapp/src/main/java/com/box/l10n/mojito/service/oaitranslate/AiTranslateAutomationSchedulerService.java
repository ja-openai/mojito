package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.AiTranslateRun;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateService.AiTranslateInput;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository.TargetLocaleAddition;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class AiTranslateAutomationSchedulerService {

  static Logger logger = LoggerFactory.getLogger(AiTranslateAutomationSchedulerService.class);

  private static final String METRIC_PREFIX = "AiTranslateAutomation";
  private static final String UNIQUE_ID_PREFIX = "auto-ai-translate-repository-";

  private final AiTranslateAutomationConfigService aiTranslateAutomationConfigService;
  private final AiTranslateConfigurationProperties aiTranslateConfigurationProperties;
  private final AiTranslateService aiTranslateService;
  private final AiTranslateRunService aiTranslateRunService;
  private final RepositoryRepository repositoryRepository;
  private final RepositoryLocaleRepository repositoryLocaleRepository;
  private final TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository;
  private final MeterRegistry meterRegistry;

  public AiTranslateAutomationSchedulerService(
      AiTranslateAutomationConfigService aiTranslateAutomationConfigService,
      AiTranslateConfigurationProperties aiTranslateConfigurationProperties,
      AiTranslateService aiTranslateService,
      AiTranslateRunService aiTranslateRunService,
      RepositoryRepository repositoryRepository,
      RepositoryLocaleRepository repositoryLocaleRepository,
      TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository,
      MeterRegistry meterRegistry) {
    this.aiTranslateAutomationConfigService = aiTranslateAutomationConfigService;
    this.aiTranslateConfigurationProperties = aiTranslateConfigurationProperties;
    this.aiTranslateService = aiTranslateService;
    this.aiTranslateRunService = aiTranslateRunService;
    this.repositoryRepository = repositoryRepository;
    this.repositoryLocaleRepository = repositoryLocaleRepository;
    this.tmTextUnitCurrentVariantRepository = tmTextUnitCurrentVariantRepository;
    this.meterRegistry = meterRegistry;
  }

  public RunResult scheduleConfiguredRepositories(String triggerSource, boolean requireEnabled) {
    return scheduleConfiguredRepositories(triggerSource, requireEnabled, null);
  }

  public RunResult scheduleConfiguredRepositories(
      String triggerSource, boolean requireEnabled, Long requestedByUserId) {
    incrementCounter("runs", Tags.of("result", "started"));
    try {
      ZonedDateTime configLastModifiedDate =
          aiTranslateAutomationConfigService.getLastModifiedDate();
      var config = aiTranslateAutomationConfigService.getConfig();
      logger.info(
          "AI translate automation run started: source={}, enabled={}, repositoryCount={}, excludedRepositoryCount={}, sourceTextMaxCountPerLocale={}",
          triggerSource,
          config.enabled(),
          config.repositoryIds().size(),
          config.excludedRepositoryIds().size(),
          config.sourceTextMaxCountPerLocale());
      if (requireEnabled && !config.enabled()) {
        logger.info(
            "AI translate automation run skipped: source={}, reason=disabled", triggerSource);
        incrementCounter("runs", Tags.of("result", "skipped_disabled"));
        return new RunResult(0);
      }

      List<Repository> eligibleRepositories =
          repositoryRepository.findByDeletedFalseAndHiddenFalseOrderByNameAsc();
      if (eligibleRepositories.isEmpty()) {
        logger.info(
            "AI translate automation run skipped: source={}, reason=no_eligible_repositories",
            triggerSource);
        incrementCounter("runs", Tags.of("result", "skipped_empty"));
        return new RunResult(0);
      }

      int scheduledRepositoryCount = 0;
      Set<Long> includedRepositoryIds = config.repositoryIds().stream().collect(Collectors.toSet());
      Set<Long> excludedRepositoryIds =
          includedRepositoryIds.isEmpty()
              ? config.excludedRepositoryIds().stream().collect(Collectors.toSet())
              : Set.of();
      List<Repository> candidateRepositories =
          eligibleRepositories.stream()
              .filter(
                  repository ->
                      includedRepositoryIds.isEmpty()
                          || includedRepositoryIds.contains(repository.getId()))
              .filter(repository -> !excludedRepositoryIds.contains(repository.getId()))
              .toList();
      List<Long> candidateRepositoryIds =
          candidateRepositories.stream().map(Repository::getId).toList();
      Map<Long, ZonedDateTime> lastCompletedRunStarts =
          aiTranslateRunService.getLatestCompletedRunStarts(candidateRepositoryIds);
      Map<Long, ZonedDateTime> lastCompletedRunCreatedDates =
          lastCompletedRunStarts.isEmpty()
              ? Map.of()
              : aiTranslateRunService.getLatestCompletedRunCreatedDates(candidateRepositoryIds);
      Set<Long> repositoriesWithNewTargets =
          repositoriesWithNewTargets(lastCompletedRunCreatedDates);
      Set<Long> repositoriesWithRecentChanges =
          candidateRepositories.stream()
              .filter(
                  repository ->
                      repositoriesWithNewTargets.contains(repository.getId())
                          || hasChangesSinceLastRun(
                              repository,
                              lastCompletedRunStarts,
                              lastCompletedRunCreatedDates,
                              configLastModifiedDate))
              .map(Repository::getId)
              .collect(Collectors.toSet());
      var automationModes =
          aiTranslateAutomationConfigService.automationModes(config, repositoriesWithRecentChanges);
      for (Repository repository : eligibleRepositories) {
        if (!includedRepositoryIds.isEmpty()
            && !includedRepositoryIds.contains(repository.getId())) {
          logger.info(
              "AI translate automation repository skipped: source={}, repositoryId={}, repositoryName={}, reason=not_included",
              triggerSource,
              repository.getId(),
              repository.getName());
          incrementCounter("repositories", Tags.of("result", "not_included"));
          continue;
        }

        if (excludedRepositoryIds.contains(repository.getId())) {
          logger.info(
              "AI translate automation repository skipped: source={}, repositoryId={}, repositoryName={}, reason=excluded",
              triggerSource,
              repository.getId(),
              repository.getName());
          incrementCounter("repositories", Tags.of("result", "excluded"));
          continue;
        }

        if (!repositoriesWithRecentChanges.contains(repository.getId())) {
          logger.info(
              "AI translate automation repository skipped: source={}, repositoryId={}, repositoryName={}, reason=no_recent_changes",
              triggerSource,
              repository.getId(),
              repository.getName());
          incrementCounter("repositories", Tags.of("result", "no_recent_changes"));
          continue;
        }

        List<String> targetLocaleTags = null;
        List<String> excludedLocaleTags =
            config.excludedLocaleTagsByRepositoryId().getOrDefault(repository.getId(), List.of());
        if (!excludedLocaleTags.isEmpty()) {
          targetLocaleTags =
              repository.getRepositoryLocales().stream()
                  .filter(repositoryLocale -> repositoryLocale.getParentLocale() != null)
                  .map(repositoryLocale -> repositoryLocale.getLocale().getBcp47Tag())
                  .filter(localeTag -> !excludedLocaleTags.contains(localeTag))
                  .sorted()
                  .toList();
          if (targetLocaleTags.isEmpty()) {
            logger.info(
                "AI translate automation repository skipped: source={}, repositoryId={}, repositoryName={}, reason=all_locales_excluded",
                triggerSource,
                repository.getId(),
                repository.getName());
            incrementCounter("repositories", Tags.of("result", "all_locales_excluded"));
            continue;
          }
        }

        String uniqueId = UNIQUE_ID_PREFIX + repository.getId();
        var modes = automationModes.apply(repository.getId());
        AiTranslateInput aiTranslateInput =
            new AiTranslateInput(
                repository.getName(),
                targetLocaleTags,
                config.sourceTextMaxCountPerLocale(),
                null,
                false,
                null,
                null,
                modes.relatedStringsType(),
                modes.translateType(),
                AiTranslateDefaults.STATUS_FILTER,
                AiTranslateDefaults.IMPORT_STATUS,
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
                null);
        var pollableFuture = aiTranslateService.aiTranslateAsync(aiTranslateInput, uniqueId);
        aiTranslateRunService.createScheduledRun(
            "manual".equalsIgnoreCase(triggerSource)
                ? AiTranslateRun.TriggerSource.MANUAL
                : AiTranslateRun.TriggerSource.CRON,
            repository,
            requestedByUserId,
            pollableFuture.getPollableTask(),
            aiTranslateConfigurationProperties.getModelName(),
            aiTranslateInput.translateType(),
            aiTranslateInput.relatedStringsType(),
            config.sourceTextMaxCountPerLocale());
        logger.info(
            "AI translate automation repository scheduled: source={}, repositoryId={}, repositoryName={}, uniqueId={}",
            triggerSource,
            repository.getId(),
            repository.getName(),
            uniqueId);
        scheduledRepositoryCount++;
        incrementCounter("repositories", Tags.of("result", "scheduled"));
      }

      logger.info(
          "AI translate automation run completed: source={}, scheduledRepositoryCount={}",
          triggerSource,
          scheduledRepositoryCount);
      incrementCounter("runs", Tags.of("result", "completed"));
      return new RunResult(scheduledRepositoryCount);
    } catch (RuntimeException e) {
      logger.error("AI translate automation run failed: source={}", triggerSource, e);
      incrementCounter("runs", Tags.of("result", "failed"));
      throw e;
    }
  }

  private void incrementCounter(String metricSuffix, Tags tags) {
    meterRegistry.counter("%s.%s".formatted(METRIC_PREFIX, metricSuffix), tags).increment();
  }

  private Set<Long> repositoriesWithNewTargets(
      Map<Long, ZonedDateTime> lastCompletedRunCreatedDates) {
    if (lastCompletedRunCreatedDates.isEmpty()) {
      return Set.of();
    }
    return repositoryLocaleRepository
        .findLatestTargetLocaleAdditions(lastCompletedRunCreatedDates.keySet())
        .stream()
        .filter(
            addition ->
                addition.addedAtMillis()
                    >= lastCompletedRunCreatedDates
                        .get(addition.repositoryId())
                        .toInstant()
                        .toEpochMilli())
        .map(TargetLocaleAddition::repositoryId)
        .collect(Collectors.toSet());
  }

  private boolean hasChangesSinceLastRun(
      Repository repository,
      Map<Long, ZonedDateTime> lastCompletedRunStarts,
      Map<Long, ZonedDateTime> lastCompletedRunCreatedDates,
      ZonedDateTime configLastModifiedDate) {
    ZonedDateTime lastCompletedRunStart = lastCompletedRunStarts.get(repository.getId());
    if (lastCompletedRunStart == null) {
      return true;
    }

    // Locale selections are captured when a run is scheduled, before it starts executing.
    // Audit dates have second precision, so equal dates cannot prove the run used this config.
    ZonedDateTime lastCompletedRunCreatedDate =
        lastCompletedRunCreatedDates.get(repository.getId());
    if (configLastModifiedDate != null
        && (lastCompletedRunCreatedDate == null
            || !configLastModifiedDate.isBefore(lastCompletedRunCreatedDate))) {
      return true;
    }

    return tmTextUnitCurrentVariantRepository
        .findFirstChangeSince(repository.getTm().getId(), lastCompletedRunStart)
        .isPresent();
  }

  public record RunResult(int scheduledRepositoryCount) {}
}
