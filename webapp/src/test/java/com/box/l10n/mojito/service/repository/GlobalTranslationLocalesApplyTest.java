package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.rest.repository.GlobalTranslationLocalesWS;
import com.box.l10n.mojito.service.glossary.GlossaryRepository;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.List;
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

public class GlobalTranslationLocalesApplyTest {
  private static final String PATH = "/api/translation-locales/apply";
  private final RepositoryRepository repositories = mock(RepositoryRepository.class);
  private final LocaleService locales = mock(LocaleService.class);
  private final RepositoryService repositoryService = mock(RepositoryService.class);
  private final TranslationLocaleSettingsStore settings =
      mock(TranslationLocaleSettingsStore.class);
  private final GlossaryRepository glossaries = mock(GlossaryRepository.class);
  private final RepositoryTargetLocalesService service =
      new RepositoryTargetLocalesService(
          repositories, locales, repositoryService, settings, glossaries);
  private Repository first;
  private Repository second;
  private MockMvc mvc;

  @Before
  public void setup() {
    service.history =
        mock(com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.class);
    first = repository(1L, "First repository", "fr");
    second = repository(7L, "Second repository", "en");
    when(settings.watchLocaleTags()).thenReturn(List.of("en", "fr", "ja"));
    when(glossaries.findBackingRepositoryIds()).thenReturn(List.of());
    mvc = MockMvcBuilders.standaloneSetup(new GlobalTranslationLocalesWS(service)).build();
  }

  @Test
  public void appliesTheSavedListToOnlySelectedRepositoriesInSortedLockOrder() throws Exception {
    Repository unselected = repository(9L, "Unselected repository", "en");

    mvc.perform(
            post(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"repositoryIds\":[7,1,7]}"))
        .andExpect(status().isOk())
        .andExpect(
            content()
                .json("{\"repositoryIds\":[1,7],\"globalLocaleTags\":[\"en\",\"fr\",\"ja\"]}"));

    var order = inOrder(settings, glossaries, repositories, repositoryService);
    order.verify(settings).watchLocaleTags();
    order.verify(glossaries).findBackingRepositoryIds();
    order.verify(repositories).findNoGraphById(1L);
    order.verify(repositories).findNoGraphById(7L);
    order.verify(repositoryService).updateRepositoryTargetLocales(first, Set.of("en", "ja"));
    order.verify(repositories).save(first);
    order.verify(repositoryService).updateRepositoryTargetLocales(second, Set.of("fr", "ja"));
    order.verify(repositories).save(second);
    assertThat(first.isTargetLocalesOverride()).isFalse();
    assertThat(second.isTargetLocalesOverride()).isFalse();
    assertThat(unselected.isTargetLocalesOverride()).isTrue();
    verify(repositories, never()).findNoGraphById(9L);
    verify(repositories, never()).findIdsInheritingTargetLocales();
    verify(settings, never()).saveLocaleTags(any());
    verifyNoInteractions(locales);
    verify(service.history)
        .record(
            "TRANSLATION_LOCALES",
            null,
            "GLOBAL_LOCALES_APPLIED",
            java.util.Map.of(
                "repositoryIds", List.of(), "targetLocaleTags", List.of("en", "fr", "ja")),
            java.util.Map.of(
                "repositoryIds", List.of(1L, 7L), "targetLocaleTags", List.of("en", "fr", "ja")));
    for (long id : List.of(1L, 7L)) {
      verify(service.history)
          .record(
              org.mockito.ArgumentMatchers.eq("REPOSITORY"),
              org.mockito.ArgumentMatchers.eq(id),
              org.mockito.ArgumentMatchers.eq("GLOBAL_LOCALES_APPLIED"),
              org.mockito.ArgumentMatchers.any(),
              org.mockito.ArgumentMatchers.argThat(
                  value -> {
                    java.util.Map<?, ?> snapshot = (java.util.Map<?, ?>) value;
                    return snapshot.containsKey("targetLocaleTags")
                        && snapshot.get("targetLocaleTags") == null;
                  }));
    }
  }

