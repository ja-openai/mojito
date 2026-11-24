package com.box.l10n.mojito.service.oaitranslate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.ContextSource;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mockito;

public class AiTranslateAutomationConfigServiceTest {

  private final AiTranslateAutomationConfigRepository repository =
      Mockito.mock(AiTranslateAutomationConfigRepository.class);
  private final RepositoryRepository repositories = Mockito.mock(RepositoryRepository.class);
  private final LocaleService locales = Mockito.mock(LocaleService.class);
  private final AiTranslateConfigurationProperties properties =
      new AiTranslateConfigurationProperties();

  private final AiTranslateAutomationConfigService service =
      new AiTranslateAutomationConfigService(
          repository, new ObjectMapper(), repositories, locales, properties);

  @Before
  public void setUp() {
    org.springframework.test.util.ReflectionTestUtils.setField(
        service,
        "translationLocaleSettings",
        Mockito.mock(com.box.l10n.mojito.service.repository.TranslationLocaleSettingsStore.class));
    org.springframework.test.util.ReflectionTestUtils.setField(
        service,
        "history",
        Mockito.mock(com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.class));
    stubConfig(new AiTranslateAutomationConfigEntity());
  }

  @Test
  public void localeMembershipChangesInvalidateTheAutomationWatermarkWithoutChangingPolicy() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    ZonedDateTime previous = ZonedDateTime.now().minusDays(1);
    entity.setLastModifiedDate(previous);
    entity.setRepositoryIdsJson("[7]");
    entity.setExcludedLocaleTagsByRepositoryIdJson("{\"7\":[\"fr\"]}");
    stubConfig(entity);

    service.markTranslationLocalesChanged();

