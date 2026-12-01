package com.box.l10n.mojito.service.agentreview;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.*;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.review.*;
import com.box.l10n.mojito.service.DBUtils;
import com.box.l10n.mojito.service.WordCountService;
import com.box.l10n.mojito.service.review.ReviewFeatureRepository;
import com.box.l10n.mojito.service.review.ReviewProjectService;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.team.TeamService;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeMetadataGuard;
import com.box.l10n.mojito.test.LocalMySqlTestDatabase;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.flywaydb.core.Flyway;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Real batch selection, coordination and rollback, with synthetic project persistence. */
public class IncidentReviewBatchConcurrencyTest {
  private LocalMySqlTestDatabase mysql;
  private LocalContainerEntityManagerFactoryBean factory;
  private JpaTransactionManager manager;
  private JdbcTemplate jdbc;
  private EntityManager em;
  private TMTextUnitRevisionService revisions;
  private IncidentReviewBatchService batches;
  private long french;
  private long german;
  private long incidentId;
  private Runnable duringProjectCreation = () -> {};
  private Runnable afterProjectPersistence = () -> {};

  @Before
  public void setup() {
    mysql = LocalMySqlTestDatabase.openIfEnabled();
    var source =
        mysql != null
            ? mysql.dataSource()
            : new DriverManagerDataSource(
                "jdbc:hsqldb:mem:incident-batch-" + UUID.randomUUID() + ";sql.syntax_mys=true",
                "sa",
                "");
    jdbc = new JdbcTemplate(source);
    if (mysql == null) jdbc.execute("set database transaction control mvcc");
    else
      Flyway.configure()
          .dataSource(source)
          .locations("classpath:db/migration")
          .cleanDisabled(true)
          .load()
          .migrate();
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setPackagesToScan("com.box.l10n.mojito.entity");
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(
        mysql == null
            ? Map.of("hibernate.hbm2ddl.auto", "create-drop")
            : Map.of(
                "hibernate.hbm2ddl.auto", "none",
                "hibernate.physical_naming_strategy",
                    "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy",
                "hibernate.implicit_naming_strategy",
                    "org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy",
                "hibernate.auto_quote_keyword", "true"));
    factory.afterPropertiesSet();
    if (mysql == null)
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V139__Translation_Revisions.sql"))
          .execute(source);
    manager = new JpaTransactionManager(factory.getObject());
    manager.setDataSource(source);
    manager.afterPropertiesSet();
    em = SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
    revisions = new TMTextUnitRevisionService(jdbc, em);
    if (mysql == null)
      jdbc.update("insert into locale (id,bcp47_tag) values (10,'en'),(11,'fr'),(12,'de')");
    long english = locale("en");
    french = locale("fr");
    german = locale("de");
    jdbc.update("insert into tm (id) values (1)");
    jdbc.update("insert into repository_statistic (id) values (1)");
    jdbc.update(
        "insert into repository (id,name,source_locale_id,tm_id,repository_statistic_id,deleted,checksla,hidden,target_locales_override,row_version) values (1,'example-project',?,1,1,false,false,false,false,0)",
        english);
    jdbc.update(
        "insert into asset (id,repository_id,path,deleted,`virtual`,row_version) values (2,1,'messages.json',false,false,0)");
    jdbc.update(
        "insert into tm_text_unit (id,asset_id,tm_id,name,content,row_version) values (3,2,1,'save','Save changes',0)");
    jdbc.update(
        "insert into repository_locale (id,repository_id,locale_id,to_be_fully_translated,row_version) values (4,1,?,false,0)",
        english);
    jdbc.update(
        "insert into repository_locale (id,repository_id,locale_id,parent_locale,to_be_fully_translated,row_version) values (5,1,?,4,true,0)",
        french);
    jdbc.update(
        "insert into tm_text_unit_variant (id,tm_text_unit_id,locale_id,content,status,included_in_localized_file) values (20,3,?,'Enregistrer','APPROVED',true)",
        french);
    jdbc.update(
        "insert into tm_text_unit_current_variant (id,tm_id,asset_id,tm_text_unit_id,locale_id,tm_text_unit_variant_id,update_policy) values (21,1,2,3,?,20,'NORMAL')",
        french);
    jdbc.update(
        "insert into tm_text_unit_revision (source_id,locale_id,revision) values (3,?,0),(3,?,0)",
        french,
        german);
    tx().executeWithoutResult(
            status -> {
              Team team = new Team();
              team.setName("Example reviewers");
              em.persist(team);
              TranslationIncident incident = new TranslationIncident();
              incident.setStatus(TranslationIncidentStatus.OPEN);
              incident.setResolution(TranslationIncidentResolution.PENDING_REVIEW);
              incident.setLookupResolutionStatus("UNIQUE_MATCH");
              incident.setLocaleResolutionStrategy("EXACT");
              incident.setStringId("save");
              incident.setObservedLocale("fr");
              incident.setResolvedLocale("fr");
              incident.setResolvedLocaleId(french);
              incident.setReason("Please assess this translation");
              incident.setRepositoryName("example-project");
              incident.setSelectedTmTextUnitId(3L);
              incident.setSelectedTmTextUnitVariantId(20L);
              incident.setSelectedSource("Save changes");
              incident.setSelectedTarget("Enregistrer");
              incident.setSelectedTranslationStatus("APPROVED");
              incident.setSelectedIncludedInLocalizedFile(true);
              em.persist(incident);
              incidentId = incident.getId();
            });
    var repositories = new JpaRepositoryFactory(em);
    var proposals = repositories.getRepository(AgentReviewProposalRepository.class);
    var users = mock(UserService.class);
    when(users.isCurrentUserAdminOrPm()).thenReturn(true);
    var teams = mock(TeamService.class);
    when(teams.getCurrentUserIdOrThrow()).thenReturn(7L);
    var words = mock(WordCountService.class);
    when(words.getEnglishWordCount(anyString())).thenReturn(2);
    var artifacts = mock(AgentReviewArtifactStore.class);
    when(artifacts.putJson(anyLong(), any())).thenReturn("synthetic-artifact");
    var db = mock(DBUtils.class);
    when(db.isMysql()).thenReturn(mysql != null);
    var projects = mock(ReviewProjectService.class);
    when(projects.createAgentReviewProjects(
            anyLong(),
            anyLong(),
            anyString(),
            anyLong(),
            any(),
            anyInt(),
            anyBoolean(),
            anyList(),
            any(),
            any(),
            any(),
            anyLong()))
        .thenAnswer(
            call -> {
              // The batch has already read and accepted its source/current snapshot. The synthetic
              // persistence keeps project/assignment/outbox rollback observable without remote
              // work.
              duringProjectCreation.run();
              ReviewProjectRequest request = new ReviewProjectRequest();
              request.setName(call.getArgument(2));
              em.persist(request);
              ReviewProject project = new ReviewProject();
              project.setReviewProjectRequest(request);
              project.setLocale(em.getReference(Locale.class, call.getArgument(1, Long.class)));
              project.setAgentReviewRunId(call.getArgument(0));
              project.setDueDate(call.getArgument(4));
              em.persist(project);
              List<ReviewProjectService.AgentReviewCandidate> candidates = call.getArgument(7);
              for (var candidate : candidates) {
                ReviewProjectTextUnit row = new ReviewProjectTextUnit();
                row.setReviewProject(project);
                row.setTmTextUnit(em.getReference(TMTextUnit.class, candidate.tmTextUnitId()));
                if (candidate.baselineVariantId() != null)
                  row.setTmTextUnitVariant(
                      em.getReference(TMTextUnitVariant.class, candidate.baselineVariantId()));
                em.persist(row);
              }
              em.persist(new ReviewProjectNotificationOutbox(request.getId()));
              em.flush();
              afterProjectPersistence.run();
              return List.of(project.getId());
            });
    batches =
        new IncidentReviewBatchService(
            em,
            users,
            teams,
            mock(ReviewFeatureRepository.class),
            projects,
            proposals,
            repositories.getRepository(AgentReviewRunRepository.class),
            artifacts,
            new com.box.l10n.mojito.json.ObjectMapper(),
            words,
            mock(AgentReviewStateService.class),
            repositories.getRepository(IncidentReviewBatchCursorRepository.class),
            db,
            jdbc,
            new IncidentReviewAssignmentService(em, proposals),
            revisions,
            new SourceChangeMetadataGuard(jdbc, em));
  }

