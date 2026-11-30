package com.box.l10n.mojito.service.review;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.service.team.TeamService;
import com.box.l10n.mojito.service.team.TeamSlackNotificationService;
import com.box.l10n.mojito.slack.SlackClientException;
import java.util.List;
import org.junit.Test;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public class ReviewProjectNotificationOutboxWorkerTest {
  private final ReviewProjectNotificationOutboxService outbox =
      mock(ReviewProjectNotificationOutboxService.class);
  private final TeamSlackNotificationService notifications =
      mock(TeamSlackNotificationService.class);
  private final ReviewProjectNotificationOutboxWorker worker =
      new ReviewProjectNotificationOutboxWorker(outbox, notifications);
  private final TeamSlackNotificationService.PreparedReviewNotification message =
      new TeamSlackNotificationService.PreparedReviewNotification(
          10L,
          new TeamService.TeamSlackSettings(true, "example-client", "example-channel"),
          "Review",
          "Details");

  @Test
  public void deliveryOccursAfterClaimAndPreparationAndOnlyThenMarksComplete() throws Exception {
    when(outbox.ready()).thenReturn(List.of(1L, 2L));
    when(outbox.claim(eq(1L), anyString())).thenReturn(true);
    when(outbox.prepare(eq(1L), anyString()))
        .thenReturn(new ReviewProjectNotificationOutboxService.Delivery(message));
    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              return null;
            })
        .when(notifications)
        .sendPreparedReviewProjectCreateRequestNotification(message);
    worker.deliverReady();
    var order = inOrder(outbox, notifications);
    order.verify(outbox).ready();
    order.verify(outbox).claim(eq(1L), anyString());
    order.verify(outbox).prepare(eq(1L), anyString());
    order.verify(notifications).sendPreparedReviewProjectCreateRequestNotification(message);
    order.verify(outbox).complete(eq(1L), anyString());
    verify(outbox, never()).prepare(eq(2L), anyString());
    verify(outbox, never()).retry(anyLong(), anyString(), any());
    assertThat(
            ReviewProjectNotificationOutboxWorker.class
                .getMethod("deliverReady")
                .getAnnotation(Transactional.class)
                .propagation())
        .isEqualTo(Propagation.NOT_SUPPORTED);
  }

  @Test
  public void failedRemoteDeliveryIsRetriedAndNeverMarkedComplete() throws Exception {
    when(outbox.ready()).thenReturn(List.of(1L));
    when(outbox.claim(eq(1L), anyString())).thenReturn(true);
    when(outbox.prepare(eq(1L), anyString()))
        .thenReturn(new ReviewProjectNotificationOutboxService.Delivery(message));
    doThrow(new SlackClientException("synthetic transport failure"))
        .when(notifications)
        .sendPreparedReviewProjectCreateRequestNotification(message);
    worker.deliverReady();
    verify(outbox).retry(eq(1L), anyString(), any(IllegalStateException.class));
    verify(outbox, never()).complete(anyLong(), anyString());
  }

  @Test
  public void lostLeaseDoesNotSendOrComplete() throws Exception {
    when(outbox.ready()).thenReturn(List.of(1L));
    when(outbox.claim(eq(1L), anyString())).thenReturn(true);
    when(outbox.prepare(eq(1L), anyString())).thenReturn(null);
    worker.deliverReady();
    verifyNoInteractions(notifications);
    verify(outbox, never()).complete(anyLong(), anyString());
  }
}
