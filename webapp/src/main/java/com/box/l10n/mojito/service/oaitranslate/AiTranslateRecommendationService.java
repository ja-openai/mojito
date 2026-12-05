package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Status;
import com.box.l10n.mojito.service.oaitranslate.RepositoryAiTranslationClassifier.Recommendation;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AiTranslateRecommendationService {
  private static final Logger logger =
      LoggerFactory.getLogger(AiTranslateRecommendationService.class);
  private final RepositoryAiTranslationClassifier repositoryAiTranslationClassifier;
  private final TransactionTemplate transactionTemplate;
  private final AiTranslateAutomationConfigRepository aiTranslateAutomationConfigRepository;
  private final RepositoryAiTranslateRecommendationRepository
      repositoryAiTranslateRecommendationRepository;

  public AiTranslateRecommendationService(
      AiTranslateAutomationConfigRepository aiTranslateAutomationConfigRepository,
      RepositoryAiTranslateRecommendationRepository repositoryAiTranslateRecommendationRepository,
      RepositoryAiTranslationClassifier repositoryAiTranslationClassifier,
      TransactionTemplate transactionTemplate) {
    this.repositoryAiTranslationClassifier = repositoryAiTranslationClassifier;
    this.transactionTemplate = transactionTemplate;
    this.aiTranslateAutomationConfigRepository = aiTranslateAutomationConfigRepository;
    this.repositoryAiTranslateRecommendationRepository =
        repositoryAiTranslateRecommendationRepository;
  }

  public boolean recommendationsEnabled() {
    return aiTranslateAutomationConfigRepository
        .findFirstByOrderByIdAsc()
        .isRecommendationsEnabled();
  }

  public Set<Long> findManualRepositoryIds() {
    return repositoryAiTranslateRecommendationRepository.findRepositoryIdsByMode(Mode.MANUAL);
  }

  public RepositoryAiTranslateRecommendation assessOnFirstUse(long repositoryId) {
    var current = find(repositoryId);
    if (hasDecision(current)) {
      return current;
    }

    try {
      // Blob reads and classification happen outside the transaction that saves the result.
      var assessment = repositoryAiTranslationClassifier.classify(repositoryId);
      if (assessment.hasSufficientEvidence()) {
        return transactionTemplate.execute(
            transaction -> {
              var latest = find(repositoryId);
              if (hasDecision(latest)) {
                return latest;
              }
              var row =
                  latest == null ? new RepositoryAiTranslateRecommendation(repositoryId) : latest;
              record(row, assessment.recommendation());
              return repositoryAiTranslateRecommendationRepository.save(row);
            });
      }
    } catch (RuntimeException failure) {
      var saved = find(repositoryId);
      if (!hasDecision(saved)) {
        logger.warn(
            "First translation mode check failed for repository {}; using its configured defaults",
            repositoryId,
            failure);
      }
      return saved;
    }
    return find(repositoryId);
  }

  private RepositoryAiTranslateRecommendation find(long repositoryId) {
    return repositoryAiTranslateRecommendationRepository.findById(repositoryId).orElse(null);
  }

  private boolean hasDecision(RepositoryAiTranslateRecommendation row) {
    return row != null && (row.getMode() == Mode.MANUAL || row.getStatus() != null);
  }

  @Transactional
  public boolean saveRecommendation(
      long repositoryId, AiTranslateType prompt, AiTranslateRelatedStringsProvider.Type context) {
    return saveDailyResult(repositoryId, Optional.of(new Recommendation(prompt, context)));
  }

  @Transactional
  public boolean saveInconclusive(long repositoryId) {
    return saveDailyResult(repositoryId, Optional.empty());
  }

  private boolean saveDailyResult(long repositoryId, Optional<Recommendation> recommendation) {
    if (!recommendationsEnabled()) {
      return false;
    }
    var row =
        repositoryAiTranslateRecommendationRepository
            .findById(repositoryId)
            .orElseGet(() -> new RepositoryAiTranslateRecommendation(repositoryId));
    if (row.getMode() == Mode.MANUAL || !record(row, recommendation)) {
      return false;
    }
    repositoryAiTranslateRecommendationRepository.save(row);
    return true;
  }

  private boolean record(
      RepositoryAiTranslateRecommendation row, Optional<Recommendation> recommendation) {
    if (recommendation.isEmpty()) {
      if (row.getStatus() == Status.INCONCLUSIVE) {
        return false;
      }
      row.recordInconclusive();
    } else {
      var pair = recommendation.get();
      String prompt = pair.translateType().name();
      String context = pair.relatedStringsType().name();
      if (row.getStatus() == Status.CONFIDENT
          && prompt.equals(row.getTranslateType())
          && context.equals(row.getRelatedStringsType())) {
        return false;
      }
      row.setRecommendation(prompt, context);
    }
    return true;
  }
}
