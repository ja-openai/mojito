package com.box.l10n.mojito.service.configuration;

import com.box.l10n.mojito.entity.ConfigurationHistory;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

/** Intentionally exposes insertion and reading, with no history update or delete operations. */
@RepositoryRestResource(exported = false)
public interface ConfigurationHistoryRepository extends Repository<ConfigurationHistory, Long> {
  ConfigurationHistory save(ConfigurationHistory history);

  @Query(
      """
      select h from ConfigurationHistory h
      where h.scope = :scope
        and ((:repositoryId is null and h.repositoryId is null) or h.repositoryId = :repositoryId)
        and (:beforeId is null or h.id < :beforeId)
      order by h.id desc
      """)
  List<ConfigurationHistory> findPage(
      @Param("scope") String scope,
      @Param("repositoryId") Long repositoryId,
      @Param("beforeId") Long beforeId,
      Pageable pageable);
}
