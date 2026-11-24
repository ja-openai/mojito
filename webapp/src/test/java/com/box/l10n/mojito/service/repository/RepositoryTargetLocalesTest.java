package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.rest.repository.GlobalTranslationLocalesWS;
import com.box.l10n.mojito.rest.repository.RepositoryTargetLocalesWS;
import com.box.l10n.mojito.service.glossary.GlossaryRepository;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.Before;
import org.junit.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

/** HTTP validation and transaction boundaries; Hibernate persistence is tested separately. */
public class RepositoryTargetLocalesTest {

  private static final String PATH = "/api/repositories/7/target-locales";
  private final RepositoryRepository repositories = mock(RepositoryRepository.class);
  private final LocaleService locales = mock(LocaleService.class);
  private final RepositoryService repositoryService = mock(RepositoryService.class);
  private final TranslationLocaleSettingsStore settings =
      mock(TranslationLocaleSettingsStore.class);
  private final GlossaryRepository glossaries = mock(GlossaryRepository.class);
  private final Repository repository = new Repository();
  private final Map<String, Locale> catalog = new LinkedHashMap<>();
  private final RepositoryTargetLocalesService targetLocales =
      new RepositoryTargetLocalesService(
          repositories, locales, repositoryService, settings, glossaries);
  private MockMvc mvc;

  @Before
  public void setup() {
    targetLocales.history =
        mock(com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.class);
    for (String tag : List.of("en", "fr", "fr-CA", "ja")) {
      Locale locale = new Locale();
      locale.setBcp47Tag(tag);
      catalog.put(tag, locale);
    }
    when(locales.findByBcp47Tag(anyString()))
        .thenAnswer(
            invocation ->
                catalog.values().stream()
                    .filter(
                        locale -> locale.getBcp47Tag().equalsIgnoreCase(invocation.getArgument(0)))
                    .findFirst()
                    .orElse(null));
    repository.setId(7L);
    repository.setName("Example repository");
    repository.setTargetLocalesOverride(true);
    when(settings.getLocaleTags()).thenReturn(List.of());
    when(settings.watchLocaleTags()).thenReturn(List.of());
    repository.setSourceLocale(catalog.get("en"));
    RepositoryLocale root = addExisting("en", null, false);
    RepositoryLocale french = addExisting("fr", root, true);
    addExisting("fr-CA", french, false);
    when(repositories.findNoGraphById(7L)).thenReturn(Optional.of(repository));
    mvc =
        MockMvcBuilders.standaloneSetup(
                new RepositoryTargetLocalesWS(targetLocales),
                new GlobalTranslationLocalesWS(targetLocales))
            .build();
  }

  @Test
  public void readsOnlyTargetsAlongsideTheUnchangedSource() throws Exception {
    mvc.perform(get(PATH))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sourceLocaleTag").value("en"))
        .andExpect(jsonPath("$.targetLocaleTags").value(contains("fr", "fr-CA")));
    verifyNoInteractions(repositoryService);
  }

  @Test
  public void canonicalizesAndDeduplicatesTargetsBeforeUpdatingTheLockedRepository()
      throws Exception {
    mvc.perform(
            put(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\" fr \",\"FR-ca\",\"ja\",\"ja\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sourceLocaleTag").value("en"))
        .andExpect(jsonPath("$.targetLocaleTags").value(contains("fr", "fr-CA", "ja")));
    verify(repositories).findNoGraphById(7L);
    verify(repositoryService)
        .updateRepositoryTargetLocales(repository, Set.of("fr", "fr-CA", "ja"));
  }

