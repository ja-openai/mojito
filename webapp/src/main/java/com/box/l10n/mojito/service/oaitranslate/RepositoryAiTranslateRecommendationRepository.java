package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface RepositoryAiTranslateRecommendationRepository
    extends JpaRepository<RepositoryAiTranslateRecommendation, Long> {

  @Query("select r.repositoryId from RepositoryAiTranslateRecommendation r where r.mode = :mode")
  Set<Long> findRepositoryIdsByMode(@Param("mode") RepositoryAiTranslateRecommendation.Mode mode);
}
