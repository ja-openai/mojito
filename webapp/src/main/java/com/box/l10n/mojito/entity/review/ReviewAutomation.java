package com.box.l10n.mojito.entity.review;

import com.box.l10n.mojito.entity.AuditableEntity;
import com.box.l10n.mojito.entity.Team;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(
    name = "review_automation",
    indexes = {@Index(name = "UK__REVIEW_AUTOMATION__NAME", columnList = "name", unique = true)})
public class ReviewAutomation extends AuditableEntity {

  public enum ReviewSource {
    CURRENT_TRANSLATIONS,
    INCIDENTS
  }

  public enum IncidentScope {
    ALL,
    REVIEW_FEATURES
  }

  @Enumerated(EnumType.STRING)
  @Column(name = "incident_scope", nullable = false, length = 32)
  private IncidentScope incidentScope = IncidentScope.REVIEW_FEATURES;

  public IncidentScope getIncidentScope() {
    return incidentScope;
  }

  public void setIncidentScope(IncidentScope incidentScope) {
    this.incidentScope = incidentScope;
  }

  @Enumerated(EnumType.STRING)
  @Column(name = "review_source", nullable = false, length = 32)
  private ReviewSource reviewSource = ReviewSource.CURRENT_TRANSLATIONS;

  @Column(name = "incident_review_type", length = 64)
  private String incidentReviewType;

  public ReviewSource getReviewSource() {
    return reviewSource;
  }

  public void setReviewSource(ReviewSource reviewSource) {
    this.reviewSource = reviewSource;
  }

  public String getIncidentReviewType() {
    return incidentReviewType;
  }

  public void setIncidentReviewType(String incidentReviewType) {
    this.incidentReviewType = incidentReviewType;
  }

  public static final int NAME_MAX_LENGTH = 255;
  public static final int CRON_EXPRESSION_MAX_LENGTH = 255;
  public static final int TIME_ZONE_MAX_LENGTH = 100;

  @Column(name = "name", nullable = false, length = NAME_MAX_LENGTH)
  private String name;

  @Column(name = "enabled", nullable = false)
  private Boolean enabled = true;

  @Column(name = "cron_expression", nullable = false, length = CRON_EXPRESSION_MAX_LENGTH)
  private String cronExpression;

  @Column(name = "time_zone", nullable = false, length = TIME_ZONE_MAX_LENGTH)
  private String timeZone;

  @Column(name = "max_word_count_per_project", nullable = false)
  private Integer maxWordCountPerProject;

  @Column(name = "due_date_offset_days", nullable = false)
  private Integer dueDateOffsetDays = 1;

  @Column(name = "assign_translator", nullable = false)
  private Boolean assignTranslator = true;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "excluded_locale_tags_json")
  private List<String> excludedLocaleTags = List.of();

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(
      name = "team_id",
      foreignKey = @jakarta.persistence.ForeignKey(name = "FK__REVIEW_AUTOMATION__TEAM"))
  private Team team;

  @ManyToMany(fetch = FetchType.LAZY)
  @JoinTable(
      name = "review_automation_feature",
      joinColumns =
          @JoinColumn(
              name = "review_automation_id",
              foreignKey =
                  @jakarta.persistence.ForeignKey(
                      name = "FK__REVIEW_AUTOMATION_FEATURE__AUTOMATION")),
      inverseJoinColumns =
          @JoinColumn(
              name = "review_feature_id",
              foreignKey =
                  @jakarta.persistence.ForeignKey(name = "FK__REVIEW_AUTOMATION_FEATURE__FEATURE")),
      uniqueConstraints = {
        @UniqueConstraint(
            name = "UK__REVIEW_AUTOMATION_FEATURE__AUTOMATION_FEATURE",
            columnNames = {"review_automation_id", "review_feature_id"})
      })
  private Set<ReviewFeature> features = new LinkedHashSet<>();

  public String getName() {
    return name;
  }

  public List<String> getExcludedLocaleTags() {
    return excludedLocaleTags == null ? List.of() : excludedLocaleTags;
  }

  public void setExcludedLocaleTags(List<String> excludedLocaleTags) {
    this.excludedLocaleTags =
        excludedLocaleTags == null ? List.of() : List.copyOf(excludedLocaleTags);
  }

  public void setName(String name) {
    this.name = name;
  }

  public Boolean getEnabled() {
    return enabled;
  }

  public void setEnabled(Boolean enabled) {
    this.enabled = enabled;
  }

  public String getCronExpression() {
    return cronExpression;
  }

  public void setCronExpression(String cronExpression) {
    this.cronExpression = cronExpression;
  }

  public String getTimeZone() {
    return timeZone;
  }

  public void setTimeZone(String timeZone) {
    this.timeZone = timeZone;
  }

  public Integer getMaxWordCountPerProject() {
    return maxWordCountPerProject;
  }

  public void setMaxWordCountPerProject(Integer maxWordCountPerProject) {
    this.maxWordCountPerProject = maxWordCountPerProject;
  }

  public Integer getDueDateOffsetDays() {
    return dueDateOffsetDays;
  }

  public void setDueDateOffsetDays(Integer dueDateOffsetDays) {
    this.dueDateOffsetDays = dueDateOffsetDays;
  }

  public Boolean getAssignTranslator() {
    return assignTranslator;
  }

  public void setAssignTranslator(Boolean assignTranslator) {
    this.assignTranslator = assignTranslator;
  }

  public Team getTeam() {
    return team;
  }

  public void setTeam(Team team) {
    this.team = team;
  }

  public Set<ReviewFeature> getFeatures() {
    return features;
  }

  public void setFeatures(Set<ReviewFeature> features) {
    this.features = features;
  }
}