  @Test
  public void allowsRemovingAParentTogetherWithItsChildren() throws Exception {
    mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("[\"ja\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.targetLocaleTags").value(contains("ja")));
    verify(repositoryService).updateRepositoryTargetLocales(repository, Set.of("ja"));
  }

  @Test
  public void forwardsAnEmptySelectionAsAnExplicitClear() throws Exception {
    mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("[]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sourceLocaleTag").value("en"))
        .andExpect(jsonPath("$.targetLocaleTags").isEmpty());
    verify(repositoryService).updateRepositoryTargetLocales(repository, Set.of());
  }

  @Test
  public void rejectsRemovingAnInheritedParentWithAnActionableResponseBeforeAnyMutation()
      throws Exception {
    mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("[\"fr-CA\",\"ja\"]"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("Keep fr selected or remove fr-CA too.")));
    verifyNoInteractions(repositoryService);
  }

  @Test
  public void rejectsInvalidTargetsAndDoesNotRewriteAnUnchangedSelection() throws Exception {
    for (String input : List.of("null", "[null]", "[\" \"]", "[\"en\"]", "[\"ja\",\"unknown\"]")) {
      mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(input))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(
            put(PATH).contentType(MediaType.APPLICATION_JSON).content("[\"FR-ca\",\"fr\",\"fr\"]"))
        .andExpect(status().isOk());
    verifyNoInteractions(repositoryService);
  }

  @Test
  public void rollsBackChangesWhenTheUpdateThrowsACheckedCreationFailure() throws Exception {
    var dataSource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:target-locales-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(dataSource);
    try {
      jdbc.execute("create table target_change_marker (id bigint primary key)");
      jdbc.update("insert into target_change_marker values (1)");
      doAnswer(
              invocation -> {
                jdbc.update("delete from target_change_marker");
                throw new RepositoryLocaleCreationException("Could not add target locale");
              })
          .when(repositoryService)
          .updateRepositoryTargetLocales(repository, Set.of("ja"));
      var transactions = new TransactionInterceptor();
      transactions.setTransactionManager(new DataSourceTransactionManager(dataSource));
      transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
      var proxy = new ProxyFactory(targetLocales);
      proxy.setProxyTargetClass(true);
      proxy.addAdvice(transactions);
      var transactionalMvc =
          MockMvcBuilders.standaloneSetup(
                  new RepositoryTargetLocalesWS((RepositoryTargetLocalesService) proxy.getProxy()))
              .build();

      transactionalMvc
          .perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("[\"ja\"]"))
          .andExpect(status().isBadRequest())
          .andExpect(content().string("Could not add target locale"));
      verify(repositoryService).updateRepositoryTargetLocales(repository, Set.of("ja"));
      assertThat(jdbc.queryForObject("select count(*) from target_change_marker", Integer.class))
          .isEqualTo(1);
    } finally {
      jdbc.execute("shutdown");
    }
  }

  @Test
  public void missingAndDeletedRepositoriesAreNotEditable() throws Exception {
    mvc.perform(get("/api/repositories/9/target-locales")).andExpect(status().isNotFound());
    mvc.perform(
            put("/api/repositories/9/target-locales")
                .contentType(MediaType.APPLICATION_JSON)
                .content("[]"))
        .andExpect(status().isNotFound());
    repository.setDeleted(true);
    mvc.perform(get(PATH)).andExpect(status().isNotFound());
    mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("[]"))
        .andExpect(status().isNotFound());
    verifyNoInteractions(repositoryService);
  }

  private RepositoryLocale addExisting(
      String tag, RepositoryLocale parent, boolean fullyTranslated) {
    RepositoryLocale locale =
        new RepositoryLocale(repository, catalog.get(tag), fullyTranslated, parent);
    repository.getRepositoryLocales().add(locale);
    return locale;
  }

  @Test
  public void nullOverrideInheritsGlobalWhileEmptyOverrideIsExplicitlyEmpty() throws Exception {
    when(settings.watchLocaleTags()).thenReturn(List.of("en", "fr", "fr-CA", "ja"));
    mvc.perform(
            put(PATH + "/override")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"overrideLocaleTags\":null}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.targetLocaleTags").value(contains("fr", "fr-CA", "ja")))
        .andExpect(jsonPath("$.globalLocaleTags").value(contains("en", "fr", "fr-CA", "ja")))
        .andExpect(jsonPath("$.overrideLocaleTags").value(org.hamcrest.Matchers.nullValue()));
    assertThat(repository.isTargetLocalesOverride()).isFalse();
    verify(repositoryService)
        .updateRepositoryTargetLocales(repository, Set.of("fr", "fr-CA", "ja"));

    mvc.perform(
            put(PATH + "/override")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"overrideLocaleTags\":[]}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.targetLocaleTags").isEmpty())
        .andExpect(jsonPath("$.overrideLocaleTags").isEmpty());
    assertThat(repository.isTargetLocalesOverride()).isTrue();
  }

  @Test
  public void missingOverridePropertyDoesNotImplicitlyResetToGlobal() throws Exception {
    mvc.perform(put(PATH + "/override").contentType(MediaType.APPLICATION_JSON).content("{}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(repositoryService);
    assertThat(repository.isTargetLocalesOverride()).isTrue();
  }

  @Test
  public void globalEndpointCanonicalizesTheFullListAndDoesNotChangeExplicitRepositories()
      throws Exception {
    mvc.perform(
            put("/api/translation-locales")
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\" ja \",\"FR\",\"ja\",\"en\"]"))
        .andExpect(status().isOk())
        .andExpect(content().json("[\"en\",\"fr\",\"ja\"]"));
    verify(settings).saveLocaleTags(List.of("en", "fr", "ja"));
    verifyNoInteractions(repositoryService);
    assertThat(repository.isTargetLocalesOverride()).isTrue();
  }

  @Test
  public void globalUpdateValidatesAllInheritedParentDependenciesBeforeChangingAnyMembership()
      throws Exception {
    Repository first = new Repository();
    first.setId(1L);
    first.setSourceLocale(catalog.get("en"));
    first.setName("First repository");
    repository.setTargetLocalesOverride(false);
    when(repositories.findIdsInheritingTargetLocales()).thenReturn(List.of(1L, 7L));
    when(repositories.findNoGraphById(1L)).thenReturn(Optional.of(first));
    mvc.perform(
            put("/api/translation-locales")
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\"fr-CA\",\"ja\"]"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("Example repository")));
    verifyNoInteractions(repositoryService);
    org.mockito.Mockito.verify(settings, org.mockito.Mockito.never())
        .saveLocaleTags(org.mockito.ArgumentMatchers.anyList());
  }

  @Test
  public void globalUpdateMaterializesInheritedMembershipAndOmitsEachRepositorySource()
      throws Exception {
    repository.setTargetLocalesOverride(false);
    when(repositories.findIdsInheritingTargetLocales()).thenReturn(List.of(7L));
    mvc.perform(
            put("/api/translation-locales")
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\"en\",\"fr\",\"fr-CA\",\"ja\"]"))
        .andExpect(status().isOk());
    var order = org.mockito.Mockito.inOrder(settings, locales, repositories, repositoryService);
    order.verify(settings).watchLocaleTags();
    order.verify(locales).findByBcp47Tag("en");
    order.verify(locales).findByBcp47Tag("fr");
    order.verify(locales).findByBcp47Tag("fr-CA");
    order.verify(locales).findByBcp47Tag("ja");
    order.verify(repositories).findIdsInheritingTargetLocales();
    order.verify(repositories).findNoGraphById(7L);
    order
        .verify(repositoryService)
        .updateRepositoryTargetLocales(repository, Set.of("fr", "fr-CA", "ja"));
    order.verify(settings).saveLocaleTags(List.of("en", "fr", "fr-CA", "ja"));
    assertThat(repository.isTargetLocalesOverride()).isFalse();
    verify(targetLocales.history)
        .record(
            org.mockito.ArgumentMatchers.eq("REPOSITORY"),
            org.mockito.ArgumentMatchers.eq(7L),
            org.mockito.ArgumentMatchers.eq("GLOBAL_LOCALES_INHERITED"),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.argThat(
                value -> {
                  Map<?, ?> snapshot = (Map<?, ?>) value;
                  return snapshot.containsKey("targetLocaleTags")
                      && snapshot.get("targetLocaleTags") == null
                      && snapshot
                          .get("effectiveTargetLocaleTags")
                          .equals(List.of("fr", "fr-CA", "ja"));
                }));
    verify(targetLocales.history)
        .record(
            "TRANSLATION_LOCALES",
            null,
            "GLOBAL_LOCALES_UPDATED",
            Map.of("targetLocaleTags", List.of()),
            Map.of("targetLocaleTags", List.of("en", "fr", "fr-CA", "ja")));
  }

  @Test
  public void legacyLocaleUpdatesRecordHistoryButAtomicFacadeVariantDoesNot() throws Exception {
    targetLocales.updateOverrideWithoutHistory(7L, List.of("ja"));
    verifyNoInteractions(targetLocales.history);
    targetLocales.updateTargetLocales(7L, List.of("ja"));
    verify(targetLocales.history)
        .record(
            org.mockito.ArgumentMatchers.eq("REPOSITORY"),
            org.mockito.ArgumentMatchers.eq(7L),
            org.mockito.ArgumentMatchers.eq("TARGET_LOCALES_UPDATED"),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.eq(
                Map.of(
                    "targetLocaleTags",
                    List.of("ja"),
                    "effectiveTargetLocaleTags",
                    List.of("ja"))));
  }

  @Test
  public void globalUpdateRollsBackEarlierRepositoryChangesOnACheckedFailure() throws Exception {
    var dataSource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:global-target-locales-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(dataSource);
    try {
      jdbc.execute("create table target_change_marker (id bigint primary key)");
      jdbc.update("insert into target_change_marker values (1)");
      Repository first = new Repository();
      first.setId(1L);
      first.setSourceLocale(catalog.get("en"));
      repository.setTargetLocalesOverride(false);
      when(repositories.findIdsInheritingTargetLocales()).thenReturn(List.of(1L, 7L));
      when(repositories.findNoGraphById(1L)).thenReturn(Optional.of(first));
      doAnswer(
              invocation -> {
                jdbc.update("delete from target_change_marker");
                return null;
              })
          .when(repositoryService)
          .updateRepositoryTargetLocales(first, Set.of("ja"));
      org.mockito.Mockito.doThrow(new RepositoryLocaleCreationException("Could not add locale"))
          .when(repositoryService)
          .updateRepositoryTargetLocales(repository, Set.of("ja"));
      var transactions = new TransactionInterceptor();
      transactions.setTransactionManager(new DataSourceTransactionManager(dataSource));
      transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
      var proxy = new ProxyFactory(targetLocales);
      proxy.setProxyTargetClass(true);
      proxy.addAdvice(transactions);
      var transactionalMvc =
          MockMvcBuilders.standaloneSetup(
                  new GlobalTranslationLocalesWS((RepositoryTargetLocalesService) proxy.getProxy()))
              .build();

      transactionalMvc
          .perform(
              put("/api/translation-locales")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("[\"ja\"]"))
          .andExpect(status().isBadRequest());

      assertThat(jdbc.queryForObject("select count(*) from target_change_marker", Integer.class))
          .isEqualTo(1);
      org.mockito.Mockito.verify(settings, org.mockito.Mockito.never())
          .saveLocaleTags(org.mockito.ArgumentMatchers.anyList());
    } finally {
      jdbc.execute("shutdown");
    }
  }
}
