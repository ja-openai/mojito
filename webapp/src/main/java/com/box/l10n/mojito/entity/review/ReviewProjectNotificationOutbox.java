package com.box.l10n.mojito.entity.review;

import com.box.l10n.mojito.entity.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

/** Durable notification intent committed with a review request. */
@Entity
@Table(name = "review_project_notification_outbox")
public class ReviewProjectNotificationOutbox extends BaseEntity {
  @Column(name = "request_id", nullable = false, unique = true, updatable = false)
  private Long requestId;

  @Column(name = "available_at", nullable = false)
  private ZonedDateTime availableAt;

  @Column(name = "lease_token", length = 36)
  private String leaseToken;

  @Column(nullable = false)
  private int attempts;

  @Column(name = "sent_date")
  private ZonedDateTime sentDate;

  @Column(name = "last_error", length = 128)
  private String lastError;

  protected ReviewProjectNotificationOutbox() {}

  public ReviewProjectNotificationOutbox(Long requestId) {
    this.requestId = requestId;
    this.availableAt = ZonedDateTime.now(ZoneOffset.UTC);
  }

  public Long getRequestId() {
    return requestId;
  }

  public ZonedDateTime getAvailableAt() {
    return availableAt;
  }

  public String getLeaseToken() {
    return leaseToken;
  }

  public int getAttempts() {
    return attempts;
  }

  public ZonedDateTime getSentDate() {
    return sentDate;
  }
}
