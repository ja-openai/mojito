package com.box.l10n.mojito.service.translation.sourcechange;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.FlushMode;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.junit.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The HTTP request's OSIV session must neither auto-flush nor accumulate every previewed source.
 */
public class SourceChangePreviewTransactionTest {
  @Test
  public void readOnlyPreviewBoundsTheRequestSessionAndRestoresItsFlushModeEvenOnFailure() {
    var datasource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:source-preview-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(datasource);
    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(datasource);
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setManagedTypes(PersistenceManagedTypes.of(Locale.class.getName()));
    factory.setJpaPropertyMap(
        Map.of("hibernate.hbm2ddl.auto", "create-drop", "hibernate.generate_statistics", true));
    factory.afterPropertiesSet();
    var emf = factory.getObject();
    var manager = new JpaTransactionManager(emf);
    var requestEntities = emf.createEntityManager();
    var entities = SharedEntityManagerCreator.createSharedEntityManager(emf);
    var session = requestEntities.unwrap(Session.class);
    var originalFlushMode = session.getHibernateFlushMode();
    var statistics = emf.unwrap(SessionFactory.class).getStatistics();
    for (int id = 1; id <= 64; id++)
      jdbc.update("insert into locale (id, bcp47_tag) values (?, ?)", id, "x-test-" + id);
    var fixture = new SourceChangeTransactionServiceTest.Fixture();
    var service =
        new SourceChangeTransactionService(
            fixture.units,
            fixture.currents,
            fixture.locales,
            fixture.tm,
            fixture.integrity,
            fixture.utils,
            entities,
            fixture.receipts,
            fixture.json,
            fixture.revisions,
            fixture.metadata,
            fixture.comments);
    when(fixture.units.findById(anyLong()))
        .thenAnswer(
            call -> {
              assertThat(TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
              assertThat(session.getHibernateFlushMode()).isEqualTo(FlushMode.MANUAL);
              assertThat(session.getStatistics().getEntityCount()).isZero();
              for (int query = 0; query < 8; query++)
                assertThat(entities.createQuery("from Locale", Locale.class).getResultList())
                    .hasSize(64);
              assertThat(session.getStatistics().getEntityCount()).isEqualTo(64);
              return Optional.of(fixture.donor);
            });
    TransactionSynchronizationManager.bindResource(emf, new EntityManagerHolder(requestEntities));
    try (var ignored = new ThreadBoundTransactionAdvice(manager)) {
      for (int source = 0; source < 2; source++) {
        assertThat(service.preview("preview-import", fixture.bundle(), fixture.operator).status())
            .isEqualTo(SourceChangeModels.ItemStatus.PREVIEWED);
        assertThat(session.getStatistics().getEntityCount()).isZero();
        assertThat(session.getHibernateFlushMode()).isEqualTo(originalFlushMode);
      }
      doThrow(new IllegalStateException("Synthetic unavailable checker"))
          .when(fixture.integrity)
          .checkProspectiveTranslation(any(), anyString(), anyString());
      assertThatThrownBy(
              () -> service.preview("preview-import", fixture.bundle(), fixture.operator))
          .isInstanceOf(IllegalStateException.class);
      assertThat(session.getStatistics().getEntityCount()).isZero();
      assertThat(session.getHibernateFlushMode()).isEqualTo(originalFlushMode);
      assertThat(statistics.getFlushCount()).isZero();
      assertThat(statistics.getEntityInsertCount()).isZero();
      assertThat(statistics.getEntityUpdateCount()).isZero();
      assertThat(statistics.getEntityDeleteCount()).isZero();
      verifyNoInteractions(fixture.tm, fixture.revisions, fixture.metadata);
      verify(fixture.receipts, never()).saveAndFlush(any());
    } finally {
      TransactionSynchronizationManager.unbindResource(emf);
      requestEntities.close();
      factory.destroy();
      jdbc.execute("shutdown");
    }
  }
}
