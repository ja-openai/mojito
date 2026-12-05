package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.service.repository.RepositoryRepository;
import java.util.Set;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.Job;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

@DisallowConcurrentExecution
public class DailyTranslationRecommendationJob implements Job {

  private static final Logger logger =
      LoggerFactory.getLogger(DailyTranslationRecommendationJob.class);

  @Autowired AiTranslateRecommendationService aiTranslateRecommendationService;
  @Autowired RepositoryRepository repositoryRepository;
  @Autowired RepositoryAiTranslationClassifier repositoryAiTranslationClassifier;

  @Override
  public void execute(JobExecutionContext context) {
    if (!aiTranslateRecommendationService.recommendationsEnabled()) {
      return;
    }
    Set<Long> manualRepositories = aiTranslateRecommendationService.findManualRepositoryIds();
    int checked = 0;
    int updated = 0;
    int failed = 0;
    for (long repositoryId : repositoryRepository.findVisibleRepositoryIds()) {
      if (manualRepositories.contains(repositoryId)) {
        continue;
      }
      checked++;
      try {
        var assessment = repositoryAiTranslationClassifier.classify(repositoryId);
        if (!assessment.hasSufficientEvidence()) {
          continue;
        }
        boolean changed =
            assessment
                .recommendation()
                .map(
                    pair ->
                        aiTranslateRecommendationService.saveRecommendation(
                            repositoryId, pair.translateType(), pair.relatedStringsType()))
                .orElseGet(() -> aiTranslateRecommendationService.saveInconclusive(repositoryId));
        if (changed) {
          updated++;
        }
      } catch (RuntimeException exception) {
        failed++;
        logger.warn(
            "Unable to check translation settings for repository {}", repositoryId, exception);
      }
    }
    logger.info(
        "Daily translation settings check: {} repositories checked, {} updated, {} failed",
        checked,
        updated,
        failed);
  }
}
