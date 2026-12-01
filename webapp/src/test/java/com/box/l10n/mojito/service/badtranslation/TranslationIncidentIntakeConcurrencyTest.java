package com.box.l10n.mojito.service.badtranslation;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.TranslationIncident;
import com.box.l10n.mojito.entity.TranslationIncidentResolution;
import com.box.l10n.mojito.entity.TranslationIncidentStatus;
import com.box.l10n.mojito.service.agentreview.AgentReviewStateService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import com.box.l10n.mojito.test.LocalMySqlTestDatabase;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.AdditionalAnswers;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Real active-intake uniqueness and independent transactions; opt in to isolated local MySQL. */
public class TranslationIncidentIntakeConcurrencyTest {
  private LocalMySqlTestDatabase mysql;
  private LocalContainerEntityManagerFactoryBean factory;
  private JpaTransactionManager manager;
  private EntityManager entities;
  private JdbcTemplate jdbc;
  private TranslationIncidentRepository incidents;
  private TranslationIncidentIntakeService service;
  private ExecutorService workers;
  private ThreadBoundTransactionAdvice advice;

  @Before
  public void setup() throws Exception {
    mysql = LocalMySqlTestDatabase.openIfEnabled();
    var dataSource =
        mysql == null
            ? new DriverManagerDataSource(
                "jdbc:hsqldb:mem:incident-intake-" + UUID.randomUUID() + ";sql.syntax_mys=true",
                "sa",
                "")
            : mysql.dataSource();
    jdbc = new JdbcTemplate(dataSource);
    if (mysql == null) jdbc.execute("set database transaction control mvcc");
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(dataSource);
    factory.setManagedTypes(
        PersistenceManagedTypes.of(TranslationIncident.class.getName(), Locale.class.getName()));
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
    factory.afterPropertiesSet();
    manager = new JpaTransactionManager(factory.getObject());
    manager.setDataSource(dataSource);
    manager.afterPropertiesSet();
    entities = SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
    incidents =
        new JpaRepositoryFactory(entities).getRepository(TranslationIncidentRepository.class);
    service = intake(incidents);
    jdbc.update("insert into locale (id, bcp47_tag) values (4, 'fr')");
    List<Thread> threads = new ArrayList<>();
    threads.add(Thread.currentThread());
    workers =
        Executors.newFixedThreadPool(
            2,
            task -> {
              Thread worker = new Thread(task, "incident-intake-race");
              threads.add(worker);
              return worker;
            });
    workers.submit(() -> {}).get(10, TimeUnit.SECONDS);
    workers.submit(() -> {}).get(10, TimeUnit.SECONDS);
    advice = new ThreadBoundTransactionAdvice(manager, Set.copyOf(threads));
  }

