package com.box.l10n.mojito.service.review;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.review.ReviewProjectNotificationOutbox;
import com.box.l10n.mojito.entity.review.ReviewProjectRequest;
import com.box.l10n.mojito.service.team.TeamService;
import com.box.l10n.mojito.service.team.TeamSlackNotificationService;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReceiptRepository;
import com.box.l10n.mojito.slack.SlackClientException;
import com.box.l10n.mojito.test.LocalMySqlTestDatabase;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real migration/JPA checks: rolled-back projects cannot leave deliverable notifications. */
public class ReviewProjectNotificationOutboxTest {
  private LocalContainerEntityManagerFactoryBean factory;
  private LocalMySqlTestDatabase mysql;
  private JdbcTemplate jdbc;
  private TransactionTemplate transaction;
  private ReviewProjectNotificationOutboxRepository outbox;
  private SourceChangeReceiptRepository receipts;
  private JpaTransactionManager transactions;
  private ThreadBoundTransactionAdvice transactionAdvice;
  private final ReviewProjectRequestRepository requests =
      mock(ReviewProjectRequestRepository.class);
  private final ReviewProjectRepository projects = mock(ReviewProjectRepository.class);
  private final TeamSlackNotificationService notifications =
      mock(TeamSlackNotificationService.class);
  private ReviewProjectNotificationOutboxService service;
  private ReviewProjectNotificationOutboxWorker worker;
  private final TeamSlackNotificationService.PreparedReviewNotification message =
      new TeamSlackNotificationService.PreparedReviewNotification(
          10L,
          new TeamService.TeamSlackSettings(true, "example-client", "example-channel"),
          "Review",
          "Details");

