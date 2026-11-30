package com.box.l10n.mojito.service.review;

import com.box.l10n.mojito.entity.review.ReviewProjectNotificationOutbox;
import com.box.l10n.mojito.service.team.TeamSlackNotificationService;
import com.box.l10n.mojito.service.team.TeamSlackNotificationService.PreparedReviewNotification;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Objects;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Short database transactions only. Remote delivery is owned by the worker outside these calls. */
@Service
public class ReviewProjectNotificationOutboxService {
  private final ReviewProjectNotificationOutboxRepository outbox;
  private final ReviewProjectRequestRepository requests;
  private final ReviewProjectRepository projects;
  private final TeamSlackNotificationService notifications;

  public ReviewProjectNotificationOutboxService(
      ReviewProjectNotificationOutboxRepository outbox,
      ReviewProjectRequestRepository requests,
      ReviewProjectRepository projects,
      TeamSlackNotificationService notifications) {
    this.outbox = outbox;
    this.requests = requests;
    this.projects = projects;
    this.notifications = notifications;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public void enqueue(Long requestId) {
    outbox.save(new ReviewProjectNotificationOutbox(requestId));
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
  public List<Long> ready() {
    return outbox.findReady(now(), PageRequest.of(0, 20));
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public boolean claim(Long id, String token) {
    var now = now();
    return outbox.claim(id, token, now, now.plusMinutes(5)) == 1;
  }

  public record Delivery(PreparedReviewNotification notification) {}

  @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true)
  public Delivery prepare(Long id, String token) {
    var row = outbox.findById(id).orElse(null);
    if (row == null
        || row.getSentDate() != null
        || !Objects.equals(token, row.getLeaseToken())
        || !row.getAvailableAt().isAfter(now())) return null;
    var request = requests.findById(row.getRequestId()).orElseThrow();
    return new Delivery(
        notifications.prepareReviewProjectCreateRequestNotification(
            request, projects.findByRequestIdWithAssignment(request.getId())));
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void complete(Long id, String token) {
    outbox.complete(id, token, now());
  }

  @Transactional(propagation = Propagation.REQUIRES_NEW)
  public void retry(Long id, String token, RuntimeException failure) {
    int attempts = outbox.findById(id).map(ReviewProjectNotificationOutbox::getAttempts).orElse(1);
    long delay = Math.min(3600, 30L << Math.min(7, Math.max(0, attempts - 1)));
    String error = failure.getClass().getSimpleName();
    outbox.retry(
        id, token, now().plusSeconds(delay), error.substring(0, Math.min(128, error.length())));
  }

  private static ZonedDateTime now() {
    return ZonedDateTime.now(ZoneOffset.UTC);
  }
}