  @After
  public void close() throws Exception {
    if (workers != null) {
      workers.shutdownNow();
      assertThat(workers.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
    if (advice != null) advice.close();
    if (factory != null) factory.destroy();
    if (mysql != null) mysql.close();
    else if (jdbc != null) jdbc.execute("shutdown");
  }

  @Test
  public void simultaneousIdenticalUnresolvedReportsHaveOneWinnerAndRetryReusesIt()
      throws Exception {
    var bothReadAbsent = new CountDownLatch(2);
    var release = new CountDownLatch(1);
    var racing =
        mock(TranslationIncidentRepository.class, AdditionalAnswers.delegatesTo(incidents));
    doAnswer(
            call -> {
              var existing = incidents.findByActiveIntakeFingerprint(call.getArgument(0));
              assertThat(existing).isEmpty();
              bothReadAbsent.countDown();
              await(release);
              return existing;
            })
        .when(racing)
        .findByActiveIntakeFingerprint(anyString());
    var guarded = intake(racing);
    var first = workers.submit(() -> attempt(guarded, "missing-button"));
    var second = workers.submit(() -> attempt(guarded, "missing-button"));
    assertThat(bothReadAbsent.await(10, TimeUnit.SECONDS)).isTrue();
    release.countDown();
    var results = List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
    assertThat(results.stream().filter(Long.class::isInstance)).hasSize(1);
    assertThat(results.stream().filter(ResponseStatusException.class::isInstance))
        .singleElement()
        .satisfies(
            failure ->
                assertThat(((ResponseStatusException) failure).getStatusCode())
                    .isEqualTo(HttpStatus.CONFLICT));
    long winner =
        results.stream()
            .filter(Long.class::isInstance)
            .map(Long.class::cast)
            .findFirst()
            .orElseThrow();
    assertThat(create("missing-button")).isEqualTo(winner);
    assertThat(countOpen()).isEqualTo(1);
  }

  @Test
  public void differentUnresolvedReportsInOneLocaleCommitIndependently() throws Exception {
    var saved = new CountDownLatch(1);
    var release = new CountDownLatch(1);
    var first =
        workers.submit(
            () ->
                transaction()
                    .execute(
                        status -> {
                          var incident = service.create(unresolved("first-button"), "wording");
                          saved.countDown();
                          await(release);
                          return incident.getId();
                        }));
    try {
      assertThat(saved.await(10, TimeUnit.SECONDS)).isTrue();
      var second = workers.submit(() -> create("second-button"));
      assertThat(second.get(10, TimeUnit.SECONDS)).isPositive();
      assertThat(countOpen()).isEqualTo(1);
    } finally {
      release.countDown();
    }
    assertThat(first.get(10, TimeUnit.SECONDS)).isPositive();
    assertThat(countOpen()).isEqualTo(2);
  }

  @Test
  public void rolledBackCreatorDoesNotLeaveAnIntakeReservation() throws Exception {
    var saved = new CountDownLatch(1);
    var competitorRead = new CountDownLatch(1);
    var competing =
        mock(TranslationIncidentRepository.class, AdditionalAnswers.delegatesTo(incidents));
    doAnswer(
            call -> {
              var existing = incidents.findByActiveIntakeFingerprint(call.getArgument(0));
              assertThat(existing).isEmpty();
              competitorRead.countDown();
              return existing;
            })
        .when(competing)
        .findByActiveIntakeFingerprint(anyString());
    var first =
        workers.submit(
            () ->
                transaction()
                    .execute(
                        status -> {
                          service.create(unresolved("missing-button"), "wording");
                          saved.countDown();
                          await(competitorRead);
                          status.setRollbackOnly();
                          return null;
                        }));
    assertThat(saved.await(10, TimeUnit.SECONDS)).isTrue();
    var second = workers.submit(() -> attempt(intake(competing), "missing-button"));
    first.get(10, TimeUnit.SECONDS);
    assertThat(second.get(10, TimeUnit.SECONDS)).isInstanceOf(Long.class);
    assertThat(countOpen()).isEqualTo(1);
    assertThat(incidents.count()).isEqualTo(1);
  }

  @Test
  public void closingReleasesTheKeyButReopeningCannotDuplicateANewActiveReport() {
    Long original = create("missing-button");
    transaction()
        .executeWithoutResult(
            status -> {
              var incident = incidents.findById(original).orElseThrow();
              incident.setStatus(TranslationIncidentStatus.CLOSED);
              incidents.saveAndFlush(incident);
            });
    Long replacement = create("missing-button");
    assertThat(replacement).isNotEqualTo(original);
    assertThatThrownBy(
            () ->
                transaction()
                    .executeWithoutResult(
                        status -> {
                          var incident = incidents.findById(original).orElseThrow();
                          incident.setStatus(TranslationIncidentStatus.OPEN);
                          incidents.saveAndFlush(incident);
                        }))
        .isInstanceOf(RuntimeException.class);
    assertThat(countOpen()).isEqualTo(1);
    assertThat(incidents.findById(original).orElseThrow().getStatus())
        .isEqualTo(TranslationIncidentStatus.CLOSED);
    assertThat(create("missing-button")).isEqualTo(replacement);
  }

  private Long create(String key) {
    return transaction().execute(status -> service.create(unresolved(key), "wording").getId());
  }

  private Object attempt(TranslationIncidentIntakeService intake, String key) {
    try {
      return transaction().execute(status -> intake.create(unresolved(key), "wording").getId());
    } catch (ResponseStatusException conflict) {
      return conflict;
    }
  }

  private TranslationIncidentIntakeService intake(TranslationIncidentRepository repository) {
    return new TranslationIncidentIntakeService(
        repository,
        mock(AgentReviewStateService.class),
        mock(TMTextUnitCurrentVariantRepository.class),
        entities,
        mock(TMTextUnitRevisionService.class));
  }

  private TranslationIncident unresolved(String key) {
    var incident = new TranslationIncident();
    incident.setStatus(TranslationIncidentStatus.OPEN);
    incident.setResolution(TranslationIncidentResolution.PENDING_REVIEW);
    incident.setStringId(key);
    incident.setObservedLocale("fr");
    incident.setResolvedLocale("fr");
    incident.setResolvedLocaleId(4L);
    incident.setLocaleResolutionStrategy("EXACT");
    incident.setLookupResolutionStatus("NO_MATCH");
    incident.setLookupCandidatesJson("[]");
    incident.setReason("Check the wording");
    return incident;
  }

  private TransactionTemplate transaction() {
    var transaction = new TransactionTemplate(manager);
    transaction.setIsolationLevel(
        mysql == null
            ? TransactionDefinition.ISOLATION_READ_COMMITTED
            : TransactionDefinition.ISOLATION_REPEATABLE_READ);
    return transaction;
  }

  private long countOpen() {
    return jdbc.queryForObject(
        "select count(*) from translation_incident where status='OPEN'", Long.class);
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS))
        throw new AssertionError("Concurrent intake timed out");
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new AssertionError(interrupted);
    }
  }
}
