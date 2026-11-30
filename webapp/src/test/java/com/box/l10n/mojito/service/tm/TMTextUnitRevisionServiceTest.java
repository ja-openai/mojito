package com.box.l10n.mojito.service.tm;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.test.LocalMySqlTestDatabase;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real concurrent transactions and SQL fences; HSQL by default, with opt-in isolated MySQL. */
public class TMTextUnitRevisionServiceTest {
  private LocalMySqlTestDatabase mysql;
  private JdbcTemplate jdbc;
  private DataSourceTransactionManager manager;
  private TMTextUnitRevisionService revisions;
  private final EntityManager entities = mock(EntityManager.class);
  private final HashSet<Thread> threads = new HashSet<>();
  private ThreadPoolExecutor workers;
  private ThreadBoundTransactionAdvice advice;

  @Before
  public void setup() throws Exception {
    mysql = LocalMySqlTestDatabase.openIfEnabled();
    var source =
        mysql != null
            ? mysql.dataSource()
            : new DriverManagerDataSource(
                "jdbc:hsqldb:mem:translation-revisions-" + UUID.randomUUID(), "sa", "");
    jdbc = new JdbcTemplate(source);
    if (mysql == null) jdbc.execute("set database transaction control mvcc");
    jdbc.execute(
        Files.readString(
            Path.of("src/main/resources/db/migration/V139__Translation_Revisions.sql")));
    jdbc.execute(
        "create table saved_target (source_id bigint, locale_id bigint, target varchar(100), policy varchar(30), primary key(source_id, locale_id))");
    jdbc.execute("create table saved_receipt (id bigint primary key)");
    manager = new DataSourceTransactionManager(source);
    revisions = new TMTextUnitRevisionService(jdbc, entities);
    threads.add(Thread.currentThread());
    workers =
        (ThreadPoolExecutor)
            Executors.newFixedThreadPool(
                2,
                task -> {
                  var thread = new Thread(task, "translation-revision-test");
                  threads.add(thread);
                  return thread;
                });
    workers.prestartAllCoreThreads();
    advice = new ThreadBoundTransactionAdvice(manager, threads);
  }

  @After
  public void close() {
    if (workers != null) workers.shutdownNow();
    if (advice != null) advice.close();
    if (mysql != null) mysql.close();
    else if (jdbc != null) jdbc.execute("shutdown");
  }

  @Test
  public void previewReadsRevisionWithoutCreatingRowsOrRegisteringFences() {
    assertThat(revisions.currentRevision(10L, 20L)).isZero();
    assertThat(count("tm_text_unit_revision")).isZero();
    jdbc.update("insert into tm_text_unit_revision values (10, 20, 7)");
    var readOnly = tx();
    readOnly.setReadOnly(true);
    readOnly.executeWithoutResult(
        status -> {
          assertThat(revisions.currentRevision(10L, 20L)).isEqualTo(7L);
          assertThat(revisions.currentRevision(10L, 21L)).isZero();
        });
    assertThat(revision(20)).isEqualTo(7L);
    assertThat(count("tm_text_unit_revision")).isEqualTo(1);
    verifyNoInteractions(entities);
  }

  @Test
  public void repeatedWatchFencesOnceAndNeverCreatesACurrentTranslation() {
    tx().executeWithoutResult(
            status -> {
              assertThat(revisions.watch(10L, 20L)).isTrue();
              assertThat(revisions.watch(10L, 20L)).isFalse();
              assertThat(count("saved_target")).isZero();
              assertThat(revision(20)).isZero();
            });
    assertThat(revision(20)).isEqualTo(1);
    assertThat(count("saved_target")).isZero();
    verify(entities).flush();
  }

