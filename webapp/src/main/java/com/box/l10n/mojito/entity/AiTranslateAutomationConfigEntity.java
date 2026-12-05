package com.box.l10n.mojito.entity;

import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.envers.Audited;

@Entity
@DynamicUpdate
@Table(name = "ai_translate_automation_config")
public class AiTranslateAutomationConfigEntity extends AuditableEntity {

  @Column(name = "enabled", nullable = false)
  private boolean enabled;

  @ColumnDefault("false")
  @Column(name = "recommendations_enabled", nullable = false)
  private boolean recommendationsEnabled;

  @Enumerated(EnumType.STRING)
  @ColumnDefault("'AUTO'")
  @Column(name = "default_recommendation_mode", nullable = false, length = 32)
  private Mode defaultRecommendationMode = Mode.AUTO;

  public Mode getDefaultRecommendationMode() {
    return defaultRecommendationMode;
  }

  public void setDefaultRecommendationMode(Mode defaultRecommendationMode) {
    this.defaultRecommendationMode = defaultRecommendationMode;
  }

  public boolean isRecommendationsEnabled() {
    return recommendationsEnabled;
  }

  public void setRecommendationsEnabled(boolean recommendationsEnabled) {
    this.recommendationsEnabled = recommendationsEnabled;
  }

  @Column(name = "repository_ids_json", length = Integer.MAX_VALUE)
  private String repositoryIdsJson;

  @Column(name = "excluded_repository_ids_json", length = Integer.MAX_VALUE)
  private String excludedRepositoryIdsJson;

  @Column(name = "excluded_locale_tags_by_repository_id_json", length = Integer.MAX_VALUE)
  private String excludedLocaleTagsByRepositoryIdJson;

  @Audited
  @Column(name = "related_strings_type_by_repository_id_json", length = Integer.MAX_VALUE)
  private String relatedStringsTypeByRepositoryIdJson;

  @Column(name = "source_text_max_count_per_locale", nullable = false)
  private int sourceTextMaxCountPerLocale = 100;

  @Column(name = "cron_expression", length = 255)
  private String cronExpression;

  @Column(name = "translate_type", length = 64)
  private String translateType;

  @Column(name = "related_strings_type", length = 64, nullable = false)
  private String relatedStringsType = "USAGES";

  public String getRelatedStringsType() {
    return relatedStringsType;
  }

  public void setRelatedStringsType(String relatedStringsType) {
    this.relatedStringsType = relatedStringsType;
  }

  public String getTranslateType() {
    return translateType;
  }

  public void setTranslateType(String translateType) {
    this.translateType = translateType;
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public String getRepositoryIdsJson() {
    return repositoryIdsJson;
  }

  public void setRepositoryIdsJson(String repositoryIdsJson) {
    this.repositoryIdsJson = repositoryIdsJson;
  }

  public String getExcludedRepositoryIdsJson() {
    return excludedRepositoryIdsJson;
  }

  public void setExcludedRepositoryIdsJson(String excludedRepositoryIdsJson) {
    this.excludedRepositoryIdsJson = excludedRepositoryIdsJson;
  }

  public String getExcludedLocaleTagsByRepositoryIdJson() {
    return excludedLocaleTagsByRepositoryIdJson;
  }

  public void setExcludedLocaleTagsByRepositoryIdJson(String excludedLocaleTagsByRepositoryIdJson) {
    this.excludedLocaleTagsByRepositoryIdJson = excludedLocaleTagsByRepositoryIdJson;
  }

  public String getRelatedStringsTypeByRepositoryIdJson() {
    return relatedStringsTypeByRepositoryIdJson;
  }

  public void setRelatedStringsTypeByRepositoryIdJson(String relatedStringsTypeByRepositoryIdJson) {
    this.relatedStringsTypeByRepositoryIdJson = relatedStringsTypeByRepositoryIdJson;
  }

  public int getSourceTextMaxCountPerLocale() {
    return sourceTextMaxCountPerLocale;
  }

  public void setSourceTextMaxCountPerLocale(int sourceTextMaxCountPerLocale) {
    this.sourceTextMaxCountPerLocale = sourceTextMaxCountPerLocale;
  }

  public String getCronExpression() {
    return cronExpression;
  }

  public void setCronExpression(String cronExpression) {
    this.cronExpression = cronExpression;
  }
}