  @Test
  public void unchangedMembershipStillSwitchesToInheritance() throws Exception {
    when(settings.watchLocaleTags()).thenReturn(List.of("en"));
    mvc.perform(
            post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"repositoryIds\":[7]}"))
        .andExpect(status().isOk());
    assertThat(second.isTargetLocalesOverride()).isFalse();
    verify(repositories).save(second);
    verifyNoInteractions(repositoryService);
  }

  @Test
  public void bulkSummaryDoesNotRecordRepositoriesThatAlreadyInheritTheSameList() throws Exception {
    second.setTargetLocalesOverride(false);
    when(settings.watchLocaleTags()).thenReturn(List.of("en"));
    mvc.perform(
            post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"repositoryIds\":[7]}"))
        .andExpect(status().isOk());
    verify(service.history, never())
        .record(
            org.mockito.ArgumentMatchers.eq("TRANSLATION_LOCALES"),
            org.mockito.ArgumentMatchers.isNull(),
            org.mockito.ArgumentMatchers.anyString(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any());
    verifyNoInteractions(repositoryService);
  }

  @Test
  public void anEmptySavedGlobalListExplicitlyRemovesSelectedTargets() throws Exception {
    addLocale(second, "fr", root(second));
    when(settings.watchLocaleTags()).thenReturn(List.of());

    mvc.perform(
            post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"repositoryIds\":[7]}"))
        .andExpect(status().isOk())
        .andExpect(content().json("{\"repositoryIds\":[7],\"globalLocaleTags\":[]}"));

    verify(repositoryService).updateRepositoryTargetLocales(second, Set.of());
    assertThat(second.isTargetLocalesOverride()).isFalse();
  }

  @Test
  public void rejectsMissingEmptyAndInvalidSelectionsInsteadOfBroadeningTheOperation()
      throws Exception {
    for (String body :
        List.of(
            "{}",
            "null",
            "{\"repositoryIds\":null}",
            "{\"repositoryIds\":[]}",
            "{\"repositoryIds\":[null]}",
            "{\"repositoryIds\":[0]}",
            "{\"repositoryIds\":[-1]}",
            "{\"repositoryIds\":[1.5]}",
            "{\"repositoryIds\":[\"7\"]}",
            "{\"repositoryIds\":[9223372036854775808]}")) {
      mvc.perform(post(PATH).contentType(MediaType.APPLICATION_JSON).content(body))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(repositoryService, repositories, glossaries);
  }

  @Test
  public void rejectsHiddenAndGlossaryRepositoriesBeforeChangingAnySelectedRepository()
      throws Exception {
    second.setHidden(true);
    mvc.perform(
            post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"repositoryIds\":[1,7]}"))
        .andExpect(status().isBadRequest())
        .andExpect(
            content().string(containsString("Second repository must use its own locale list")));
    second.setHidden(false);
    when(glossaries.findBackingRepositoryIds()).thenReturn(List.of(7L));
    mvc.perform(
            post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"repositoryIds\":[1,7]}"))
        .andExpect(status().isBadRequest());
    verifyNoInteractions(repositoryService);
    verify(repositories, never()).save(any());
    assertThat(first.isTargetLocalesOverride()).isTrue();
    assertThat(second.isTargetLocalesOverride()).isTrue();
  }

  @Test
  public void missingAndDeletedRepositoriesRejectTheWholeSelection() throws Exception {
    mvc.perform(
            post(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"repositoryIds\":[1,99]}"))
        .andExpect(status().isNotFound());
    second.setDeleted(true);
    mvc.perform(
            post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"repositoryIds\":[1,7]}"))
        .andExpect(status().isNotFound());
    verifyNoInteractions(repositoryService);
    verify(repositories, never()).save(any());
    assertThat(first.isTargetLocalesOverride()).isTrue();
  }

  @Test
  public void validatesEveryRetainedParentBeforeChangingAnyRepository() throws Exception {
    RepositoryLocale french = addLocale(second, "fr", root(second));
    addLocale(second, "fr-CA", french);
    when(settings.watchLocaleTags()).thenReturn(List.of("fr-CA", "ja"));

    mvc.perform(
            post(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"repositoryIds\":[1,7]}"))
        .andExpect(status().isBadRequest())
        .andExpect(content().string(containsString("Keep fr selected or remove fr-CA too.")));

    verifyNoInteractions(repositoryService);
    verify(repositories, never()).save(any());
    assertThat(first.isTargetLocalesOverride()).isTrue();
    assertThat(second.isTargetLocalesOverride()).isTrue();
  }

  @Test
  public void checkedFailureRollsBackEarlierMembershipAndOverrideUpdates() throws Exception {
    var dataSource =
        new DriverManagerDataSource(
            "jdbc:hsqldb:mem:apply-global-locales-" + UUID.randomUUID(), "sa", "");
    var jdbc = new JdbcTemplate(dataSource);
    try {
      jdbc.execute("create table membership_marker (id bigint primary key)");
      jdbc.execute("create table policy_marker (id bigint primary key, locale_override boolean)");
      jdbc.update("insert into membership_marker values (1)");
      jdbc.update("insert into policy_marker values (1, true)");
      doAnswer(
              invocation -> {
                jdbc.update("delete from membership_marker");
                return null;
              })
          .when(repositoryService)
          .updateRepositoryTargetLocales(first, Set.of("en", "ja"));
      when(repositories.save(first))
          .thenAnswer(
              invocation -> {
                jdbc.update("update policy_marker set locale_override = false where id = 1");
                return first;
              });
      doThrow(new RepositoryLocaleCreationException("Could not add locale"))
          .when(repositoryService)
          .updateRepositoryTargetLocales(second, Set.of("fr", "ja"));
      var transactions = new TransactionInterceptor();
      transactions.setTransactionManager(new DataSourceTransactionManager(dataSource));
      transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
      var proxy = new ProxyFactory(service);
      proxy.setProxyTargetClass(true);
      proxy.addAdvice(transactions);
      var transactionalMvc =
          MockMvcBuilders.standaloneSetup(
                  new GlobalTranslationLocalesWS((RepositoryTargetLocalesService) proxy.getProxy()))
              .build();

      transactionalMvc
          .perform(
              post(PATH)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"repositoryIds\":[7,1]}"))
          .andExpect(status().isBadRequest());

      assertThat(jdbc.queryForObject("select count(*) from membership_marker", Integer.class))
          .isEqualTo(1);
      assertThat(
              jdbc.queryForObject(
                  "select locale_override from policy_marker where id = 1", Boolean.class))
          .isTrue();
    } finally {
      jdbc.execute("shutdown");
    }
  }

  private Repository repository(long id, String name, String sourceTag) {
    Repository repository = new Repository();
    repository.setId(id);
    repository.setName(name);
    repository.setTargetLocalesOverride(true);
    repository.setSourceLocale(locale(sourceTag));
    addLocale(repository, sourceTag, null);
    when(repositories.findNoGraphById(id)).thenReturn(Optional.of(repository));
    return repository;
  }

  private Locale locale(String tag) {
    Locale locale = new Locale();
    locale.setBcp47Tag(tag);
    return locale;
  }

  private RepositoryLocale addLocale(Repository repository, String tag, RepositoryLocale parent) {
    RepositoryLocale locale = new RepositoryLocale(repository, locale(tag), true, parent);
    repository.getRepositoryLocales().add(locale);
    return locale;
  }

  private RepositoryLocale root(Repository repository) {
    return repository.getRepositoryLocales().stream()
        .filter(locale -> locale.getParentLocale() == null)
        .findFirst()
        .orElseThrow();
  }
}
