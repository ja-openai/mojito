package com.box.l10n.mojito.service.review;

import com.box.l10n.mojito.service.team.TeamSlackNotificationService;
import com.box.l10n.mojito.slack.SlackClientException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Durable, at-least-once delivery. A process failure releases a claim when its lease expires. */
@Component
@Profile("!disablescheduling")
public class ReviewProjectNotificationOutboxWorker {
  private static final Logger logger =
      LoggerFactory.getLogger(ReviewProjectNotificationOutboxWorker.class);
  private final ReviewProjectNotificationOutboxService outbox;
  private final TeamSlackNotificationService notifications;

  public ReviewProjectNotificationOutboxWorker(
      ReviewProjectNotificationOutboxService outbox, TeamSlackNotificationService notifications) {
    this.outbox = outbox;
    this.notifications = notifications;
  }

  @Scheduled(
      initialDelayString = "${l10n.review-project.notifications.outbox.initial-delay-ms:30000}",
      fixedDelayString = "${l10n.review-project.notifications.outbox.poll-delay-ms:5000}")
  @Transactional(propagation = Propagation.NOT_SUPPORTED)
  public void deliverReady() {
    for (Long id : outbox.ready()) {
      String token = UUID.randomUUID().toString();
      if (!outbox.claim(id, token)) continue;
      try {
        var delivery = outbox.prepare(id, token);
        if (delivery == null) continue;
        notifications.sendPreparedReviewProjectCreateRequestNotification(delivery.notification());
        outbox.complete(id, token);
      } catch (SlackClientException | RuntimeException failure) {
        outbox.retry(
            id,
            token,
            failure instanceof RuntimeException runtime
                ? runtime
                : new IllegalStateException("Review notification delivery failed", failure));
        logger.warn(
            "Review notification {} will be retried ({})", id, failure.getClass().getSimpleName());
      }
    }
  }
}
