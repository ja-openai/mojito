package com.box.l10n.mojito.service.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Team;
import com.box.l10n.mojito.entity.review.ReviewProject;
import com.box.l10n.mojito.entity.review.ReviewProjectRequest;
import com.box.l10n.mojito.rest.WSTestBase;
import com.box.l10n.mojito.service.locale.LocaleRepository;
import com.box.l10n.mojito.service.review.ReviewProjectRepository;
import com.box.l10n.mojito.service.review.ReviewProjectRequestCreated;
import com.box.l10n.mojito.service.review.ReviewProjectRequestRepository;
import com.box.l10n.mojito.service.review.ReviewProjectRequestSlackThreadRepository;
import com.box.l10n.mojito.slack.SlackClient;
import com.box.l10n.mojito.slack.SlackClientException;
import com.box.l10n.mojito.slack.SlackClients;
import com.box.l10n.mojito.slack.request.Message;
import com.box.l10n.mojito.slack.response.ChatPostMessageResponse;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public class ReviewProjectCreationNotificationTransactionTest extends WSTestBase {
  @Autowired private ApplicationEventPublisher events;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private ReviewProjectRequestRepository requests;
  @Autowired private ReviewProjectRepository projects;
  @Autowired private ReviewProjectRequestSlackThreadRepository threads;
  @Autowired private LocaleRepository locales;
  @Autowired private TeamRepository teams;
  @MockitoBean private SlackClients slackClients;

  @Test
  public void outerRollbackSendsNoNotification() {
    Long id =
        new TransactionTemplate(transactions)
            .execute(
                status -> {
                  Long requestId = createRequest();
                  events.publishEvent(new ReviewProjectRequestCreated(requestId));
                  status.setRollbackOnly();
                  return requestId;
                });
    assertThat(requests.findById(id)).isEmpty();
    verifyNoInteractions(slackClients);
  }

  @Test
  public void postsAfterCommitAndStoresThreadBeforeSendingDetails() throws Exception {
    SlackClient client = mock(SlackClient.class);
    AtomicReference<Long> createdId = new AtomicReference<>();
    List<Boolean> activeTransactions = new ArrayList<>();
    List<String> savedThreadsAtReply = new ArrayList<>();
    when(slackClients.getById("example-client")).thenReturn(client);
    when(client.sendInstantMessage(any(Message.class)))
        .thenAnswer(
            call -> {
              activeTransactions.add(TransactionSynchronizationManager.isActualTransactionActive());
              Message message = call.getArgument(0);
              if (message.getThreadTs() != null) {
                var saved = threads.findByReviewProjectRequest_Id(createdId.get()).orElseThrow();
                savedThreadsAtReply.add(saved.getThreadTs());
                throw new SlackClientException("Simulated reply failure");
              }
              var response = new ChatPostMessageResponse();
              response.setTs("100.01");
              return response;
            });

    Long id =
        new TransactionTemplate(transactions)
            .execute(
                status -> {
                  Long requestId = createRequest();
                  createdId.set(requestId);
                  events.publishEvent(new ReviewProjectRequestCreated(requestId));
                  verifyNoInteractions(client);
                  return requestId;
                });
    verify(client, times(2)).sendInstantMessage(any(Message.class));
    assertThat(activeTransactions).containsExactly(false, false);
    assertThat(savedThreadsAtReply).containsExactly("100.01");
    var saved = threads.findByReviewProjectRequest_Id(id).orElseThrow();
    assertThat(saved.getSlackChannelId()).isEqualTo("example-channel");
    assertThat(saved.getThreadTs()).isEqualTo("100.01");
  }

  private Long createRequest() {
    Team team = new Team();
    team.setName("Review team " + UUID.randomUUID());
    team.setSlackNotificationsEnabled(true);
    team.setSlackClientId("example-client");
    team.setSlackChannelId("example-channel");
    teams.save(team);

    ReviewProjectRequest request = new ReviewProjectRequest();
    request.setName("Review labels");
    requests.save(request);
    ReviewProject project = new ReviewProject();
    project.setReviewProjectRequest(request);
    project.setTeam(team);
    project.setLocale(locales.findByBcp47Tag("fr-FR"));
    project.setDueDate(ZonedDateTime.now().plusDays(1));
    projects.save(project);
    return request.getId();
  }
}
