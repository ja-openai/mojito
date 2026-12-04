package com.box.l10n.mojito.service.badtranslation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.TranslationIncident;
import com.box.l10n.mojito.entity.TranslationIncidentResolution;
import com.box.l10n.mojito.entity.TranslationIncidentStatus;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.security.AuditorAwareImpl;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.team.TeamService;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import com.box.l10n.mojito.utils.ServerConfig;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.mockito.AdditionalAnswers;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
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
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.PostgreSQLContainer;

@RunWith(Parameterized.class)
public class TranslationIncidentIntakeConcurrencyTest {
  @Parameterized.Parameters(name = "{0}")
  public static List<String> engines() {
    return Boolean.getBoolean("mojito.asyncJobQueue.testcontainers")
        ? List.of("HSQL", "MySQL", "PostgreSQL")
        : List.of("HSQL");
  }

  @Parameterized.Parameter public String engine;

  private static JdbcDatabaseContainer<?> database;

  @Parameterized.BeforeParam
  public static void startDatabase(String engine) {
    database =
        switch (engine) {
          case "MySQL" -> new MySQLContainer<>("mysql:8.4");
          case "PostgreSQL" -> new PostgreSQLContainer<>("postgres:16");
          default -> null;
        };
    if (database != null) database.start();
  }

  @Parameterized.AfterParam
  public static void stopDatabase() {
    if (database != null) database.stop();
  }

  private final LocalContainerEntityManagerFactoryBean factory =
      new LocalContainerEntityManagerFactoryBean();
  private final EntityManager lookup = mock(EntityManager.class);
  private JdbcTemplate jdbcTemplate;
  private TranslationIncidentRepository translationIncidentRepository;
  private TransactionTemplate transaction;
  private JpaTransactionManager manager;
  private ThreadBoundTransactionAdvice advice;

  @Before
  public void setUp() {
    var dataSource =
        database == null
            ? new DriverManagerDataSource(
                "jdbc:hsqldb:mem:intake-" + UUID.randomUUID() + ";hsqldb.tx=mvcc", "sa", "")
            : new DriverManagerDataSource(
                database.getJdbcUrl(), database.getUsername(), database.getPassword());
    jdbcTemplate = new JdbcTemplate(dataSource);
    factory.setDataSource(dataSource);
    factory.setManagedTypes(PersistenceManagedTypes.of(TranslationIncident.class.getName()));
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop"));
    factory.afterPropertiesSet();
    if (database != null) {
      String key = TranslationIncident.ACTIVE_INTAKE_CONSTRAINT;
      jdbcTemplate.execute(
          "alter table translation_incident drop "
              + (engine.equals("MySQL") ? "index " : "constraint ")
              + key);
      jdbcTemplate.execute(
          "create unique index " + key + " on translation_incident(active_intake_fingerprint)");
    }
    manager = new JpaTransactionManager(factory.getObject());
    advice = new ThreadBoundTransactionAdvice(manager);
    transaction = new TransactionTemplate(manager);
    transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    var entities = SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
    translationIncidentRepository =
        new JpaRepositoryFactory(entities).getRepository(TranslationIncidentRepository.class);
  }

  @After
  public void tearDown() {
    if (advice != null) advice.close();
    factory.destroy();
    if (database == null) jdbcTemplate.execute("shutdown");
  }

