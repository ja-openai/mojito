package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.ZonedDateTime;
import org.hibernate.annotations.Immutable;

/** An immutable settings change, independent of later repository or user changes. */
@Entity
@Immutable
@Table(
    name = "configuration_history",
    indexes = {
      @Index(name = "I__CONFIG_HISTORY__SCOPE_SUBJECT_ID", columnList = "scope, subject_id, id")
    })
public class ConfigurationHistory extends BaseEntity {
  @Column(nullable = false, length = 32, updatable = false)
  private String scope;

  @Column(name = "subject_id", updatable = false)
  private Long repositoryId;

  @Column(nullable = false, length = 64, updatable = false)
  private String action;

  @Column(name = "before_json", nullable = false, length = Integer.MAX_VALUE, updatable = false)
  private String beforeJson;

  @Column(name = "after_json", nullable = false, length = Integer.MAX_VALUE, updatable = false)
  private String afterJson;

  @Column(name = "created_date", nullable = false, updatable = false)
  private ZonedDateTime createdDate;

  @Column(name = "created_by_user_id", updatable = false)
  private Long createdByUserId;

  @Column(name = "created_by_username", length = 255, updatable = false)
  private String createdByUsername;

  protected ConfigurationHistory() {}

  public ConfigurationHistory(
      String scope,
      Long repositoryId,
      String action,
      String beforeJson,
      String afterJson,
      ZonedDateTime createdDate,
      Long createdByUserId,
      String createdByUsername) {
    this.scope = scope;
    this.repositoryId = repositoryId;
    this.action = action;
    this.beforeJson = beforeJson;
    this.afterJson = afterJson;
    this.createdDate = createdDate;
    this.createdByUserId = createdByUserId;
    this.createdByUsername = createdByUsername;
  }

  public String getScope() {
    return scope;
  }

  public Long getRepositoryId() {
    return repositoryId;
  }

  public String getAction() {
    return action;
  }

  public String getBeforeJson() {
    return beforeJson;
  }

  public String getAfterJson() {
    return afterJson;
  }

  public ZonedDateTime getCreatedDate() {
    return createdDate;
  }

  public Long getCreatedByUserId() {
    return createdByUserId;
  }

  public String getCreatedByUsername() {
    return createdByUsername;
  }
}
