package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface AiTranslateAutomationConfigRepository
    extends JpaRepository<AiTranslateAutomationConfigEntity, Long> {
  AiTranslateAutomationConfigEntity findFirstByOrderByIdAsc();

  RecommendationPolicy findFirstPolicyByOrderByIdAsc();

  interface RecommendationPolicy {
    boolean isRecommendationsEnabled();

    Mode getDefaultRecommendationMode();
  }
}
