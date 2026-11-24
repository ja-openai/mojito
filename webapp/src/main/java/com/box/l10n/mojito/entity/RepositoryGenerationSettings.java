package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.envers.Audited;
import org.hibernate.type.SqlTypes;

@Entity
@Audited
@Table(name = "repository_generation_settings")
public class RepositoryGenerationSettings {

  @Id
  @Column(name = "repository_id")
  private Long repositoryId;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "excluded_locale_tags_json")
  private List<String> excludedLocaleTags;

  public Long getRepositoryId() {
    return repositoryId;
  }

  public void setRepositoryId(Long repositoryId) {
    this.repositoryId = repositoryId;
  }

  public List<String> getExcludedLocaleTags() {
    return excludedLocaleTags;
  }

  public void setExcludedLocaleTags(List<String> excludedLocaleTags) {
    this.excludedLocaleTags = excludedLocaleTags == null ? null : List.copyOf(excludedLocaleTags);
  }
}
