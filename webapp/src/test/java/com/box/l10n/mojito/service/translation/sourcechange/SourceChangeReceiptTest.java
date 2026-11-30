package com.box.l10n.mojito.service.translation.sourcechange;

import static org.assertj.core.api.Assertions.*;

import com.box.l10n.mojito.entity.SourceChangeReceipt;
import java.util.Map;
import java.util.UUID;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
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
import org.springframework.transaction.support.TransactionTemplate;

/** Exercises the actual migration, receipt mapping, uniqueness and rollback on an in-memory DB. */
public class SourceChangeReceiptTest {
  private LocalContainerEntityManagerFactoryBean factory;
  private JdbcTemplate jdbc;
  private TransactionTemplate transaction;
  private SourceChangeReceiptRepository receipts;
  private final String importId = "b049b602-a044-4a20-9b1c-b581d1e3ea64";

  @Before
  public void setup() {
    var datasource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:source-change-" + UUID.randomUUID() + ";sql.syntax_mys=true",
            "sa",
            "");
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V138__Source_Change_Receipts.sql"))
        .execute(datasource);
    jdbc = new JdbcTemplate(datasource);
    jdbc.execute("create table synthetic_source (id bigint primary key)");
    factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(datasource);
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setManagedTypes(PersistenceManagedTypes.of(SourceChangeReceipt.class.getName()));
    factory.setJpaPropertyMap(
        Map.of(
            "hibernate.hbm2ddl.auto",
            "none",
            "hibernate.timezone.default_storage",
            "NORMALIZE",
            "hibernate.jdbc.time_zone",
            "UTC"));
    factory.afterPropertiesSet();
    var manager = new JpaTransactionManager(factory.getObject());
    transaction = new TransactionTemplate(manager);
    receipts =
        new JpaRepositoryFactory(
                SharedEntityManagerCreator.createSharedEntityManager(factory.getObject()))
            .getRepository(SourceChangeReceiptRepository.class);
  }

  @After
  public void cleanup() {
    if (factory != null) factory.destroy();
    if (jdbc != null) jdbc.execute("shutdown");
  }

  private SourceChangeReceipt receipt(String item) {
    return new SourceChangeReceipt(importId, item, "a".repeat(64), "{\"status\":\"APPLIED\"}", 7L);
  }

  @Test
  public void receiptAndSourceWriteRollbackTogetherAndSuccessfulReceiptSurvivesNewTransaction() {
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      jdbc.update("insert into synthetic_source values (10)");
                      receipts.saveAndFlush(receipt("source:10"));
                      throw new IllegalStateException("synthetic later failure");
                    }))
        .isInstanceOf(IllegalStateException.class);
    assertThat(jdbc.queryForObject("select count(*) from synthetic_source", Integer.class))
        .isZero();
    assertThat(jdbc.queryForObject("select count(*) from source_change_receipt", Integer.class))
        .isZero();
    transaction.executeWithoutResult(
        status -> {
          jdbc.update("insert into synthetic_source values (10)");
          receipts.saveAndFlush(receipt("source:10"));
        });
    transaction.executeWithoutResult(
        status -> {
          var saved = receipts.findByImportIdAndItemId(importId, "source:10").orElseThrow();
          assertThat(saved.getPayloadHash()).isEqualTo("a".repeat(64));
          assertThat(saved.getOperatorUserId()).isEqualTo(7L);
          assertThat(saved.getCreatedDate()).isNotNull();
        });
  }

  @Test
  public void duplicateItemCannotCommitAnotherSourceAndReviewItemsHaveIndependentReceipts() {
    transaction.executeWithoutResult(status -> receipts.saveAndFlush(receipt("source:10")));
    assertThatThrownBy(
            () ->
                transaction.executeWithoutResult(
                    status -> {
                      jdbc.update("insert into synthetic_source values (11)");
                      receipts.saveAndFlush(receipt("source:10"));
                    }))
        .isInstanceOf(RuntimeException.class);
    assertThat(jdbc.queryForObject("select count(*) from synthetic_source", Integer.class))
        .isZero();
    transaction.executeWithoutResult(status -> receipts.saveAndFlush(receipt("review:fr")));
    assertThat(jdbc.queryForObject("select count(*) from source_change_receipt", Integer.class))
        .isEqualTo(2);
    transaction.executeWithoutResult(
        status -> {
          assertThat(receipts.countByImportIdAndItemIdNotStartingWith(importId, "review:"))
              .isEqualTo(1);
          assertThat(receipts.countByImportIdAndItemIdNotStartingWith("another-import", "review:"))
              .isZero();
          assertThat(receipts.findByImportIdAndItemIdIn(importId, java.util.List.of("source:10")))
              .extracting(SourceChangeReceipt::getItemId)
              .containsExactly("source:10");
        });
  }
}