  @Test
  public void simultaneousReportsReturnTheSameIncident() throws Exception {
    var bothRead = new CyclicBarrier(2);
    var reads = new AtomicInteger();
    var racing =
        mock(
            TranslationIncidentRepository.class,
            AdditionalAnswers.delegatesTo(translationIncidentRepository));
    doAnswer(
            call -> {
              var result =
                  translationIncidentRepository.findByActiveIntakeFingerprint(call.getArgument(0));
              if (reads.incrementAndGet() <= 2) {
                assertThat(result).isEmpty();
                bothRead.await(10, TimeUnit.SECONDS);
              }
              return result;
            })
        .when(racing)
        .findByActiveIntakeFingerprint(anyString());

    var service = reportService(racing);
    var left = new FutureTask<>(() -> service.createIncident(request("title")).id());
    var right = new FutureTask<>(() -> service.createIncident(request("title")).id());
    Thread first = new Thread(left);
    Thread second = new Thread(right);
    try (var workers =
        new ThreadBoundTransactionAdvice(manager, Set.of(Thread.currentThread(), first, second))) {
      first.start();
      second.start();
      assertThat(left.get(20, TimeUnit.SECONDS)).isEqualTo(right.get(20, TimeUnit.SECONDS));
    } finally {
      first.interrupt();
      second.interrupt();
      first.join(5_000);
      second.join(5_000);
    }
    assertThat(translationIncidentRepository.count()).isOne();
    assertThat(reads.get()).isEqualTo(3);
    verifyNoInteractions(lookup);
  }

  @Test
  public void differentReportsInOneLocaleCanCommitIndependently() {
    transaction.executeWithoutResult(
        first -> {
          create(translationIncidentRepository, "title");
          transaction.executeWithoutResult(
              second -> create(translationIncidentRepository, "subtitle"));
          first.setRollbackOnly();
        });
    assertThat(translationIncidentRepository.findAll())
        .extracting(TranslationIncident::getStringId)
        .containsExactly("subtitle");
    verifyNoInteractions(lookup);
  }

  @Test
  public void unrelatedUniqueViolationKeepsItsOriginalFailure() {
    jdbcTemplate.execute(
        "create unique index different_key on translation_incident (observed_locale)");
    var service = reportService(translationIncidentRepository);
    service.createIncident(request("title"));
    assertThatThrownBy(() -> service.createIncident(request("subtitle")))
        .isNotInstanceOf(ResponseStatusException.class)
        .rootCause()
        .hasMessageMatching("(?is).*different_key.*");
  }

  private TranslationIncidentService.CreateIncidentRequest request(String key) {
    return new TranslationIncidentService.CreateIncidentRequest(
        key, "fr", null, "Check wording", null);
  }

  private TranslationIncidentService reportService(TranslationIncidentRepository repository) {
    var users = mock(UserService.class);
    when(users.isCurrentUserAdmin()).thenReturn(true);
    var translations = mock(BadTranslationLookupService.class);
    when(translations.findTranslation(any()))
        .thenReturn(
            new BadTranslationLookupService.FindTranslationResult(
                null,
                new BadTranslationLookupService.LocaleResolution(
                    "fr",
                    new BadTranslationLookupService.LocaleRef(4L, "fr"),
                    BadTranslationLookupService.LocaleResolutionStrategy.EXACT,
                    false),
                BadTranslationLookupService.ResolutionStatus.NOT_FOUND,
                0,
                List.of()));
    return new TranslationIncidentService(
        repository,
        translations,
        mock(BadTranslationReviewProjectService.class),
        mock(BadTranslationSlackService.class),
        mock(BadTranslationSlackMessageComposer.class),
        mock(BadTranslationMutationService.class),
        mock(TMTextUnitVariantRepository.class),
        users,
        mock(AuditorAwareImpl.class),
        mock(ServerConfig.class),
        ObjectMapper.withNoFailOnUnknownProperties(),
        new TranslationIncidentIntakeService(repository, null, null, lookup),
        mock(TeamService.class),
        manager);
  }

  private TranslationIncident create(TranslationIncidentRepository repository, String key) {
    var report = new TranslationIncident();
    report.setStatus(TranslationIncidentStatus.OPEN);
    report.setResolution(TranslationIncidentResolution.PENDING_REVIEW);
    report.setStringId(key);
    report.setObservedLocale("fr");
    report.setResolvedLocaleId(4L);
    report.setLocaleResolutionStrategy("EXACT");
    report.setLookupResolutionStatus("NO_MATCH");
    report.setReason("Check wording");
    return new TranslationIncidentIntakeService(repository, null, null, lookup)
        .create(report, "wording");
  }
}