  @Test
  public void concurrentDonorChangeRollsBackDestinationAndReceipt() throws Exception {
    jdbc.update("insert into tm_text_unit_revision values (10, 20, 0)");
    jdbc.update("insert into saved_target values (10, 20, 'original', 'NORMAL')");
    var read = new CountDownLatch(1);
    var changed = new CountDownLatch(1);
    var copying =
        workers.submit(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          revisions.watch(10L, 20L);
                          assertThat(target()).isEqualTo("original");
                          read.countDown();
                          await(changed);
                          // The fingerprint must use the registered guard, not a newer DB read.
                          assertThat(revisions.currentRevision(10L, 20L)).isZero();
                          jdbc.update(
                              "insert into saved_target values (11, 20, 'original', 'NORMAL')");
                          jdbc.update("insert into saved_receipt values (1)");
                        }));
    try {
      await(read);
      tx().executeWithoutResult(
              status -> {
                revisions.watch(10L, 20L);
                jdbc.update(
                    "update saved_target set target='edited' where source_id=10 and locale_id=20");
              });
      changed.countDown();
      assertThatThrownBy(() -> copying.get(10, TimeUnit.SECONDS))
          .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
    } finally {
      changed.countDown();
    }
    assertThat(target()).isEqualTo("edited");
    assertThat(count("saved_target")).isEqualTo(1);
    assertThat(count("saved_receipt")).isZero();
    assertThat(revision(20)).isEqualTo(1);
  }

  @Test
  public void concurrentPolicyChangeRejectsPreviouslyMissingTargetWrite() throws Exception {
    jdbc.update("insert into tm_text_unit_revision values (10, 20, 0)");
    var read = new CountDownLatch(1);
    var changed = new CountDownLatch(1);
    var importing =
        workers.submit(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          revisions.watch(10L, 20L);
                          assertThat(count("saved_target")).isZero();
                          read.countDown();
                          await(changed);
                          // Represents a target write after the importer previously saw NORMAL and
                          // no target.
                          jdbc.update(
                              "update saved_target set target='candidate' where source_id=10 and locale_id=20");
                        }));
    try {
      await(read);
      tx().executeWithoutResult(
              status -> {
                revisions.watch(10L, 20L);
                jdbc.update("insert into saved_target values (10, 20, null, 'READ_ONLY')");
              });
      changed.countDown();
      assertThatThrownBy(() -> importing.get(10, TimeUnit.SECONDS))
          .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
    } finally {
      changed.countDown();
    }
    assertThat(target()).isNull();
    assertThat(jdbc.queryForObject("select policy from saved_target", String.class))
        .isEqualTo("READ_ONLY");
  }

  @Test
  public void differentLocalesOfOneSourceProceedWithoutWaitingForEachOther() throws Exception {
    var ready = new CountDownLatch(2);
    var commit = new CountDownLatch(1);
    var first = workers.submit(() -> independentLocale(20, ready, commit));
    var second = workers.submit(() -> independentLocale(21, ready, commit));
    try {
      await(ready);
    } finally {
      commit.countDown();
    }
    first.get(10, TimeUnit.SECONDS);
    second.get(10, TimeUnit.SECONDS);
    assertThat(revision(20)).isEqualTo(1);
    assertThat(revision(21)).isEqualTo(1);
    assertThat(count("saved_target")).isEqualTo(2);
  }

  @Test
  public void uniqueFirstGuardInsertCannotBeBypassedByAnotherTransaction() throws Exception {
    var inserted = new CountDownLatch(1);
    var finish = new CountDownLatch(1);
    var first =
        workers.submit(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          revisions.watch(10L, 20L);
                          inserted.countDown();
                          await(finish);
                          jdbc.update("insert into saved_receipt values (1)");
                        }));
    await(inserted);
    var absentRead = new CountDownLatch(1);
    var returnAbsent = new CountDownLatch(1);
    var observedJdbc = spy(jdbc);
    doAnswer(
            invocation -> {
              Object result = invocation.callRealMethod();
              absentRead.countDown();
              await(returnAbsent);
              return result;
            })
        .when(observedJdbc)
        .queryForList(
            "select revision from tm_text_unit_revision where source_id = ? and locale_id = ?",
            Long.class,
            10L,
            20L);
    var competing = new TMTextUnitRevisionService(observedJdbc, entities);
    var second =
        workers.submit(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          competing.watch(10L, 20L);
                          jdbc.update("insert into saved_receipt values (2)");
                        }));
    try {
      await(absentRead);
      finish.countDown();
      first.get(10, TimeUnit.SECONDS);
    } finally {
      finish.countDown();
      returnAbsent.countDown();
    }
    assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS))
        .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
    assertThat(count("saved_receipt")).isEqualTo(1);
  }

  @Test
  public void revisionSurvivesTargetDeletionAndTransactionRollback() {
    tx().executeWithoutResult(
            status -> {
              revisions.watch(10L, 20L);
              jdbc.update("insert into saved_target values (10, 20, 'saved', 'NORMAL')");
            });
    tx().executeWithoutResult(
            status -> {
              revisions.watch(10L, 20L);
              jdbc.update("delete from saved_target where source_id=10 and locale_id=20");
            });
    assertThat(revision(20)).isEqualTo(2);
    tx().executeWithoutResult(
            status -> {
              revisions.watch(10L, 20L);
              jdbc.update("insert into saved_receipt values (1)");
              status.setRollbackOnly();
            });
    assertThat(count("saved_target")).isZero();
    assertThat(count("saved_receipt")).isZero();
    assertThat(revision(20)).isEqualTo(2);
  }

  @Test
  public void requiresNewSuspendsAndRestoresTheOuterReadSet() {
    tx().executeWithoutResult(
            status -> {
              assertThat(revisions.watch(10L, 20L)).isTrue();
              var nested = tx();
              nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
              nested.executeWithoutResult(inner -> assertThat(revisions.watch(10L, 21L)).isTrue());
              assertThat(revisions.watch(10L, 20L)).isFalse();
            });
    assertThat(revision(20)).isEqualTo(1);
    assertThat(revision(21)).isEqualTo(1);
  }

  @Test
  public void readonlyAndPostFenceAccessAreRejected() {
    var readonly = tx();
    readonly.setReadOnly(true);
    assertThatThrownBy(() -> readonly.executeWithoutResult(status -> revisions.watch(10L, 20L)))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(
            () ->
                tx().executeWithoutResult(
                        status -> {
                          revisions.watch(10L, 20L);
                          TransactionSynchronizationManager.registerSynchronization(
                              new TransactionSynchronization() {
                                @Override
                                public void beforeCommit(boolean readOnly) {
                                  revisions.watch(10L, 21L);
                                }
                              });
                        }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(count("tm_text_unit_revision")).isZero();
  }

  private void independentLocale(long locale, CountDownLatch ready, CountDownLatch commit) {
    tx().executeWithoutResult(
            status -> {
              revisions.watch(10L, locale);
              jdbc.update("insert into saved_target values (10, ?, 'saved', 'NORMAL')", locale);
              ready.countDown();
              await(commit);
            });
  }

  private TransactionTemplate tx() {
    var tx = new TransactionTemplate(manager);
    tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    tx.setTimeout(15);
    return tx;
  }

  private long revision(long locale) {
    return jdbc.queryForObject(
        "select revision from tm_text_unit_revision where source_id=10 and locale_id=?",
        Long.class,
        locale);
  }

  private int count(String table) {
    return jdbc.queryForObject("select count(*) from " + table, Integer.class);
  }

  private String target() {
    return jdbc.queryForObject(
        "select target from saved_target where source_id=10 and locale_id=20", String.class);
  }

  private static void await(CountDownLatch latch) {
    try {
      assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(interrupted);
    }
  }
}
