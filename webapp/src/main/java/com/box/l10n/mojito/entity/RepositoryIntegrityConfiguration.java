package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.envers.Audited;

@Entity
@Audited
@Table(name = "repository_integrity_configuration")
public class RepositoryIntegrityConfiguration {
  @Id
  @Column(name = "repository_id")
  private Long repositoryId;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "configuration_id")
  private IntegrityCheckerConfiguration configuration;

  public Long getRepositoryId() {
    return repositoryId;
  }

  public void setRepositoryId(Long repositoryId) {
    this.repositoryId = repositoryId;
  }

  public IntegrityCheckerConfiguration getConfiguration() {
    return configuration;
  }

  public void setConfiguration(IntegrityCheckerConfiguration configuration) {
    this.configuration = configuration;
  }
}