  @After
  public void cleanup() {
    if (factory != null) factory.destroy();
    if (mysql != null) mysql.close();
    else if (jdbc != null) jdbc.execute("shutdown");
  }

  @Test
  public void targetEditCommitsWhileBatchBuildsAndRollsBackAllBatchWrites() {
    conflictAfter(() -> writeTarget(french));
    assertThat(current(french).getContent()).isEqualTo("Nouvelle traduction");
  }

  @Test
  public void protectionEditCommitsWhileBatchBuildsAndInvalidatesItsSnapshot() {
    conflictAfter(
        () -> {
          revisions.watch(3L, french);
          em.find(TMTextUnitCurrentVariant.class, 21L)
              .setUpdatePolicy(TranslationUpdatePolicy.PRESERVE);
        });
    assertThat(
            jdbc.queryForObject(
                "select update_policy from tm_text_unit_current_variant where id=21", String.class))
        .isEqualTo("PRESERVE");
  }

  @Test
  public void missingTargetCreationInvalidatesAbsentSnapshot() {
    jdbc.update("delete from tm_text_unit_current_variant where id=21");
    tx().executeWithoutResult(
            status -> {
              var incident = em.find(TranslationIncident.class, incidentId);
              incident.setSelectedTmTextUnitVariantId(null);
              incident.setSelectedTarget(null);
              incident.setSelectedTranslationStatus(null);
              incident.setSelectedIncludedInLocalizedFile(null);
            });
    conflictAfter(() -> writeTarget(french));
    assertThat(current(french).getContent()).isEqualTo("Nouvelle traduction");
  }

