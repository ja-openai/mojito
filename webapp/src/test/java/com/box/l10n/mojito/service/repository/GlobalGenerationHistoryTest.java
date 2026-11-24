package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.ConfigurationHistory;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.security.AuditorAwareImpl;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryRepository;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

public class GlobalGenerationHistoryTest {
  private final DriverManagerDataSource source =
      new DriverManagerDataSource(
          "jdbc:hsqldb:mem:generation-history-" + UUID.randomUUID() + ";sql.syntax_mys=true",
          "sa",
          "");
  private final JdbcTemplate jdbc = new JdbcTemplate(source);
  private final LocaleService locales = mock(LocaleService.class);
  private final ConfigurationHistoryRepository rows = mock(ConfigurationHistoryRepository.class);
  private final ObjectMapper json = new ObjectMapper();
  private final GlobalGenerationService service = new GlobalGenerationService(jdbc, locales);

  @Before
  public void setup() {
    new ResourceDatabasePopulator(
            new ClassPathResource("db/migration/V129__Generation_Settings.sql"))
        .execute(source);
    service.translationLocaleSettings = mock(TranslationLocaleSettingsStore.class);
    service.repositories = mock(RepositoryRepository.class);
    service.history = new ConfigurationHistoryService(rows, json, mock(AuditorAwareImpl.class));
    Locale french = new Locale();
    french.setBcp47Tag("fr");
    when(locales.findByBcp47Tag("fr")).thenReturn(french);
    when(service.repositories.findIdsInheritingGenerationExclusions()).thenReturn(List.of(7L));
  }

  @After
  public void close() {
    jdbc.execute("shutdown");
  }

  @Test
  public void globalAndInheritedEffectiveChangesAreRecordedOnceAndNoOpDoesNotAddRows()
      throws Exception {
    service.updateExcludedLocaleTags(List.of("fr"));
    var order = inOrder(service.translationLocaleSettings, locales, service.repositories);
    order.verify(service.translationLocaleSettings).watchLocaleTags();
    order.verify(locales).findByBcp47Tag("fr");
    order.verify(service.repositories).findIdsInheritingGenerationExclusions();
    service.updateExcludedLocaleTags(List.of("fr"));
    ArgumentCaptor<ConfigurationHistory> entries =
        ArgumentCaptor.forClass(ConfigurationHistory.class);
    verify(rows, times(2)).save(entries.capture());
    ConfigurationHistory global = entries.getAllValues().get(0);
    ConfigurationHistory inherited = entries.getAllValues().get(1);
    assertThat(global.getAction()).isEqualTo("GLOBAL_GENERATION_EXCLUSIONS_UPDATED");
    assertThat(global.getRepositoryId()).isNull();
    assertThat(inherited.getAction()).isEqualTo("GLOBAL_GENERATION_EXCLUSIONS_INHERITED");
    assertThat(inherited.getRepositoryId()).isEqualTo(7L);
    var before = json.readTree(inherited.getBeforeJson());
    var after = json.readTree(inherited.getAfterJson());
    assertThat(before.get("generationExcludedLocaleTags").isNull()).isTrue();
    assertThat(before.get("effectiveGenerationExcludedLocaleTags").isEmpty()).isTrue();
    assertThat(after.get("generationExcludedLocaleTags").isNull()).isTrue();
    assertThat(after.get("effectiveGenerationExcludedLocaleTags").get(0).asText()).isEqualTo("fr");
  }

  @Test
  public void historyPersistenceFailureRollsBackTheSettingChange() {
    when(rows.save(any())).thenThrow(new IllegalStateException("History storage failed"));
    var transactions = new TransactionInterceptor();
    transactions.setTransactionManager(new DataSourceTransactionManager(source));
    transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
    var proxy = new ProxyFactory(service);
    proxy.setProxyTargetClass(true);
    proxy.addAdvice(transactions);
    GlobalGenerationService transactional = (GlobalGenerationService) proxy.getProxy();

    assertThrows(
        IllegalStateException.class, () -> transactional.updateExcludedLocaleTags(List.of("fr")));

    assertThat(service.getExcludedLocaleTags()).isEmpty();
  }
}
