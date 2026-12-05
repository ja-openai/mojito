package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface RepositoryAiTranslateRecommendationRepository
    extends JpaRepository<RepositoryAiTranslateRecommendation, Long> {

  @Query(
      """
      select r.id from Repository r
      left join RepositoryAiTranslateRecommendation p on p.repositoryId = r.id
      where r.hidden = false and r.deleted = false
        and (p.mode in (AUTO, AUTO_WITH_HINT)
          or (:includeInherited = true and (p.mode = INHERIT or p.repositoryId is null)))
      order by r.id
      """)
  List<Long> findDailyRepositoryIds(@Param("includeInherited") boolean includeInherited);
}
