package com.box.l10n.mojito.service.oaitranslate;

import static org.mockito.Mockito.*;

import com.box.l10n.mojito.service.repository.RepositoryRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.Test;

public class DailyTranslationRecommendationJobTest {
  private final DailyTranslationRecommendationJob job = new DailyTranslationRecommendationJob();

  public DailyTranslationRecommendationJobTest() {
    job.aiTranslateRecommendationService = mock(AiTranslateRecommendationService.class);
    job.repositoryAiTranslationClassifier = mock(RepositoryAiTranslationClassifier.class);
    job.repositoryRepository = mock(RepositoryRepository.class);
  }

  @Test
  public void disabledCheckDoesNotReadRepositories() {
    job.execute(null);
    verifyNoInteractions(job.repositoryRepository, job.repositoryAiTranslationClassifier);
  }

  @Test
  public void skipsExcludedAndInconclusiveRepositoriesAndContinuesAfterAFailure() {
    when(job.aiTranslateRecommendationService.recommendationsEnabled()).thenReturn(true);
    when(job.aiTranslateRecommendationService.findManualRepositoryIds()).thenReturn(Set.of(1L));
    when(job.repositoryRepository.findVisibleRepositoryIds())
        .thenReturn(List.of(1L, 2L, 3L, 4L, 5L));
    when(job.repositoryAiTranslationClassifier.classify(2L))
        .thenReturn(new RepositoryAiTranslationClassifier.Assessment(60, Optional.empty()));
    when(job.repositoryAiTranslationClassifier.classify(5L))
        .thenReturn(new RepositoryAiTranslationClassifier.Assessment(1, Optional.empty()));
    when(job.repositoryAiTranslationClassifier.classify(3L))
        .thenThrow(new IllegalStateException("Could not read extraction"));
    var recommendation =
        new RepositoryAiTranslationClassifier.Recommendation(
            AiTranslateType.TARGET_ONLY_NEW, AiTranslateRelatedStringsProvider.Type.ID_PREFIX);
    when(job.repositoryAiTranslationClassifier.classify(4L))
        .thenReturn(
            new RepositoryAiTranslationClassifier.Assessment(32, Optional.of(recommendation)));

    job.execute(null);

    verify(job.aiTranslateRecommendationService).saveInconclusive(2L);
    verify(job.aiTranslateRecommendationService, never()).saveInconclusive(5L);
    verify(job.repositoryAiTranslationClassifier, never()).classify(1L);
    verify(job.aiTranslateRecommendationService)
        .saveRecommendation(
            4L, recommendation.translateType(), recommendation.relatedStringsType());
    verify(job.aiTranslateRecommendationService, times(1))
        .saveRecommendation(anyLong(), any(), any());
  }
}
