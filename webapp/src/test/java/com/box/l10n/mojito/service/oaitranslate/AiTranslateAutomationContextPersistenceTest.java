package com.box.l10n.mojito.service.oaitranslate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.json.ObjectMapper;
import java.util.Map;
import java.util.UUID;
import org.junit.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

public class AiTranslateAutomationContextPersistenceTest {

  @Test
  public void seedCreatesOneDefaultRowAndDoesNotReplaceExistingSettings() {
    var dataSource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:ai-translation-context-seed-"
                + UUID.randomUUID()
                + ";sql.syntax_mys=true",
            "sa",
            "");
    var jdbc = new JdbcTemplate(dataSource);
    try {
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V75__AI_Translate_Automation_Config.sql"),
              new ClassPathResource(
                  "db/migration/V98__AI_Translate_Automation_Excluded_Repositories.sql"),
              new ClassPathResource(
                  "db/migration/V125__AI_Translate_Automation_Locale_Exclusions.sql"),
              new ClassPathResource("db/migration/V130__AI_Translate_Repository_Context.sql"))
          .execute(dataSource);
      var seed =
          new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V132__AI_Translate_Automation_Config_Seed.sql"));
      seed.execute(dataSource);
      assertEquals(
          Integer.valueOf(1),
          jdbc.queryForObject(
              "select count(*) from ai_translate_automation_config", Integer.class));
      assertEquals(
          Boolean.FALSE,
          jdbc.queryForObject("select enabled from ai_translate_automation_config", Boolean.class));
      assertEquals(
          Integer.valueOf(100),
          jdbc.queryForObject(
              "select source_text_max_count_per_locale from ai_translate_automation_config",
              Integer.class));
      Map<String, Object> defaults =
          jdbc.queryForMap("select * from ai_translate_automation_config");
      seed.execute(dataSource);
      assertEquals(defaults, jdbc.queryForMap("select * from ai_translate_automation_config"));

      jdbc.update(
          """
          update ai_translate_automation_config
          set enabled = true, repository_ids_json = '[7]',
              related_strings_type_by_repository_id_json = '{"7":"ASSET"}',
              source_text_max_count_per_locale = 25
          """);
      Map<String, Object> configured =
          jdbc.queryForMap("select * from ai_translate_automation_config");
      seed.execute(dataSource);
      assertEquals(configured, jdbc.queryForMap("select * from ai_translate_automation_config"));
    } finally {
      jdbc.execute("shutdown");
    }
  }

  @Test
  public void migrationPreservesExistingSettingsAndContextSurvivesCommitAndReload() {
    var dataSource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:ai-translation-context-" + UUID.randomUUID() + ";sql.syntax_mys=true",
            "sa",
            "");
    var jdbc = new JdbcTemplate(dataSource);
    var factory = new LocalContainerEntityManagerFactoryBean();
    try {
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V75__AI_Translate_Automation_Config.sql"),
              new ClassPathResource(
                  "db/migration/V98__AI_Translate_Automation_Excluded_Repositories.sql"),
              new ClassPathResource(
                  "db/migration/V125__AI_Translate_Automation_Locale_Exclusions.sql"))
          .execute(dataSource);
      jdbc.update(
          """
          insert into ai_translate_automation_config
              (id, enabled, repository_ids_json, excluded_repository_ids_json,
               excluded_locale_tags_by_repository_id_json, source_text_max_count_per_locale)
          values (1, true, '[7,8]', '[]', '{"7":["fr"]}', 25)
          """);
      new ResourceDatabasePopulator(
              new ClassPathResource("db/migration/V130__AI_Translate_Repository_Context.sql"))
          .execute(dataSource);
      assertNull(
          jdbc.queryForObject(
              "select related_strings_type_by_repository_id_json from ai_translate_automation_config where id = 1",
              String.class));

      factory.setDataSource(dataSource);
      factory.setManagedTypes(
          PersistenceManagedTypes.of(AiTranslateAutomationConfigEntity.class.getName()));
      factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
      factory.setJpaPropertyMap(
          Map.of("hibernate.hbm2ddl.auto", "none", "hibernate.jdbc.time_zone", "UTC"));
      factory.afterPropertiesSet();
      var entityManagerFactory = factory.getObject();
      assertNotNull(entityManagerFactory);
      String contextJson =
          new ObjectMapper().writeValueAsStringUnchecked(Map.of(7L, "ASSET", 8L, "ID_PREFIX"));

      try (var entityManager = entityManagerFactory.createEntityManager()) {
        entityManager.getTransaction().begin();
        var config = entityManager.find(AiTranslateAutomationConfigEntity.class, 1L);
        assertNull(config.getRelatedStringsTypeByRepositoryIdJson());
        assertEquals("[7,8]", config.getRepositoryIdsJson());
        assertEquals("{\"7\":[\"fr\"]}", config.getExcludedLocaleTagsByRepositoryIdJson());
        assertEquals(25, config.getSourceTextMaxCountPerLocale());
        config.setRelatedStringsTypeByRepositoryIdJson(contextJson);
        entityManager.getTransaction().commit();
      }
      assertEquals(
          contextJson,
          jdbc.queryForObject(
              "select related_strings_type_by_repository_id_json from ai_translate_automation_config where id = 1",
              String.class));

      AiTranslateAutomationConfigEntity detached;
      try (var entityManager = entityManagerFactory.createEntityManager()) {
        detached = entityManager.find(AiTranslateAutomationConfigEntity.class, 1L);
      }
      assertEquals(contextJson, detached.getRelatedStringsTypeByRepositoryIdJson());
      assertEquals("{\"7\":[\"fr\"]}", detached.getExcludedLocaleTagsByRepositoryIdJson());

      try (var entityManager = entityManagerFactory.createEntityManager()) {
        entityManager.getTransaction().begin();
        entityManager
            .find(AiTranslateAutomationConfigEntity.class, 1L)
            .setRelatedStringsTypeByRepositoryIdJson("{}");
        entityManager.getTransaction().commit();
      }
      try (var entityManager = entityManagerFactory.createEntityManager()) {
        assertEquals(
            "{}",
            entityManager
                .find(AiTranslateAutomationConfigEntity.class, 1L)
                .getRelatedStringsTypeByRepositoryIdJson());
      }
    } finally {
      factory.destroy();
      jdbc.execute("shutdown");
    }
  }
}
