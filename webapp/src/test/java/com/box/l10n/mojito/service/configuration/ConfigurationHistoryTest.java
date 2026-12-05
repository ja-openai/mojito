package com.box.l10n.mojito.service.configuration;

import static java.util.Collections.singletonMap;
import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerType;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryItem;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.Scope;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.repository.GlobalGenerationService;
import com.box.l10n.mojito.service.repository.RepositoryGenerationService;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.repository.RepositoryTargetLocalesService;
import com.box.l10n.mojito.test.TestIdWatcher;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@TestPropertySource(properties = "spring.datasource.url=jdbc:hsqldb:mem:configuration-history")
public class ConfigurationHistoryTest extends ServiceTestBase {
  @Autowired ConfigurationHistoryService configurationHistoryService;
  @Autowired IntegrityCheckerConfigurationService integrityCheckerConfigurationService;
  @Autowired RepositoryService repositoryService;
  @Autowired RepositoryTargetLocalesService repositoryTargetLocalesService;
  @Autowired RepositoryGenerationService repositoryGenerationService;
  @Autowired GlobalGenerationService globalGenerationService;
  @Autowired AiTranslateAutomationConfigService aiTranslateAutomationConfigService;
  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired PlatformTransactionManager transactionManager;
  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();

  @Test
  public void firstGlobalEditsUseTheSeededValuesAndOnlyCommittedChangesAppear() throws Exception {
    long id = repositoryService.createRepository(testIdWatcher.getEntityName("inheriting")).getId();
    repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("fr-FR"));
    globalGenerationService.updateExcludedLocaleTags(List.of("de-DE"));
    globalGenerationService.updateExcludedLocaleTags(List.of("de-DE"));

    new TransactionTemplate(transactionManager)
        .executeWithoutResult(
            transaction -> {
              globalGenerationService.updateExcludedLocaleTags(List.of("ja-JP"));
              transaction.setRollbackOnly();
            });