  @Before
  public void setup() {
    mysql = LocalMySqlTestDatabase.openIfEnabled();
    var datasource =
        mysql != null
            ? mysql.dataSource()
            : new DriverManagerDataSource(
                "jdbc:hsqldb:mem:review-outbox-" + UUID.randomUUID() + ";sql.syntax_mys=true",
                "sa",
                "");
    jdbc = new JdbcTemplate(datasource);
    jdbc.execute("create table review_project_request (id bigint primary key)");
    jdbc.execute(
        "create table synthetic_project (id bigint primary key, request_id bigint not null)");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V138__Source_Change_Receipts.sql"),
            new ClassPathResource("db/migration/V140__Review_Project_Notification_Outbox.sql"))
        .execute(datasource);
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(datasource);
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setManagedTypes(
        PersistenceManagedTypes.of(
            SourceChangeReceipt.class.getName(), ReviewProjectNotificationOutbox.class.getName()));
    factory.setJpaPropertyMap(
        Map.of(
            "hibernate.hbm2ddl.auto",
            "none",
            "hibernate.timezone.default_storage",
            "NORMALIZE",
            "hibernate.jdbc.time_zone",
            "UTC"));
    factory.afterPropertiesSet();
    transactions = new JpaTransactionManager(factory.getObject());
    transaction = new TransactionTemplate(transactions);
    transactionAdvice = new ThreadBoundTransactionAdvice(transactions);
    var repositories =
        new JpaRepositoryFactory(
            SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()));
    outbox = repositories.getRepository(ReviewProjectNotificationOutboxRepository.class);
    receipts = repositories.getRepository(SourceChangeReceiptRepository.class);
    service = new ReviewProjectNotificationOutboxService(outbox, requests, projects, notifications);
    worker = new ReviewProjectNotificationOutboxWorker(service, notifications);
    when(requests.findById(anyLong()))
        .thenAnswer(
            invocation -> {
              var request = new ReviewProjectRequest();
              request.setId(invocation.getArgument(0));
              return Optional.of(request);
            });
    when(notifications.prepareReviewProjectCreateRequestNotification(any(), anyList()))
        .thenReturn(message);
  }

  @After
  public void cleanup() {
    if (transactionAdvice != null) transactionAdvice.close();
    if (factory != null) factory.destroy();
    if (mysql != null) mysql.close();
    else if (jdbc != null) jdbc.execute("shutdown");
  }

  private void create(long requestId) {
    createRequest(requestId);
    receipts.saveAndFlush(
        new SourceChangeReceipt(
            "a8d15e34-0882-4dc9-af0e-c84170eafbd8",
            "review:fr",
            "a".repeat(64),
            "{\"status\":\"CREATED\"}",
            7L));
  }

  private void createRequest(long requestId) {
    jdbc.update("insert into review_project_request values (?)", requestId);
    jdbc.update("insert into synthetic_project values (?, ?)", requestId + 100, requestId);
    service.enqueue(requestId);
  }

  @Test
  public void projectsReceiptAndNotificationRollbackTogetherAndDuplicateCannotLeaveAnotherEvent() {
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      create(1L);
                      throw new IllegalStateException("synthetic failure after intent");
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertCounts(0);
    transaction.executeWithoutResult(status -> create(2L));
    assertCounts(1);
    assertThatThrownBy(() -> transaction.executeWithoutResult(status -> create(3L)))
        .isInstanceOf(RuntimeException.class);
    assertCounts(1);
    java.util.List<Long> ready =
        transaction.execute(
            status ->
                outbox.findReady(
                    ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(1), PageRequest.of(0, 20)));
    assertThat(ready).hasSize(1);
  }

  @Test
  public void onlyOneClaimWinsAndExpiredClaimsCannotCompleteOrRescheduleTheNewOwner() {
    transaction.executeWithoutResult(status -> create(4L));
    Long id = jdbc.queryForObject("select id from review_project_notification_outbox", Long.class);
    var now = ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(1);
    transaction.executeWithoutResult(
        status -> {
          assertThat(outbox.claim(id, "first", now, now.plusMinutes(5))).isEqualTo(1);
          assertThat(outbox.claim(id, "second", now, now.plusMinutes(5))).isZero();
        });
    transaction.executeWithoutResult(
        status -> {
          assertThat(outbox.claim(id, "second", now.plusMinutes(6), now.plusMinutes(11)))
              .isEqualTo(1);
          assertThat(outbox.complete(id, "first", now)).isZero();
          assertThat(outbox.retry(id, "first", now, "stale worker")).isZero();
          assertThat(outbox.retry(id, "second", now.plusMinutes(7), "temporary failure"))
              .isEqualTo(1);
        });
    transaction.executeWithoutResult(
        status -> {
          assertThat(outbox.findReady(now.plusMinutes(6), PageRequest.of(0, 20))).isEmpty();
          assertThat(outbox.claim(id, "third", now.plusMinutes(8), now.plusMinutes(13)))
              .isEqualTo(1);
          assertThat(outbox.complete(id, "third", now.plusMinutes(8))).isEqualTo(1);
          assertThat(outbox.findReady(now.plusDays(1), PageRequest.of(0, 20))).isEmpty();
        });
  }

  @Test
  public void requestNotificationCommitsWithProjectsAndDeliverySuspendsTheCallerTransaction()
      throws Exception {
    transaction.executeWithoutResult(
        status -> {
          createRequest(10L);
          verifyNoInteractions(notifications);
        });
    assertThat(service.ready()).hasSize(1);
    doAnswer(
            invocation -> {
              assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
              assertThat(
                      jdbc.queryForObject("select count(*) from synthetic_project", Integer.class))
                  .isEqualTo(1);
              return null;
            })
        .when(notifications)
        .sendPreparedReviewProjectCreateRequestNotification(message);

    transaction.executeWithoutResult(
        status -> {
          assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
          worker.deliverReady();
          assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
        });

    verify(notifications).sendPreparedReviewProjectCreateRequestNotification(message);
    assertThat(service.ready()).isEmpty();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from review_project_notification_outbox where sent_date is not null",
                Integer.class))
        .isEqualTo(1);
  }

  @Test
  public void rolledBackNormalRequestNeverDeliversAndCannotEnqueueOutsideATransaction() {
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      createRequest(10L);
                      throw new IllegalStateException("synthetic rollback");
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertCounts(0);
    worker.deliverReady();
    verifyNoInteractions(notifications);
    assertThatThrownBy(() -> service.enqueue(10L))
        .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
  }

  @Test
  public void failedDeliveryRemainsDurableAndSucceedsOnALaterAttempt() throws Exception {
    transaction.executeWithoutResult(status -> createRequest(10L));
    doThrow(new SlackClientException("synthetic transport failure"))
        .doNothing()
        .when(notifications)
        .sendPreparedReviewProjectCreateRequestNotification(message);
    worker.deliverReady();

    assertThat(service.ready()).isEmpty();
    assertThat(
            jdbc.queryForObject(
                "select count(*) from review_project_notification_outbox where sent_date is null"
                    + " and lease_token is null and last_error = 'IllegalStateException' and attempts = 1",
                Integer.class))
        .isEqualTo(1);
    jdbc.update(
        "update review_project_notification_outbox set available_at = ?",
        java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(1)));

    worker.deliverReady();
    verify(notifications, times(2)).sendPreparedReviewProjectCreateRequestNotification(message);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from review_project_notification_outbox where sent_date is not null"
                    + " and lease_token is null and last_error is null and attempts = 2",
                Integer.class))
        .isEqualTo(1);
  }

  @Test
  public void competingWorkersWithTheSameReadySnapshotDeliverOnlyOnce() throws Exception {
    transaction.executeWithoutResult(status -> createRequest(10L));
    var bothRead = new CyclicBarrier(2);
    var competingService =
        new ReviewProjectNotificationOutboxService(outbox, requests, projects, notifications) {
          @Override
          public List<Long> ready() {
            var ready = super.ready();
            try {
              bothRead.await(10, TimeUnit.SECONDS);
            } catch (Exception failure) {
              throw new IllegalStateException(
                  "Competing worker did not read the ready snapshot", failure);
            }
            return ready;
          }
        };
    var competingWorker =
        new ReviewProjectNotificationOutboxWorker(competingService, notifications);
    var first =
        new FutureTask<Void>(
            () -> {
              competingWorker.deliverReady();
              return null;
            });
    var second =
        new FutureTask<Void>(
            () -> {
              competingWorker.deliverReady();
              return null;
            });
    var firstThread = new Thread(first, "outbox-first");
    var secondThread = new Thread(second, "outbox-second");
    transactionAdvice.close();
    transactionAdvice =
        new ThreadBoundTransactionAdvice(
            transactions, Set.of(Thread.currentThread(), firstThread, secondThread));
    try {
      firstThread.start();
      secondThread.start();
      first.get(15, TimeUnit.SECONDS);
      second.get(15, TimeUnit.SECONDS);
    } finally {
      first.cancel(true);
      second.cancel(true);
      firstThread.join(1000);
      secondThread.join(1000);
    }
    verify(notifications).sendPreparedReviewProjectCreateRequestNotification(message);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from review_project_notification_outbox where sent_date is not null"
                    + " and attempts = 1",
                Integer.class))
        .isEqualTo(1);
  }

  private void assertCounts(int expected) {
    for (String table :
        java.util.List.of(
            "review_project_request",
            "synthetic_project",
            "source_change_receipt",
            "review_project_notification_outbox")) {
      assertThat(jdbc.queryForObject("select count(*) from " + table, Integer.class))
          .isEqualTo(expected);
    }
  }
}
