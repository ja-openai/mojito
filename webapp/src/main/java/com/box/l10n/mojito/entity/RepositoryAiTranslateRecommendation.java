package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.envers.Audited;

@Entity
@Audited
@Table(name = "repository_ai_translate_recommendation")
public class RepositoryAiTranslateRecommendation {
  @Id
  @Column(name = "repository_id")
  private Long repositoryId;

  @Version private Long version;

  public enum Mode {
    INHERIT,
    AUTO,
    AUTO_WITH_HINT,
    MANUAL;

    public boolean hasConfiguredPair() {
      return this == AUTO_WITH_HINT || this == MANUAL;
    }
  }

  public enum Status {
    CONFIDENT,
    INCONCLUSIVE
  }

  @Enumerated(EnumType.STRING)
  @Column(name = "recommendation_mode", length = 32, nullable = false)
  private Mode mode = Mode.INHERIT;

  @Column(name = "configured_translate_type", length = 64)
  private String configuredTranslateType;

  @Column(name = "configured_related_strings_type", length = 64)
  private String configuredRelatedStringsType;

  @Enumerated(EnumType.STRING)
  @Column(name = "recommendation_status", length = 32)
  private Status status;

  @Column(name = "translate_type", length = 64)
  private String translateType;

  @Column(name = "related_strings_type", length = 64)
  private String relatedStringsType;

  protected RepositoryAiTranslateRecommendation() {}

  public RepositoryAiTranslateRecommendation(long repositoryId) {
    this.repositoryId = repositoryId;
  }

  public Long getRepositoryId() {
    return repositoryId;
  }

  public static Mode effectiveMode(RepositoryAiTranslateRecommendation row, Mode globalMode) {
    return row == null || row.getMode() == Mode.INHERIT ? globalMode : row.getMode();
  }

  public Mode getMode() {
    return mode;
  }

  public String getConfiguredTranslateType() {
    return configuredTranslateType;
  }

  public String getConfiguredRelatedStringsType() {
    return configuredRelatedStringsType;
  }

  public void configure(Mode mode, String translateType, String relatedStringsType) {
    this.mode = mode;
    this.configuredTranslateType = translateType;
    this.configuredRelatedStringsType = relatedStringsType;
  }

  public Status getStatus() {
    return status;
  }

  public void recordInconclusive() {
    status = Status.INCONCLUSIVE;
  }

  public String getTranslateType() {
    return translateType;
  }

  public String getRelatedStringsType() {
    return relatedStringsType;
  }

  public void setRecommendation(String translateType, String relatedStringsType) {
    status = Status.CONFIDENT;
    this.translateType = translateType;
    this.relatedStringsType = relatedStringsType;
  }
}