    assertTrue(entity.getLastModifiedDate().isAfter(previous));
    assertEquals("[7]", entity.getRepositoryIdsJson());
    assertEquals("{\"7\":[\"fr\"]}", entity.getExcludedLocaleTagsByRepositoryIdJson());
    verify(repository).findAllByOrderByIdAsc();
    verify(repository).save(entity);
  }

  @Test
  public void localeMembershipDoesNotRequireAutomationToHaveBeenConfigured() {
    when(repository.findAllByOrderByIdAsc()).thenReturn(List.of());
    service.markTranslationLocalesChanged();
    verify(repository, never()).save(any());
  }

  @Test
  public void contextHistoryCapturesThePreviousOverrideAndCanBeOwnedByTheAtomicFacade()
      throws Exception {
    var history =
        Mockito.mock(com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.class);
    org.springframework.test.util.ReflectionTestUtils.setField(service, "history", history);
    addRepository(7L);
    service.updateRepositoryContext(7L, "NONE");
    verify(history)
        .record(
            "REPOSITORY",
            7L,
            "TRANSLATION_CONTEXT_UPDATED",
            java.util.Collections.singletonMap("contextMode", null),
            Map.of("contextMode", "NONE"));
    Mockito.clearInvocations(history);
    service.updateRepositoryContextWithoutHistory(7L, "ASSET");
    verifyNoInteractions(history);
  }

  @Test
  public void updateConfigStoresOneRepositoryScopeMode() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setRepositoryIdsJson("[4,2]");
    stubConfig(entity);

    AiTranslateAutomationConfigService.Config updated =
        service.updateConfig(
            new AiTranslateAutomationConfigService.Config(
                true,
                Arrays.asList(99L, 2L, 99L, null),
                Arrays.asList(7L, 3L, 7L, null),
                0,
                " 0 0 * * * ? ",
                Map.of()));

    verify(repository).save(entity);
    assertEquals("[2,99]", entity.getRepositoryIdsJson());
    assertEquals("[]", entity.getExcludedRepositoryIdsJson());
    assertEquals(List.of(2L, 99L), updated.repositoryIds());
    assertEquals(List.of(), updated.excludedRepositoryIds());
    assertEquals(1, updated.sourceTextMaxCountPerLocale());
    assertEquals("0 0 * * * ?", updated.cronExpression());
  }

  @Test
  public void updateConfigStoresExclusionsWhenIncludedRepositoriesAreEmpty() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setRepositoryIdsJson("[4,2]");
    stubConfig(entity);

    AiTranslateAutomationConfigService.Config updated =
        service.updateConfig(
            new AiTranslateAutomationConfigService.Config(
                true, List.of(), Arrays.asList(7L, 3L, 7L, null), 100, null, Map.of()));

    verify(repository).save(entity);
    assertEquals("[]", entity.getRepositoryIdsJson());
    assertEquals("[3,7]", entity.getExcludedRepositoryIdsJson());
    assertEquals(List.of(), updated.repositoryIds());
    assertEquals(List.of(3L, 7L), updated.excludedRepositoryIds());
  }

  @Test
  public void seededConfigDefaultsToNoLocaleExclusionsOrContextOverrides() {
    assertEquals(Map.of(), service.getConfig().excludedLocaleTagsByRepositoryId());
    assertEquals(Map.of(), service.getConfig().relatedStringsTypeByRepositoryId());
    assertEquals(100, service.getConfig().sourceTextMaxCountPerLocale());
  }

  @Test
  public void rejectsMissingOrDuplicateSingletonInsteadOfCreatingOrChoosingARow() throws Exception {
    addRepository(7L);
    for (List<AiTranslateAutomationConfigEntity> rows :
        List.of(
            List.<AiTranslateAutomationConfigEntity>of(),
            List.of(
                new AiTranslateAutomationConfigEntity(),
                new AiTranslateAutomationConfigEntity()))) {
      when(repository.findAllByOrderByIdAsc()).thenReturn(rows);
      assertTrue(
          assertThrows(IllegalStateException.class, service::getConfig)
              .getMessage()
              .contains("found " + rows.size()));
      assertThrows(IllegalStateException.class, service::getLastModifiedDate);
      assertThrows(IllegalStateException.class, () -> service.updateConfig(config(Map.of())));
      assertThrows(IllegalStateException.class, () -> service.getRepositoryContext(7L));
      assertThrows(IllegalStateException.class, () -> service.updateRepositoryContext(7L, "ASSET"));
    }
    verify(repository, never()).save(any());
  }

  @Test
  public void normalizesAndPersistsRepositoryContextModes() throws Exception {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    stubConfig(entity);
    for (long id : List.of(7L, 8L, 9L, 10L)) {
      addRepository(id);
    }
    service.updateRepositoryContext(7L, " asset ");
    service.updateRepositoryContext(8L, "id_prefix");
    service.updateRepositoryContext(9L, " usages ");
    service.updateRepositoryContext(10L, "none");

    assertEquals(
        Map.of(7L, "ASSET", 8L, "ID_PREFIX", 9L, "USAGES", 10L, "NONE"),
        service.getConfig().relatedStringsTypeByRepositoryId());
    assertEquals(
        "{\"7\":\"ASSET\",\"8\":\"ID_PREFIX\",\"9\":\"USAGES\",\"10\":\"NONE\"}",
        entity.getRelatedStringsTypeByRepositoryIdJson());
    assertNotNull(entity.getLastModifiedDate());
  }

  @Test
  public void contextResponseDistinguishesRepositoryDeploymentAndBuiltInDefaults()
      throws Exception {
    Repository selected = addRepository(7L);
    selected.setName("example-project");
    assertEquals(
        new AiTranslateAutomationConfigService.RepositoryContext(
            null, "USAGES", ContextSource.DEFAULT, "USAGES", ContextSource.DEFAULT),
        service.getRepositoryContext(7L));
    properties.setRelatedStringsTypeByRepository(Map.of("example-project", "ID_PREFIX"));
    assertEquals(
        new AiTranslateAutomationConfigService.RepositoryContext(
            null, "ID_PREFIX", ContextSource.DEPLOYMENT, "ID_PREFIX", ContextSource.DEPLOYMENT),
        service.getRepositoryContext(7L));
    assertEquals(
        new AiTranslateAutomationConfigService.RepositoryContext(
            "NONE", "ID_PREFIX", ContextSource.DEPLOYMENT, "NONE", ContextSource.REPOSITORY),
        service.updateRepositoryContext(7L, "NONE"));
    assertEquals(
        new AiTranslateAutomationConfigService.RepositoryContext(
            null, "ID_PREFIX", ContextSource.DEPLOYMENT, "ID_PREFIX", ContextSource.DEPLOYMENT),
        service.updateRepositoryContext(7L, null));
  }

  @Test
  public void contextSaveAndResetPreserveOtherRepositoryAndSchedulerSettings() throws Exception {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setEnabled(true);
    entity.setRepositoryIdsJson("[7]");
    entity.setExcludedRepositoryIdsJson("[9]");
    entity.setExcludedLocaleTagsByRepositoryIdJson("{\"7\":[\"fr\"]}");
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"8\":\"NONE\"}");
    entity.setSourceTextMaxCountPerLocale(42);
    entity.setCronExpression("0 0 * * * ?");
    ZonedDateTime before = ZonedDateTime.parse("2020-01-01T00:00:00Z");
    entity.setLastModifiedDate(before);
    stubConfig(entity);
    addRepository(7L);
    service.updateRepositoryContext(7L, "ASSET");
    assertEquals(
        Map.of(7L, "ASSET", 8L, "NONE"), service.getConfig().relatedStringsTypeByRepositoryId());
    service.updateRepositoryContext(7L, null);
    assertEquals(Map.of(8L, "NONE"), service.getConfig().relatedStringsTypeByRepositoryId());
    assertTrue(entity.isEnabled());
    assertEquals("[7]", entity.getRepositoryIdsJson());
    assertEquals("[9]", entity.getExcludedRepositoryIdsJson());
    assertEquals("{\"7\":[\"fr\"]}", entity.getExcludedLocaleTagsByRepositoryIdJson());
    assertEquals(42, entity.getSourceTextMaxCountPerLocale());
    assertEquals("0 0 * * * ?", entity.getCronExpression());
    assertTrue(entity.getLastModifiedDate().isAfter(before));
  }

  @Test
  public void unchangedContextDoesNotWriteOrAdvanceEligibilityTimestamp() throws Exception {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    ZonedDateTime modified = ZonedDateTime.parse("2020-01-01T00:00:00Z");
    entity.setLastModifiedDate(modified);
    stubConfig(entity);
    addRepository(7L);
    addRepository(8L);
    service.updateRepositoryContext(7L, " asset ");
    service.updateRepositoryContext(8L, null);
    assertEquals(modified, service.getLastModifiedDate());
    verify(repository, never()).save(any());
  }

  @Test
  public void omittedAndEqualAutomationContextMapsPreserveSavedRules() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    stubConfig(entity);
    Map<Long, String> saved = Map.of(7L, "ASSET");
    assertEquals(saved, service.updateConfig(config(Map.of())).relatedStringsTypeByRepositoryId());
    assertEquals(
        saved, service.updateConfig(contextConfig(saved)).relatedStringsTypeByRepositoryId());
    assertEquals("{\"7\":\"ASSET\"}", entity.getRelatedStringsTypeByRepositoryIdJson());
  }

  @Test
  public void differingLegacyContextMapsRejectTheWholeAutomationUpdate() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    stubConfig(entity);
    for (Map<Long, String> stale :
        List.of(Map.<Long, String>of(), Map.of(7L, "NONE"), Map.of(8L, "ASSET"))) {
      assertThrows(
          RepositoryTranslationContextConflictException.class,
          () -> service.updateConfig(contextConfig(stale)));
    }
    assertEquals("{\"7\":\"ASSET\"}", entity.getRelatedStringsTypeByRepositoryIdJson());
    assertEquals(false, entity.isEnabled());
    assertNull(entity.getRepositoryIdsJson());
    verify(repository, never()).save(any());
  }

  @Test
  public void rejectsContextChangesForUnknownOrDeletedRepositories() {
    assertThrows(
        RepositoryWithIdNotFoundException.class,
        () -> service.updateRepositoryContext(7L, "ASSET"));
    Repository deleted = addRepository(7L);
    deleted.setDeleted(true);
    assertThrows(
        RepositoryWithIdNotFoundException.class, () -> service.updateRepositoryContext(7L, null));
    assertThrows(RepositoryWithIdNotFoundException.class, () -> service.getRepositoryContext(7L));
    verify(repository, never()).save(any());
  }

  @Test
  public void rejectsInvalidContextModesWithoutChangingSavedConfiguration() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    stubConfig(entity);
    addRepository(7L);
    for (String invalid : List.of("unknown", " ", "")) {
      assertThrows(
          IllegalArgumentException.class, () -> service.updateRepositoryContext(7L, invalid));
    }
    assertEquals("{\"7\":\"ASSET\"}", entity.getRelatedStringsTypeByRepositoryIdJson());
    verify(repository, never()).save(any());
  }

  @Test
  public void resolvesSavedContextByRepositoryWithoutLeakingAcrossRepositories() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    stubConfig(entity);
    Repository first = addRepository(7L);
    first.setName("repository-a");
    Repository second = addRepository(8L);
    second.setName("repository-b");
    when(repositories.findByName(first.getName())).thenReturn(first);
    when(repositories.findByName(second.getName())).thenReturn(second);

    assertEquals("ASSET", service.resolveRelatedStringsType("repository-a", null));
    assertEquals("ASSET", service.resolveRelatedStringsType("repository-a", " "));
    assertEquals("USAGES", service.resolveRelatedStringsType("repository-b", null));
    assertEquals("USAGES", service.resolveRelatedStringsType("unknown-repository", null));
    assertEquals("NONE", service.resolveRelatedStringsType(service.getConfig(), first, " none "));
    assertEquals("USAGES", service.resolveRelatedStringsType(service.getConfig(), first, "USAGES"));
  }

  @Test
  public void explicitContextDoesNotLoadRepositoryOrSavedConfiguration() {
    assertEquals("NONE", service.resolveRelatedStringsType("repository-a", " none "));
    assertEquals("USAGES", service.resolveRelatedStringsType("repository-a", "USAGES"));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.resolveRelatedStringsType("repository-a", "unknown"));
    verifyNoInteractions(repository, repositories);
  }

  @Test
  public void savedContextPrecedesDeploymentFallbackAndSnapshotDoesNotReloadConfig() {
    properties.setRelatedStringsTypeByRepository(
        Map.of("repository-a", "ID_PREFIX", "repository-b", "NONE"));
    Repository first = new Repository();
    first.setId(7L);
    first.setName("repository-a");
    var config = contextConfig(Map.of(7L, "ASSET"));

    assertEquals("ASSET", service.resolveRelatedStringsType(config, first, null));
    assertEquals(
        "ID_PREFIX", service.resolveRelatedStringsType(contextConfig(Map.of()), first, null));
    assertEquals("USAGES", service.resolveRelatedStringsType(config, first, "USAGES"));
    verifyNoInteractions(repository, repositories);
    assertEquals("NONE", service.resolveRelatedStringsType("repository-b", null));
    verify(repository, never()).findAllByOrderByIdAsc();
  }

  @Test
  public void normalizesLocaleTagsAndKeepsRepositoryScopesSeparate() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    stubConfig(entity);
    addRepository(7L);
    addRepository(8L);
    addLocale("fr-FR", "FR-fr");
    addLocale("ja-JP");

    var updated =
        service.updateConfig(
            config(Map.of(7L, List.of("ja-JP", " FR-fr ", "fr-FR"), 8L, List.of("fr-FR"))));

    assertEquals(
        Map.of(7L, List.of("fr-FR", "ja-JP"), 8L, List.of("fr-FR")),
        updated.excludedLocaleTagsByRepositoryId());
    assertEquals(
        "{\"7\":[\"fr-FR\",\"ja-JP\"],\"8\":[\"fr-FR\"]}",
        entity.getExcludedLocaleTagsByRepositoryIdJson());
    assertEquals(
        updated.excludedLocaleTagsByRepositoryId(),
        service.getConfig().excludedLocaleTagsByRepositoryId());
    verify(repository).save(entity);
  }

  @Test
  public void canonicalLanguageDoesNotExpandToRegionalLocales() {
    addRepository(7L);
    addLocale("fr");
    assertEquals(
        Map.of(7L, List.of("fr")),
        service.updateConfig(config(Map.of(7L, List.of("fr")))).excludedLocaleTagsByRepositoryId());
  }

  @Test
  public void missingMapPreservesPolicyForOlderClientsAndEmptyMapClearsIt() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setExcludedLocaleTagsByRepositoryIdJson("{\"7\":[\"fr-FR\"]}");
    stubConfig(entity);

    assertEquals(
        Map.of(7L, List.of("fr-FR")),
        service.updateConfig(config(null)).excludedLocaleTagsByRepositoryId());
    assertEquals("{\"7\":[\"fr-FR\"]}", entity.getExcludedLocaleTagsByRepositoryIdJson());
    assertEquals(
        Map.of(), service.updateConfig(config(Map.of())).excludedLocaleTagsByRepositoryId());
    assertEquals("{}", entity.getExcludedLocaleTagsByRepositoryIdJson());
  }

  @Test
  public void emptyLocaleListRemovesRepositoryExclusion() {
    addRepository(7L);
    assertEquals(
        Map.of(),
        service.updateConfig(config(Map.of(7L, List.of()))).excludedLocaleTagsByRepositoryId());
  }

  @Test
  public void unchangedStaleRepositoryRuleCanBePreservedOrRemovedButNotChanged() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setExcludedLocaleTagsByRepositoryIdJson("{\"7\":[\"fr-FR\"]}");
    stubConfig(entity);
    Map<Long, List<String>> savedRule = Map.of(7L, List.of("fr-FR"));

    assertEquals(
        savedRule, service.updateConfig(config(savedRule)).excludedLocaleTagsByRepositoryId());
    Repository deleted = addRepository(7L);
    deleted.setDeleted(true);
    assertEquals(
        savedRule, service.updateConfig(config(savedRule)).excludedLocaleTagsByRepositoryId());
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(config(Map.of(7L, List.of("ja-JP")))));
    assertEquals(
        Map.of(), service.updateConfig(config(Map.of())).excludedLocaleTagsByRepositoryId());
  }

  @Test
  public void rejectsMissingAndDeletedRepositories() {
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(config(Map.of(7L, List.of("fr-FR")))));
    Repository deleted = addRepository(7L);
    deleted.setDeleted(true);
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(config(Map.of(7L, List.of("fr-FR")))));
    verify(repository, never()).save(any());
  }

  @Test
  public void rejectsUnknownAndBlankLocalesWithoutChangingSavedConfig() {
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    entity.setExcludedLocaleTagsByRepositoryIdJson("{\"7\":[\"ja-JP\"]}");
    stubConfig(entity);
    addRepository(7L);
    addLocale("fr-FR");

    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(config(Map.of(7L, List.of("fr-FR", "unknown")))));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(config(Map.of(7L, List.of(" ")))));
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(config(Map.of(7L, Arrays.asList("fr-FR", null)))));
    Map<Long, List<String>> nullList = new HashMap<>();
    nullList.put(7L, null);
    assertThrows(IllegalArgumentException.class, () -> service.updateConfig(config(nullList)));

    assertEquals("{\"7\":[\"ja-JP\"]}", entity.getExcludedLocaleTagsByRepositoryIdJson());
    verify(repository, never()).save(any());
  }

  @Test
  public void exposesSavedConfigModificationDate() {
    assertNull(service.getLastModifiedDate());
    AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
    ZonedDateTime modified = ZonedDateTime.parse("2026-09-23T12:00:00Z");
    entity.setLastModifiedDate(modified);
    stubConfig(entity);
    assertEquals(modified, service.getLastModifiedDate());
  }

  private void stubConfig(AiTranslateAutomationConfigEntity entity) {
    when(repository.findAllByOrderByIdAsc()).thenReturn(List.of(entity));
  }

  private Repository addRepository(Long id) {
    Repository repo = new Repository();
    repo.setId(id);
    repo.setName("repository-" + id);
    when(repositories.findNoGraphById(id)).thenReturn(Optional.of(repo));
    return repo;
  }

  private void addLocale(String canonicalTag, String... aliases) {
    Locale locale = new Locale();
    locale.setBcp47Tag(canonicalTag);
    when(locales.findByBcp47Tag(canonicalTag)).thenReturn(locale);
    for (String alias : aliases) {
      when(locales.findByBcp47Tag(alias)).thenReturn(locale);
    }
  }

  private AiTranslateAutomationConfigService.Config config(
      Map<Long, List<String>> localeExclusions) {
    return new AiTranslateAutomationConfigService.Config(
        true, List.of(), List.of(), 100, null, localeExclusions);
  }

  private AiTranslateAutomationConfigService.Config contextConfig(Map<Long, String> contextModes) {
    return new AiTranslateAutomationConfigService.Config(
        true, List.of(), List.of(), 100, null, Map.of(), contextModes);
  }
}