  @Test
  public void sourceContextEditInvalidatesMetadataSnapshotWithoutReservingSource() {
    conflictAfter(() -> em.find(TMTextUnit.class, 3L).setComment("New context"), true);
    assertThat(jdbc.queryForObject("select comment from tm_text_unit where id=3", String.class))
        .isEqualTo("New context");
  }

  @Test
  public void unrelatedLocaleEditCommitsBeforeBatchCompletes() {
    afterProjectPersistence = () -> concurrentTransaction(() -> writeTarget(german));
    try (var ignored = new ThreadBoundTransactionAdvice(manager)) {
      assertThat(batches.create(request(), 7L).projectCount()).isEqualTo(1);
    }
    assertThat(current(german).getContent()).isEqualTo("Nouvelle traduction");
    assertThat(count("review_project")).isEqualTo(1);
    assertThat(count("review_project_notification_outbox")).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select resolution_review_project_id from translation_incident where id=?",
                Long.class,
                incidentId))
        .isNotNull();
  }

  @Test
  public void cachedVariantIsRefreshedAfterRevisionCapture() {
    EntityManager session = factory.getObject().createEntityManager();
    TransactionSynchronizationManager.bindResource(
        factory.getObject(), new EntityManagerHolder(session));
    try (var ignored = new ThreadBoundTransactionAdvice(manager)) {
      tx().executeWithoutResult(
              status -> {
                em.find(TMTextUnitCurrentVariant.class, 21L).getTmTextUnitVariant().getContent();
              });
      concurrentTransaction(
          () -> {
            revisions.watch(3L, french);
            em.find(TMTextUnitVariant.class, 20L).setStatus(TMTextUnitVariant.Status.REVIEW_NEEDED);
          });
      var result = batches.create(request(), 7L);
      assertThat(result.projectCount()).isZero();
      assertThat(result.skipped())
          .extracting(IncidentReviewBatchService.Skipped::reason)
          .containsExactly("Current string changed since the incident");
      assertThat(count("review_project")).isZero();
    } finally {
      TransactionSynchronizationManager.unbindResource(factory.getObject());
      session.close();
    }
  }

  @Test
  public void concurrentSameScopeBatchesCommitOneAssignmentAndConsistentCursor() throws Exception {
    // This fixture uses HSQL MVCC for nonblocking translation races. Its SELECT FOR UPDATE does
    // not reserve the team/cursor row; test the retained cursor protocol against real MySQL.
    // IncidentReviewBatchDbTest also covers same/overlapping scopes in the normal Spring setup.
    Assume.assumeTrue("Cursor locking requires MySQL in this MVCC fixture", mysql != null);
    CountDownLatch creating = new CountDownLatch(1), release = new CountDownLatch(1);
    duringProjectCreation =
        () -> {
          creating.countDown();
          await(release);
        };
    FutureTask<IncidentReviewBatchService.Result> first =
        new FutureTask<>(() -> batches.create(request(), 7L));
    FutureTask<IncidentReviewBatchService.Result> second =
        new FutureTask<>(() -> batches.create(request(), 7L));
    Thread one = new Thread(first, "batch-one"), two = new Thread(second, "batch-two");
    try (var ignored =
        new ThreadBoundTransactionAdvice(manager, Set.of(Thread.currentThread(), one, two))) {
      try {
        one.start();
        assertThat(creating.await(10, TimeUnit.SECONDS)).isTrue();
        two.start();
        release.countDown();
        assertThat(
                first.get(20, TimeUnit.SECONDS).projectCount()
                    + second.get(20, TimeUnit.SECONDS).projectCount())
            .isEqualTo(1);
      } finally {
        release.countDown();
        stop(one);
        stop(two);
      }
    }
    assertThat(count("review_project")).isEqualTo(1);
    assertThat(count("agent_review_proposal")).isEqualTo(1);
    assertThat(count("incident_review_batch_cursor")).isEqualTo(1);
    assertThat(
            jdbc.queryForObject(
                "select last_scanned_incident_id from incident_review_batch_cursor", Long.class))
        .isZero();
    assertThat(
            jdbc.queryForObject(
                "select sweep_upper_bound_id from incident_review_batch_cursor", Long.class))
        .isZero();
  }

  private void conflictAfter(Runnable change) {
    conflictAfter(change, false);
  }

  private void conflictAfter(Runnable change, boolean beforePersistence) {
    if (beforePersistence) duringProjectCreation = () -> concurrentTransaction(change);
    else afterProjectPersistence = () -> concurrentTransaction(change);
    try (var ignored = new ThreadBoundTransactionAdvice(manager)) {
      assertThatThrownBy(() -> batches.create(request(), 7L))
          .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }
    for (String table :
        List.of(
            "review_project",
            "review_project_request",
            "review_project_text_unit",
            "review_project_notification_outbox",
            "agent_review_run",
            "agent_review_proposal",
            "incident_review_batch_cursor")) assertThat(count(table)).as(table).isZero();
    tx().executeWithoutResult(
            status -> {
              var incident = em.find(TranslationIncident.class, incidentId);
              assertThat(incident.getReviewFindingId()).isNull();
              assertThat(incident.getReviewRunId()).isNull();
              assertThat(incident.getResolutionReviewProjectId()).isNull();
            });
  }

  private void concurrentTransaction(Runnable work) {
    FutureTask<Void> task =
        new FutureTask<>(
            () -> {
              tx().executeWithoutResult(
                      status -> {
                        if (mysql != null) jdbc.execute("set session innodb_lock_wait_timeout=5");
                        work.run();
                      });
              return null;
            });
    Thread worker = new Thread(task, "translation-writer");
    try (var ignored =
        new ThreadBoundTransactionAdvice(manager, Set.of(Thread.currentThread(), worker))) {
      try {
        worker.start();
        task.get(10, TimeUnit.SECONDS);
      } finally {
        stop(worker);
      }
    } catch (Exception exception) {
      throw new AssertionError("Concurrent edit must finish before batch commit", exception);
    }
  }

  private static void stop(Thread thread) {
    if (thread.isAlive()) thread.interrupt();
    try {
      thread.join(10000);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new AssertionError(exception);
    }
    assertThat(thread.isAlive()).as("worker terminated: " + thread.getName()).isFalse();
  }

  private void writeTarget(long localeId) {
    revisions.watch(3L, localeId);
    var unit = em.find(TMTextUnit.class, 3L);
    TMTextUnitVariant variant = new TMTextUnitVariant();
    variant.setTmTextUnit(unit);
    variant.setLocale(em.getReference(Locale.class, localeId));
    variant.setContent("Nouvelle traduction");
    em.persist(variant);
    var rows =
        em.createQuery(
                "select c from TMTextUnitCurrentVariant c where c.tmTextUnit.id=3 and c.locale.id=:locale",
                TMTextUnitCurrentVariant.class)
            .setParameter("locale", localeId)
            .getResultList();
    var row = rows.isEmpty() ? new TMTextUnitCurrentVariant() : rows.getFirst();
    row.setTm(unit.getTm());
    row.setAsset(unit.getAsset());
    row.setTmTextUnit(unit);
    row.setLocale(variant.getLocale());
    row.setTmTextUnitVariant(variant);
    if (row.getId() == null) em.persist(row);
  }

  private TMTextUnitVariant current(long localeId) {
    return tx().execute(
            status ->
                em.createQuery(
                        "select c.tmTextUnitVariant from TMTextUnitCurrentVariant c where c.tmTextUnit.id=3 and c.locale.id=:locale",
                        TMTextUnitVariant.class)
                    .setParameter("locale", localeId)
                    .getSingleResult());
  }

  private IncidentReviewBatchService.Request request() {
    Long team =
        jdbc.queryForObject("select id from team where name='Example reviewers'", Long.class);
    return new IncidentReviewBatchService.Request(
        List.of(1L),
        null,
        List.of("fr"),
        null,
        null,
        team,
        "Example incident review",
        ZonedDateTime.now().plusDays(7),
        100,
        false,
        ReviewProjectType.BUG_FIXES,
        null,
        null);
  }

  private long locale(String tag) {
    return jdbc.queryForObject("select id from locale where bcp47_tag=?", Long.class, tag);
  }

  private int count(String table) {
    return jdbc.queryForObject("select count(*) from " + table, Integer.class);
  }

  private TransactionTemplate tx() {
    var tx = new TransactionTemplate(manager);
    tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    return tx;
  }

  private static void await(CountDownLatch latch) {
    try {
      assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new AssertionError(exception);
    }
  }
}
