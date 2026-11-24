package com.box.l10n.mojito.service.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.box.l10n.mojito.entity.ConfigurationHistory;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.security.AuditorAwareImpl;
import com.box.l10n.mojito.security.UserDetailsImpl;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;

/** Real migration, JPA queries and transactions against an isolated in-memory database. */
public class ConfigurationHistoryServiceTest {
  private LocalContainerEntityManagerFactoryBean factory;
  private JdbcTemplate jdbc;
  private TransactionTemplate transaction;
  private ConfigurationHistoryService service;
  private ObjectMapper applicationJson;

  @Before
  public void setup() {
    var dataSource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:configuration-history-" + UUID.randomUUID() + ";sql.syntax_mys=true",
            "sa",
            "");
    jdbc = new JdbcTemplate(dataSource);
    jdbc.execute("create table repository(id bigint primary key, deleted boolean)");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V135__Configuration_History.sql"))
        .execute(dataSource);
    jdbc.update(
        "insert into configuration_history(scope, subject_id, action, before_json, after_json, created_date) values ('REPOSITORY', 99, 'UPDATE', '{}', '{}', current_timestamp)");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V136__Integrity_Checker_Configurations.sql"))
        .execute(dataSource);
    assertThat(jdbc.queryForObject("select subject_id from configuration_history", Long.class))
        .isEqualTo(99L);
    jdbc.update("delete from configuration_history");
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(dataSource);
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setManagedTypes(PersistenceManagedTypes.of(ConfigurationHistory.class.getName()));
    factory.setJpaPropertyMap(
        Map.of(
            "hibernate.hbm2ddl.auto",
            "none",
            "hibernate.timezone.default_storage",
            "NORMALIZE",
            "hibernate.jdbc.time_zone",
            "UTC"));
    factory.afterPropertiesSet();
    var entityManagerFactory = factory.getObject();
    var repository =
        new JpaRepositoryFactory(
                SharedEntityManagerCreator.createSharedEntityManager(entityManagerFactory))
            .getRepository(ConfigurationHistoryRepository.class);
    var transactionManager = new JpaTransactionManager(entityManagerFactory);
    transaction = new TransactionTemplate(transactionManager);
    applicationJson = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);
    var interceptor = new TransactionInterceptor();
    interceptor.setTransactionManager(transactionManager);
    interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
    var proxy =
        new ProxyFactory(
            new ConfigurationHistoryService(repository, applicationJson, new AuditorAwareImpl()));
    proxy.setProxyTargetClass(true);
    proxy.addAdvice(interceptor);
    service = (ConfigurationHistoryService) proxy.getProxy();
  }

  @After
  public void cleanup() {
    SecurityContextHolder.clearContext();
    if (factory != null) factory.destroy();
    if (jdbc != null) jdbc.execute("shutdown");
  }

  @Test
  public void namedConfigurationsHaveIndependentHistoriesEvenWhenIdsMatchRepositories() {
    transaction.executeWithoutResult(
        status -> {
          service.record(
              ConfigurationHistoryService.REPOSITORY, 7L, "UPDATE", Map.of(), Map.of("value", 1));
          service.record(
              ConfigurationHistoryService.INTEGRITY_CONFIGURATION,
              7L,
              "UPDATE",
              Map.of(),
              Map.of("name", "web"));
          service.record(
              ConfigurationHistoryService.INTEGRITY_CONFIGURATION,
              8L,
              "UPDATE",
              Map.of(),
              Map.of("name", "mobile"));
        });
    assertThat(service.page(ConfigurationHistoryService.INTEGRITY_CONFIGURATION, 7L, null).items())
        .hasSize(1);
    assertThat(
            service
                .page(ConfigurationHistoryService.INTEGRITY_CONFIGURATION, 7L, null)
                .items()
                .get(0)
                .after()
                .get("name")
                .asText())
        .isEqualTo("web");
    assertThat(service.page(ConfigurationHistoryService.REPOSITORY, 7L, null).items()).hasSize(1);
    assertThatThrownBy(
            () -> service.page(ConfigurationHistoryService.INTEGRITY_CONFIGURATION, null, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void preservesInheritVersusEmptyAndActorSnapshotWithoutChangingTheApplicationMapper()
      throws Exception {
    User actor = new User();
    actor.setId(43L);
    actor.setUsername("editor@example.com");
    SecurityContextHolder.getContext()
        .setAuthentication(
            new UsernamePasswordAuthenticationToken(
                new UserDetailsImpl(actor), "unused", List.of()));
    Map<String, Object> inherited = new LinkedHashMap<>();
    inherited.put("overrideLocaleTags", null);
    Map<String, Object> empty = Map.of("overrideLocaleTags", List.of());

    transaction.executeWithoutResult(
        status -> {
          service.record(ConfigurationHistoryService.REPOSITORY, 7L, "UPDATE", inherited, empty);
          service.record(ConfigurationHistoryService.REPOSITORY, 7L, "UPDATE", empty, empty);
        });
    actor.setUsername("renamed@example.com");

    var page = service.page(ConfigurationHistoryService.REPOSITORY, 7L, null);
    assertThat(page.items()).hasSize(1);
    var item = page.items().get(0);
    assertThat(item.createdBy()).isEqualTo("editor@example.com");
    assertThat(item.action()).isEqualTo("UPDATE");
    assertThat(item.before().has("overrideLocaleTags")).isTrue();
    assertThat(item.before().get("overrideLocaleTags").isNull()).isTrue();
    assertThat(item.after().get("overrideLocaleTags").isArray()).isTrue();
    assertThat(item.after().get("overrideLocaleTags")).isEmpty();
    assertThat(Instant.parse(item.createdDate())).isBeforeOrEqualTo(Instant.now());
    assertThat(page.nextBeforeId()).isNull();
    assertThat(
            jdbc.queryForObject("select created_by_user_id from configuration_history", Long.class))
        .isEqualTo(43L);
    assertThat(applicationJson.writeValueAsString(inherited)).isEqualTo("{}");
  }

  @Test
  public void pagesNewestFirstWithinScopeWithoutRepeatingRowsAfterANewInsert() {
    transaction.executeWithoutResult(
        status -> {
          for (int index = 0; index < 23; index++) recordGlobal(index);
          service.record(
              ConfigurationHistoryService.REPOSITORY, 7L, "UPDATE", Map.of(), Map.of("value", 1));
          service.record(
              ConfigurationHistoryService.REPOSITORY, 8L, "UPDATE", Map.of(), Map.of("value", 2));
          service.record(
              ConfigurationHistoryService.GENERATION_EXCLUSIONS,
              null,
              "UPDATE",
              Map.of(),
              Map.of("value", 3));
        });

    var first = service.page(ConfigurationHistoryService.TRANSLATION_LOCALES, null, null);
    assertThat(first.items()).hasSize(20);
    assertThat(first.items())
        .extracting(item -> item.after().get("value").intValue())
        .containsExactly(22, 21, 20, 19, 18, 17, 16, 15, 14, 13, 12, 11, 10, 9, 8, 7, 6, 5, 4, 3);
    assertThat(first.nextBeforeId()).isEqualTo(first.items().get(19).id());
    assertThat(first.items()).allMatch(item -> item.createdBy() == null);
    transaction.executeWithoutResult(status -> recordGlobal(23));
    var second =
        service.page(ConfigurationHistoryService.TRANSLATION_LOCALES, null, first.nextBeforeId());
    assertThat(second.items())
        .extracting(item -> item.after().get("value").intValue())
        .containsExactly(2, 1, 0);
    assertThat(second.nextBeforeId()).isNull();
    assertThat(service.page(ConfigurationHistoryService.REPOSITORY, 7L, null).items()).hasSize(1);
    assertThat(service.page(ConfigurationHistoryService.REPOSITORY, 9L, null).items()).isEmpty();
    assertThat(service.page(ConfigurationHistoryService.GENERATION_EXCLUSIONS, null, null).items())
        .hasSize(1);
  }

  @Test
  public void historyRollsBackWithTheSettingsMutationAndRequiresAnAmbientTransaction() {
    assertThatThrownBy(() -> recordGlobal(1)).isInstanceOf(IllegalTransactionStateException.class);
    jdbc.execute(
        "create table configuration_marker (id bigint primary key, setting_value integer)");
    jdbc.update("insert into configuration_marker values (1, 0)");

    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      jdbc.update("update configuration_marker set setting_value = 1 where id = 1");
                      recordGlobal(1);
                      throw new IllegalStateException("Rejected settings update");
                    }))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Rejected settings update");

    assertThat(
            jdbc.queryForObject(
                "select setting_value from configuration_marker where id = 1", Integer.class))
        .isZero();
    assertThat(service.page(ConfigurationHistoryService.TRANSLATION_LOCALES, null, null).items())
        .isEmpty();
  }

  @Test
  public void ignoresEquivalentObjectsAndRejectsInvalidScopesAndSnapshots() {
    Map<String, Object> first = new LinkedHashMap<>();
    first.put("mode", "GLOBAL");
    first.put("localeTags", List.of("fr"));
    Map<String, Object> reordered = new LinkedHashMap<>();
    reordered.put("localeTags", List.of("fr"));
    reordered.put("mode", "GLOBAL");
    transaction.executeWithoutResult(
        status ->
            service.record(
                ConfigurationHistoryService.TRANSLATION_LOCALES, null, "UPDATE", first, reordered));
    assertThat(service.page(ConfigurationHistoryService.TRANSLATION_LOCALES, null, null).items())
        .isEmpty();
    assertThatThrownBy(() -> service.page("UNKNOWN", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.page(ConfigurationHistoryService.REPOSITORY, null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> service.page(ConfigurationHistoryService.TRANSLATION_LOCALES, 7L, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> service.page(ConfigurationHistoryService.REPOSITORY, 7L, 0L))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status ->
                        service.record(
                            ConfigurationHistoryService.TRANSLATION_LOCALES,
                            null,
                            "UPDATE",
                            List.of(),
                            Map.of())))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private void recordGlobal(int value) {
    service.record(
        ConfigurationHistoryService.TRANSLATION_LOCALES,
        null,
        "UPDATE",
        Map.of(),
        Map.of("value", value));
  }
}
