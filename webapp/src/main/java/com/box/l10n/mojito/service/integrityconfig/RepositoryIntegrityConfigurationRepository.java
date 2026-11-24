package com.box.l10n.mojito.service.integrityconfig;

import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration;
import com.box.l10n.mojito.entity.RepositoryIntegrityConfiguration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface RepositoryIntegrityConfigurationRepository
    extends JpaRepository<RepositoryIntegrityConfiguration, Long> {
  @Query(
      "select a.configuration from RepositoryIntegrityConfiguration a where a.repositoryId = :repositoryId")
  Optional<IntegrityCheckerConfiguration> findSelectedConfiguration(
      @Param("repositoryId") Long repositoryId);

  @Query(
      "select a from RepositoryIntegrityConfiguration a join fetch a.configuration where a.repositoryId in :repositoryIds")
  List<RepositoryIntegrityConfiguration> findAssignedByRepositoryIdIn(
      @Param("repositoryIds") List<Long> repositoryIds);

  interface Assignment {
    Long getConfigurationId();

    Long getRepositoryId();
  }

  @Query(
      """
      select a.configuration.id as configurationId, a.repositoryId as repositoryId
      from RepositoryIntegrityConfiguration a join Repository r on r.id = a.repositoryId
      where a.configuration.id is not null and r.deleted = false
      and (:configurationId is null or a.configuration.id = :configurationId)
      order by a.repositoryId
      """)
  List<Assignment> findActiveAssignments(@Param("configurationId") Long configurationId);

  boolean existsByRepositoryIdAndConfigurationIsNotNull(Long repositoryId);
}