    assertThat(globalGenerationService.getExcludedLocaleTags()).containsExactly("de-DE");
    assertThat(configurationHistoryService.page(Scope.GENERATION_EXCLUSIONS, null, null).items())
        .singleElement()
        .satisfies(
            change -> {
              assertThat(change.before())
                  .isEqualTo(Map.of("generationExcludedLocaleTags", List.of()));
              assertThat(change.after())
                  .isEqualTo(Map.of("generationExcludedLocaleTags", List.of("de-DE")));
            });
    assertThat(configurationHistoryService.page(Scope.TRANSLATION_LOCALES, null, null).items())
        .singleElement()
        .satisfies(
            change -> {
              assertThat(change.before()).isEqualTo(Map.of("targetLocaleTags", List.of()));
              assertThat(change.after()).isEqualTo(Map.of("targetLocaleTags", List.of("fr-FR")));
            });
    assertThat(configurationHistoryService.page(Scope.REPOSITORY, id, null).items()).isEmpty();
  }

  @Test
  @Transactional
  public void groupsFieldsCommittedTogetherAndTracksChangesToAnExistingLocaleOverride()
      throws Exception {
    long id = repositoryService.createRepository(testIdWatcher.getEntityName("settings")).getId();
    TestTransaction.flagForCommit();
    TestTransaction.end();

    TestTransaction.start();
    repositoryTargetLocalesService.updateOverride(id, List.of("de-DE"));
    aiTranslateAutomationConfigService.updateRepositoryContextOverride(id, "ASSET", null);
    TestTransaction.flagForCommit();
    TestTransaction.end();
    repositoryTargetLocalesService.updateOverride(id, List.of("ja-JP"));

    var changes = configurationHistoryService.page(Scope.REPOSITORY, id, null).items();
    assertThat(changes).hasSize(2);
    assertThat(changes.get(0).before()).isEqualTo(Map.of("targetLocaleTags", List.of("de-DE")));
    assertThat(changes.get(0).after()).isEqualTo(Map.of("targetLocaleTags", List.of("ja-JP")));
    assertThat(changes.get(1).before()).containsOnlyKeys("targetLocaleTags", "contextMode");
    assertThat(changes.get(1).before().values()).containsOnlyNulls();
    assertThat(changes.get(1).after())
        .isEqualTo(Map.of("targetLocaleTags", List.of("de-DE"), "contextMode", "ASSET"));
  }

  @Test
  public void distinguishesAnEmptyGenerationOverrideFromInheritanceAfterClearingAndRecreatingIt()
      throws Exception {
    long id = repositoryService.createRepository(testIdWatcher.getEntityName("generation")).getId();
    repositoryGenerationService.updateExcludedLocaleTags(id, List.of());
    repositoryGenerationService.clearOverride(id);
    repositoryGenerationService.updateExcludedLocaleTags(id, List.of("de-DE"));
    repositoryGenerationService.updateExcludedLocaleTags(id, List.of("ja-JP"));

    Map<String, Object> inherited = singletonMap("generationExcludedLocaleTags", null);
    Map<String, Object> empty = Map.of("generationExcludedLocaleTags", List.of());
    Map<String, Object> german = Map.of("generationExcludedLocaleTags", List.of("de-DE"));
    Map<String, Object> japanese = Map.of("generationExcludedLocaleTags", List.of("ja-JP"));
    var changes = configurationHistoryService.page(Scope.REPOSITORY, id, null).items();
    assertThat(changes)
        .extracting(item -> item.before())
        .containsExactly(german, inherited, empty, inherited);
    assertThat(changes)
        .extracting(item -> item.after())
        .containsExactly(japanese, german, inherited, empty);
  }

  @Test
  public void sharedCheckerEditsHaveTheirOwnHistoryAndRepositoriesTrackTheirSelection()
      throws Exception {
    long first = repositoryService.createRepository(testIdWatcher.getEntityName("first")).getId();
    long second = repositoryService.createRepository(testIdWatcher.getEntityName("second")).getId();
    String name = "Shared rules " + first;
    long configId = integrityCheckerConfigurationService.save(null, name, List.of()).id();
    integrityCheckerConfigurationService.updateSelection(first, configId);
    integrityCheckerConfigurationService.updateSelection(second, configId);

    var rules =
        List.of(new IntegrityCheckerConfiguration.Rule("json", IntegrityCheckerType.FORMATJS));
    String updatedName = "FormatJS rules " + first;
    integrityCheckerConfigurationService.save(configId, updatedName, rules);
    integrityCheckerConfigurationService.updateSelection(first, null);

    var edits = configurationHistoryService.checkerConfigurationHistory(configId, null).items();
    Map<String, Object> original = Map.of("name", name, "rules", List.of());
    Map<String, Object> updated = Map.of("name", updatedName, "rules", rules);
    assertThat(edits).extracting(item -> item.before()).containsExactly(original, Map.of());
    assertThat(edits).extracting(item -> item.after()).containsExactly(updated, original);

    Map<String, Object> linked = Map.of("integrityConfigurationId", configId);
    Map<String, Object> local = singletonMap("integrityConfigurationId", null);
    var firstHistory = configurationHistoryService.page(Scope.REPOSITORY, first, null).items();
    assertThat(firstHistory).extracting(item -> item.before()).containsExactly(linked, local);
    assertThat(firstHistory).extracting(item -> item.after()).containsExactly(local, linked);
    assertThat(configurationHistoryService.page(Scope.REPOSITORY, second, null).items())
        .singleElement()
        .satisfies(
            link -> {
              assertThat(link.before()).isEqualTo(local);
              assertThat(link.after()).isEqualTo(linked);
            });
  }

  @Test
  public void theFirstEditOfAnExistingRepositoryOverrideShowsItsValueAtUpgrade() throws Exception {
    long id = repositoryService.createRepository(testIdWatcher.getEntityName("upgraded")).getId();
    jdbcTemplate.update(
        "insert into repository_generation_settings (repository_id, excluded_locale_tags_json)"
            + " values (?, '[\"de-DE\"]')",
        id);
    // V138 takes this snapshot for overrides already present when repository auditing starts.
    jdbcTemplate.update(
        "insert into repository_generation_settings_aud (repository_id, rev, revtype,"
            + " excluded_locale_tags_json) select ?, min(rev), 0, '[\"de-DE\"]'"
            + " from ai_translate_automation_config_aud",
        id);

    repositoryGenerationService.updateExcludedLocaleTags(id, List.of("ja-JP"));
    assertThat(configurationHistoryService.page(Scope.REPOSITORY, id, null).items())
        .singleElement()
        .satisfies(
            change -> {
              assertThat(change.before())
                  .isEqualTo(Map.of("generationExcludedLocaleTags", List.of("de-DE")));
              assertThat(change.after())
                  .isEqualTo(Map.of("generationExcludedLocaleTags", List.of("ja-JP")));
            });
  }

  @Test
  public void pageCursorReturnsOnlyTheRemainingChangesForTheSelectedRepository() throws Exception {
    long id = repositoryService.createRepository(testIdWatcher.getEntityName("selected")).getId();
    long other = repositoryService.createRepository(testIdWatcher.getEntityName("other")).getId();
    for (int i = 0; i < 21; i++) {
      aiTranslateAutomationConfigService.updateRepositoryContextOverride(
          id, i % 2 == 0 ? "ASSET" : "NONE", null);
    }
    aiTranslateAutomationConfigService.updateRepositoryContextOverride(other, "USAGES", null);

    var first = configurationHistoryService.page(Scope.REPOSITORY, id, null);
    assertThat(first.items()).hasSize(20);
    assertThat(first.items())
        .extracting(HistoryItem::id)
        .isSortedAccordingTo(Comparator.reverseOrder())
        .doesNotHaveDuplicates();
    assertThat(first.nextBeforeId()).isEqualTo(first.items().get(19).id());
    var second = configurationHistoryService.page(Scope.REPOSITORY, id, first.nextBeforeId());
    assertThat(second.items())
        .singleElement()
        .satisfies(
            change -> {
              assertThat(change.id()).isLessThan(first.nextBeforeId());
              assertThat(change.before()).isEqualTo(singletonMap("contextMode", null));
              assertThat(change.after()).isEqualTo(Map.of("contextMode", "ASSET"));
            });
    assertThat(second.nextBeforeId()).isNull();
    assertThat(configurationHistoryService.page(Scope.REPOSITORY, other, null).items())
        .extracting(item -> item.after())
        .containsExactly(Map.of("contextMode", "USAGES"));
  }
}
