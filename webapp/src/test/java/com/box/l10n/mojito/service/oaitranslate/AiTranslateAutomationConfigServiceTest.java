package com.box.l10n.mojito.service.oaitranslate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.locale.LocaleService;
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

  private final AiTranslateAutomationConfigEntity entity = new AiTranslateAutomationConfigEntity();
  private final AiTranslateAutomationConfigRepository repository =
      Mockito.mock(AiTranslateAutomationConfigRepository.class);
  private final RepositoryRepository repositories = Mockito.mock(RepositoryRepository.class);
  private final LocaleService locales = Mockito.mock(LocaleService.class);
  private final RepositoryAiTranslateRecommendationRepository recommendationRepository =
      Mockito.mock(RepositoryAiTranslateRecommendationRepository.class);
  private final AiTranslateRecommendationService recommendations =
      Mockito.mock(AiTranslateRecommendationService.class);

  private final AiTranslateAutomationConfigService service =
      new AiTranslateAutomationConfigService(
          repository,
          new ObjectMapper(),
          repositories,
          locales,
          recommendationRepository,
          recommendations);

  @Before
  public void setUp() {
    when(repository.findFirstByOrderByIdAsc()).thenReturn(entity);
  }

  @Test
  public void updateConfigStoresOneRepositoryScopeMode() {
    entity.setRepositoryIdsJson("[4,2]");

    AiTranslateAutomationConfigService.Config updated =
        service.updateConfig(
            new AiTranslateAutomationConfigService.Config(
                true,
                Arrays.asList(99L, 2L, 99L, null),
                Arrays.asList(7L, 3L, 7L, null),
                0,
                " 0 0 * * * ? ",
                Map.of(),
                null,
                null,
                null,
                null,
                null));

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
    entity.setRepositoryIdsJson("[4,2]");

    AiTranslateAutomationConfigService.Config updated =
        service.updateConfig(
            new AiTranslateAutomationConfigService.Config(
                true,
                List.of(),
                Arrays.asList(7L, 3L, 7L, null),
                100,
                null,
                Map.of(),
                null,
                null,
                null,
                null,
                null));

    verify(repository).save(entity);
    assertEquals("[]", entity.getRepositoryIdsJson());
    assertEquals("[3,7]", entity.getExcludedRepositoryIdsJson());
    assertEquals(List.of(), updated.repositoryIds());
    assertEquals(List.of(3L, 7L), updated.excludedRepositoryIds());
  }

  @Test
  public void readsDefaultsFromSeededConfig() {
    assertEquals(Map.of(), service.getConfig().excludedLocaleTagsByRepositoryId());
    assertEquals(Map.of(), service.getConfig().relatedStringsTypeByRepositoryId());
    assertEquals(AiTranslateDefaults.TRANSLATE_TYPE, service.getConfig().translateType());
  }

  @Test
  public void normalizesAndPersistsRepositoryContextModes() {
    addRepository(7L);
    addRepository(8L);
    addRepository(9L);
    addRepository(10L);

    var updated =
        service.updateConfig(
            contextConfig(Map.of(7L, " asset ", 8L, "id_prefix", 9L, " usages ", 10L, "none")));

    assertEquals(
        Map.of(7L, "ASSET", 8L, "ID_PREFIX", 9L, "USAGES", 10L, "NONE"),
        updated.relatedStringsTypeByRepositoryId());
    assertEquals(
        "{\"7\":\"ASSET\",\"8\":\"ID_PREFIX\",\"9\":\"USAGES\",\"10\":\"NONE\"}",
        entity.getRelatedStringsTypeByRepositoryIdJson());
    assertEquals(
        updated.relatedStringsTypeByRepositoryId(),
        service.getConfig().relatedStringsTypeByRepositoryId());
    verify(repository).save(entity);
  }

  @Test
  public void omittedContextMapPreservesSavedRulesAndEmptyMapClearsThem() {
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");

    assertEquals(
        Map.of(7L, "ASSET"),
        service.updateConfig(config(Map.of())).relatedStringsTypeByRepositoryId());
    assertEquals("{\"7\":\"ASSET\"}", entity.getRelatedStringsTypeByRepositoryIdJson());
    assertEquals(
        Map.of(), service.updateConfig(contextConfig(Map.of())).relatedStringsTypeByRepositoryId());
    assertEquals("{}", entity.getRelatedStringsTypeByRepositoryIdJson());
  }

  @Test
  public void unchangedUnavailableRepositoryContextCanBePreservedOrRemoved() {
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    Map<Long, String> saved = Map.of(7L, "ASSET");

    assertEquals(
        saved, service.updateConfig(contextConfig(saved)).relatedStringsTypeByRepositoryId());
    Repository deleted = addRepository(7L);
    deleted.setDeleted(true);
    assertEquals(
        saved, service.updateConfig(contextConfig(saved)).relatedStringsTypeByRepositoryId());
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(contextConfig(Map.of(7L, "NONE"))));
    assertEquals(
        Map.of(), service.updateConfig(contextConfig(Map.of())).relatedStringsTypeByRepositoryId());
  }

  @Test
  public void rejectsContextRulesForUnknownDeletedOrNullRepositoryIds() {
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(contextConfig(Map.of(7L, "ASSET"))));
    Repository deleted = addRepository(7L);
    deleted.setDeleted(true);
    assertThrows(
        IllegalArgumentException.class,
        () -> service.updateConfig(contextConfig(Map.of(7L, "ASSET"))));
    Map<Long, String> nullId = new HashMap<>();
    nullId.put(null, "ASSET");
    assertThrows(IllegalArgumentException.class, () -> service.updateConfig(contextConfig(nullId)));
    verify(repository, never()).save(any());
  }

  @Test
  public void rejectsInvalidContextModesWithoutChangingSavedConfiguration() {
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    addRepository(7L);

    for (String invalid : Arrays.asList("unknown", " ", "", null)) {
      Map<Long, String> invalidRule = new HashMap<>();
      invalidRule.put(7L, invalid);
      assertThrows(
          IllegalArgumentException.class, () -> service.updateConfig(contextConfig(invalidRule)));
    }

    assertEquals("{\"7\":\"ASSET\"}", entity.getRelatedStringsTypeByRepositoryIdJson());
    verify(repository, never()).save(any());
  }

  @Test
  public void resolvesSavedContextByRepositoryWithoutLeakingAcrossRepositories() {
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"ASSET\"}");
    entity.setRelatedStringsType("ID_PREFIX");
    Repository first = addRepository(7L);
    first.setName("repository-a");
    Repository second = addRepository(8L);
    second.setName("repository-b");
    when(repositories.findByName(first.getName())).thenReturn(first);
    when(repositories.findByName(second.getName())).thenReturn(second);

    assertEquals("ASSET", service.resolveRelatedStringsType("repository-a", null));
    assertEquals("ASSET", service.resolveRelatedStringsType("repository-a", " "));
    assertEquals("ID_PREFIX", service.resolveRelatedStringsType("repository-b", null));
    assertEquals("ID_PREFIX", service.resolveRelatedStringsType("unknown-repository", null));
    assertEquals("NONE", service.resolveRelatedStringsType("repository-a", " none "));
    assertEquals("USAGES", service.resolveRelatedStringsType("repository-a", "USAGES"));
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
  public void explicitPairAndInvalidInputsSkipRepositoryRecommendationLookup() {
    var repo = addRepository(7L);
    var config = service.getConfig();
    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_NEW", "NONE"),
        service.resolveModes(config, repo, " target_only_new ", " none "));
    for (String context : Arrays.asList("NONE", null)) {
      assertThrows(
          IllegalArgumentException.class,
          () -> service.resolveModes(config, repo, "invalid", context));
    }
    for (String prompt : Arrays.asList("TARGET_ONLY_NEW", null)) {
      assertThrows(
          IllegalArgumentException.class,
          () -> service.resolveModes(config, repo, prompt, "invalid"));
    }
    verifyNoInteractions(recommendationRepository, recommendations);
  }

  @Test
  public void missingComponentsUseRepositoryDefaultsIndependently() {
    var repo = addRepository(7L);
    var config = service.getConfig();
    var row = new RepositoryAiTranslateRecommendation(7L);
    row.setRecommendation("TARGET_ONLY_DOCUMENT_V1", "ASSET");
    when(recommendationRepository.findById(7L)).thenReturn(Optional.of(row));

    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_NEW", "ASSET"),
        service.resolveModes(config, repo, "TARGET_ONLY_NEW", " "));
    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_DOCUMENT_V1", "NONE"),
        service.resolveModes(config, repo, null, "NONE"));
    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_DOCUMENT_V1", "ASSET"),
        service.resolveModes(config, repo, " ", null));
    verifyNoInteractions(recommendations);
  }

  @Test
  public void inheritedManualUsesGlobalPairWithoutRunningAnalysis() throws Exception {
    var repo = addRepository(7L);
    entity.setDefaultRecommendationMode(Mode.MANUAL);
    entity.setRelatedStringsType("ID_PREFIX");
    var config = service.getConfig();
    var expected = new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_NEW", "ID_PREFIX");

    assertEquals(expected, service.resolveModes(config, repo, null, null));
    assertEquals(expected, service.automationModes(config, List.of(7L)).apply(7L));
    var row = new RepositoryAiTranslateRecommendation(7L);
    row.setRecommendation("TARGET_ONLY_DOCUMENT_V1", "ASSET");
    when(recommendationRepository.findById(7L)).thenReturn(Optional.of(row));
    assertEquals(expected, service.resolveModes(config, repo, null, null));
    var preview = service.getRepositoryContext(7L);
    assertEquals(Mode.INHERIT, preview.recommendationMode());
    assertEquals(Mode.MANUAL, preview.effectiveRecommendationMode());
    assertEquals("ID_PREFIX", preview.effectiveRelatedStringsType());
    verifyNoInteractions(recommendations);
  }

  @Test
  public void explicitAutoRunsFirstAnalysisEvenWhenTheGlobalDefaultIsManual() {
    var repo = addRepository(7L);
    entity.setDefaultRecommendationMode(Mode.MANUAL);
    var row = new RepositoryAiTranslateRecommendation(7L);
    row.configure(Mode.AUTO, null, null);
    when(recommendationRepository.findById(7L)).thenReturn(Optional.of(row));
    when(recommendations.assessOnFirstUse(7L))
        .thenAnswer(
            invocation -> {
              row.setRecommendation("TARGET_ONLY_DOCUMENT_V1", "ASSET");
              return row;
            });

    var expected = new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_DOCUMENT_V1", "ASSET");
    assertEquals(expected, service.resolveModes(service.getConfig(), repo, null, null));
    verify(recommendations).assessOnFirstUse(7L);
  }

  @Test
  public void inheritedHintUsesGlobalPairUntilAssessmentIsConfident() {
    var repo = addRepository(7L);
    var row = new RepositoryAiTranslateRecommendation(7L);
    when(recommendationRepository.findById(7L)).thenReturn(Optional.of(row));
    entity.setDefaultRecommendationMode(Mode.AUTO_WITH_HINT);
    entity.setRelatedStringsType("USAGES");
    var config = service.getConfig();
    row.setRecommendation("TARGET_ONLY_DOCUMENT_V1", "ASSET");

    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_DOCUMENT_V1", "ASSET"),
        service.resolveModes(config, repo, null, null));
    row.recordInconclusive();
    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_NEW", "USAGES"),
        service.resolveModes(config, repo, null, null));
    row.configure(Mode.AUTO_WITH_HINT, "TARGET_ONLY_DOCUMENT_V1", "NONE");
    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_DOCUMENT_V1", "NONE"),
        service.resolveModes(config, repo, null, null));
    verifyNoInteractions(recommendations);
  }

  @Test
  public void inheritedManualRespectsExistingRepositoryContextAndExplicitCommandOverrides() {
    var repo = addRepository(7L);
    entity.setDefaultRecommendationMode(Mode.MANUAL);
    entity.setRelatedStringsType("ASSET");
    entity.setRelatedStringsTypeByRepositoryIdJson("{\"7\":\"NONE\"}");
    var config = service.getConfig();

    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_NEW", "NONE"),
        service.resolveModes(config, repo, null, null));
    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_DOCUMENT_V1", "NONE"),
        service.resolveModes(config, repo, "TARGET_ONLY_DOCUMENT_V1", null));
    assertEquals(
        new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_NEW", "ID_PREFIX"),
        service.resolveModes(config, repo, null, "ID_PREFIX"));
    verifyNoInteractions(recommendations);
  }

  @Test
  public void normalizesLocaleTagsAndKeepsRepositoryScopesSeparate() {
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
    entity.setExcludedLocaleTagsByRepositoryIdJson("{\"7\":[\"fr-FR\"]}");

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
    entity.setExcludedLocaleTagsByRepositoryIdJson("{\"7\":[\"fr-FR\"]}");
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
    entity.setExcludedLocaleTagsByRepositoryIdJson("{\"7\":[\"ja-JP\"]}");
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
    ZonedDateTime modified = ZonedDateTime.parse("2026-09-23T12:00:00Z");
    entity.setLastModifiedDate(modified);
    assertEquals(modified, service.getLastModifiedDate());
  }

  private Repository addRepository(Long id) {
    Repository repo = new Repository();
    repo.setId(id);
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
        true, List.of(), List.of(), 100, null, localeExclusions, null, null, null, null, null);
  }

  private AiTranslateAutomationConfigService.Config contextConfig(Map<Long, String> contextModes) {
    return new AiTranslateAutomationConfigService.Config(
        true, List.of(), List.of(), 100, null, Map.of(), contextModes, null, null, null, null);
  }
}
