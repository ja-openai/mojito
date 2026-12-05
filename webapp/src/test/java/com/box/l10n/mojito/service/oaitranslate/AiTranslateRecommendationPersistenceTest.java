package com.box.l10n.mojito.service.oaitranslate;

import static com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode.AUTO;
import static com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode.AUTO_WITH_HINT;
import static com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode.INHERIT;
import static com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode.MANUAL;
import static com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Status.CONFIDENT;
import static com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Status.INCONCLUSIVE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import com.box.l10n.mojito.service.asset.VirtualAsset;
import com.box.l10n.mojito.service.asset.VirtualAssetService;
import com.box.l10n.mojito.service.asset.VirtualAssetTextUnit;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.RecommendationPreference;
import com.box.l10n.mojito.service.oaitranslate.RepositoryAiTranslationClassifier.Assessment;
import com.box.l10n.mojito.service.oaitranslate.RepositoryAiTranslationClassifier.Recommendation;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.test.TestIdWatcher;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@TestPropertySource(
    properties = "spring.datasource.url=jdbc:hsqldb:mem:ai-translate-recommendations")
public class AiTranslateRecommendationPersistenceTest extends ServiceTestBase {
  @Autowired VirtualAssetService virtualAssetService;
  @Autowired RepositoryService repositoryService;
  @Autowired AiTranslateRecommendationService aiTranslateRecommendationService;
  @Autowired AiTranslateAutomationConfigService aiTranslateAutomationConfigService;
  @Autowired AiTranslateAutomationConfigRepository aiTranslateAutomationConfigRepository;

  @Autowired
  RepositoryAiTranslateRecommendationRepository repositoryAiTranslateRecommendationRepository;

  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired TransactionTemplate transactionTemplate;
  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();

  @Test
  public void aHintAppliesImmediatelyAndAfterAnInconclusiveCheckWhileAutoKeepsTheLastConfidentPair()
      throws Exception {
    long id = repositoryService.createRepository(testIdWatcher.getEntityName("hinted")).getId();
    var document = AiTranslateType.TARGET_ONLY_DOCUMENT_V1;
    var asset = AiTranslateRelatedStringsProvider.Type.ASSET;
    var hint = new RecommendationPreference(AUTO_WITH_HINT, "TARGET_ONLY_NEW", "ID_PREFIX");
    setEnabled(false);
    assertThat(aiTranslateRecommendationService.saveRecommendation(id, document, asset)).isFalse();
    aiTranslateAutomationConfigService.saveRepositoryRecommendationPreference(id, hint);
    var initial = aiTranslateAutomationConfigService.getRepositoryContext(id);
    assertThat(initial.recommendationStatus()).isNull();
    assertThat(initial.effectiveRelatedStringsType()).isEqualTo("ID_PREFIX");

    setEnabled(true);
    assertThat(aiTranslateRecommendationService.saveRecommendation(id, document, asset)).isTrue();
    assertThat(aiTranslateRecommendationService.saveRecommendation(id, document, asset)).isFalse();
    var confident = aiTranslateAutomationConfigService.getRepositoryContext(id);
    assertThat(confident.recommendationStatus()).isEqualTo(CONFIDENT);
    assertThat(confident.effectiveTranslateType()).isEqualTo(document.name());
    assertThat(confident.effectiveRelatedStringsType()).isEqualTo(asset.name());

    assertThat(aiTranslateRecommendationService.saveInconclusive(id)).isTrue();
    assertThat(aiTranslateRecommendationService.saveInconclusive(id)).isFalse();
    var mixed = aiTranslateAutomationConfigService.getRepositoryContext(id);
    assertThat(mixed.recommendationStatus()).isEqualTo(INCONCLUSIVE);
    assertThat(mixed.effectiveTranslateType()).isEqualTo("TARGET_ONLY_NEW");
    assertThat(mixed.effectiveRelatedStringsType()).isEqualTo("ID_PREFIX");
    var updatedHint = new RecommendationPreference(AUTO_WITH_HINT, "TARGET_ONLY_NEW", "NONE");
    aiTranslateAutomationConfigService.saveRepositoryRecommendationPreference(id, updatedHint);
    aiTranslateAutomationConfigService.saveRepositoryRecommendationPreference(id, updatedHint);
    assertThat(
            aiTranslateAutomationConfigService
                .getRepositoryContext(id)
                .effectiveRelatedStringsType())
        .isEqualTo("NONE");

    setEnabled(false);
    assertThat(aiTranslateRecommendationService.saveRecommendation(id, document, asset)).isFalse();
    aiTranslateAutomationConfigService.saveRepositoryRecommendationPreference(
        id, new RecommendationPreference(AUTO, null, null));
    var automatic = aiTranslateAutomationConfigService.getRepositoryContext(id);
    assertThat(automatic.effectiveTranslateType()).isEqualTo(document.name());
    assertThat(automatic.effectiveRelatedStringsType()).isEqualTo(asset.name());
    var statuses =
        jdbcTemplate.queryForList(
            "select recommendation_status from repository_ai_translate_recommendation_aud where repository_id = ? order by rev",
            String.class,
            id);
    assertThat(statuses)
        .containsExactly(null, "CONFIDENT", "INCONCLUSIVE", "INCONCLUSIVE", "INCONCLUSIVE");
  }

  @Test
  public void manualPinsBothChoicesAndAStaleCalculationCannotUndoIt() throws Exception {
    var repository = repositoryService.createRepository(testIdWatcher.getEntityName("manual"));
    long id = repository.getId();
    var text = AiTranslateType.TARGET_ONLY_NEW;
    var usages = AiTranslateRelatedStringsProvider.Type.USAGES;
    setEnabled(true);
    assertThat(aiTranslateAutomationConfigService.getRepositoryContext(id).recommendationStatus())
        .isNull();
    assertThat(aiTranslateRecommendationService.saveInconclusive(id)).isTrue();
    assertThat(aiTranslateAutomationConfigService.getRepositoryContext(id).recommendationStatus())
        .isEqualTo(INCONCLUSIVE);
    assertThat(aiTranslateRecommendationService.saveInconclusive(id)).isFalse();
    assertThat(aiTranslateRecommendationService.saveRecommendation(id, text, usages)).isTrue();
    var stale = repositoryAiTranslateRecommendationRepository.findById(id).orElseThrow();
    assertThat(stale.getMode()).isEqualTo(INHERIT);
    aiTranslateAutomationConfigService.updateRepositoryContextOverride(id, "ID_PREFIX", null);
    var manual = new RecommendationPreference(MANUAL, "TARGET_ONLY_DOCUMENT_V1", "NONE");
    aiTranslateAutomationConfigService.updateRepositoryContextOverride(id, null, manual);
    assertThat(aiTranslateRecommendationService.findDailyRepositoryIds()).doesNotContain(id);
    assertThat(aiTranslateRecommendationService.saveRecommendation(id, text, usages)).isFalse();
    assertThat(aiTranslateRecommendationService.saveInconclusive(id)).isFalse();
    stale.setRecommendation("TARGET_ONLY_DOCUMENT_V1", "ASSET");
    assertThatThrownBy(() -> repositoryAiTranslateRecommendationRepository.save(stale))
        .isInstanceOf(OptimisticLockingFailureException.class);
    var config = aiTranslateAutomationConfigService.getConfig();
    assertThat(aiTranslateAutomationConfigService.resolveModes(config, repository, null, null))
        .isEqualTo(new AiTranslateAutomationConfigService.Modes("TARGET_ONLY_DOCUMENT_V1", "NONE"));
    assertThat(
            aiTranslateAutomationConfigService.resolveModes(
                config, repository, text.name(), usages.name()))
        .isEqualTo(new AiTranslateAutomationConfigService.Modes(text.name(), usages.name()));
    setEnabled(false);
  }

  @Test
  public void firstUseKeepsTheHintForMixedSourcesEvenWhenDailyRefreshIsOff() throws Exception {
    setEnabled(false);
    var repository = repositoryService.createRepository(testIdWatcher.getEntityName("mixed"));
    long id = repository.getId();
    var hint = new RecommendationPreference(AUTO_WITH_HINT, "TARGET_ONLY_NEW", "ASSET");
    aiTranslateAutomationConfigService.updateRepositoryContextOverride(id, null, hint);
    var asset = new VirtualAsset();
    asset.setRepositoryId(id);
    asset.setPath("catalog");
    var created = virtualAssetService.createOrUpdateVirtualAsset(asset);
    var strings =
        IntStream.range(0, 20)
            .mapToObj(i -> i < 10 ? "menu.item" + i : "label" + i)
            .map(
                key -> {
                  var unit = new VirtualAssetTextUnit();
                  unit.setName(key);
                  unit.setContent(key);
                  return unit;
                })
            .toList();
    virtualAssetService.replaceTextUnits(created.getId(), strings).get();
    var config = aiTranslateAutomationConfigService.getConfig();

    assertThat(aiTranslateAutomationConfigService.getRepositoryContext(id).recommendationStatus())
        .isNull();
    assertThat(
            aiTranslateAutomationConfigService
                .resolveModes(config, repository, null, null)
                .relatedStringsType())
        .isEqualTo("ASSET");
    assertThat(aiTranslateAutomationConfigService.getRepositoryContext(id).recommendationStatus())
        .isEqualTo(INCONCLUSIVE);
    virtualAssetService.replaceTextUnits(created.getId(), strings.subList(0, 2)).get();
    assertThat(
            aiTranslateAutomationConfigService
                .resolveModes(config, repository, null, null)
                .relatedStringsType())
        .isEqualTo("ASSET");
    assertThat(aiTranslateAutomationConfigService.getRepositoryContext(id).recommendationStatus())
        .isEqualTo(INCONCLUSIVE);
  }

  @Test
  public void failedFirstUseStaysPendingAndRetriesOnTheNextRequest() throws Exception {
    long id = repositoryService.createRepository(testIdWatcher.getEntityName("retry")).getId();
    var classifier = mock(RepositoryAiTranslationClassifier.class);
    var recommendation =
        new Recommendation(
            AiTranslateType.TARGET_ONLY_NEW, AiTranslateRelatedStringsProvider.Type.USAGES);
    when(classifier.classify(id))
        .thenThrow(new DataIntegrityViolationException("Cannot read source metadata"))
        .thenReturn(new Assessment(2, Optional.of(recommendation)));
    var transactions = spy(transactionTemplate);
    doThrow(new DataIntegrityViolationException("Cannot save recommendation"))
        .doCallRealMethod()
        .when(transactions)
        .execute(any());
    var service =
        new AiTranslateRecommendationService(
            aiTranslateAutomationConfigRepository,
            repositoryAiTranslateRecommendationRepository,
            classifier,
            transactions);

    assertThat(service.assessOnFirstUse(id)).isNull();
    assertThat(service.assessOnFirstUse(id)).isNull();
    assertThat(repositoryAiTranslateRecommendationRepository.findById(id)).isEmpty();
    assertThat(service.assessOnFirstUse(id).getStatus()).isEqualTo(CONFIDENT);
    assertThat(repositoryAiTranslateRecommendationRepository.findById(id).orElseThrow().getStatus())
        .isEqualTo(CONFIDENT);
  }

  private void setEnabled(boolean enabled) {
    var config = aiTranslateAutomationConfigRepository.findFirstByOrderByIdAsc();
    config.setRecommendationsEnabled(enabled);
    aiTranslateAutomationConfigRepository.save(config);
  }

  @Test
  public void dailyAndFirstUseHonorInheritedAndExplicitPolicies() throws Exception {
    long missing =
        repositoryService.createRepository(testIdWatcher.getEntityName("missing")).getId();
    long inherited = repositoryWithMode(INHERIT);
    long automatic = repositoryWithMode(AUTO);
    long hinted = repositoryWithMode(AUTO_WITH_HINT);
    long manual = repositoryWithMode(MANUAL);
    var classifier = mock(RepositoryAiTranslationClassifier.class);
    var service =
        new AiTranslateRecommendationService(
            aiTranslateAutomationConfigRepository,
            repositoryAiTranslateRecommendationRepository,
            classifier,
            transactionTemplate);
    var original = aiTranslateAutomationConfigRepository.findFirstByOrderByIdAsc();
    try {
      setDailyPolicy(true, MANUAL);
      assertThat(service.findDailyRepositoryIds())
          .contains(automatic, hinted)
          .doesNotContain(missing, inherited, manual);
      assertThat(service.assessOnFirstUse(missing)).isNull();
      assertThat(service.assessOnFirstUse(inherited).getStatus()).isNull();
      verifyNoInteractions(classifier);
      assertThat(service.saveInconclusive(missing)).isFalse();
      assertThat(service.saveInconclusive(inherited)).isFalse();
      assertThat(service.saveInconclusive(automatic)).isTrue();
      setDailyPolicy(false, MANUAL);
      assertThat(service.findDailyRepositoryIds()).isEmpty();
      when(classifier.classify(hinted)).thenReturn(new Assessment(20, Optional.empty()));
      assertThat(service.assessOnFirstUse(hinted).getStatus()).isEqualTo(INCONCLUSIVE);

      setDailyPolicy(true, AUTO_WITH_HINT);
      assertThat(service.findDailyRepositoryIds())
          .contains(missing, inherited, automatic, hinted)
          .doesNotContain(manual);
      when(classifier.classify(missing))
          .thenAnswer(
              invocation -> {
                setDailyPolicy(true, MANUAL);
                return new Assessment(20, Optional.empty());
              });
      assertThat(service.assessOnFirstUse(missing)).isNull();
      assertThat(repositoryAiTranslateRecommendationRepository.findById(missing)).isEmpty();
    } finally {
      setDailyPolicy(original.isRecommendationsEnabled(), original.getDefaultRecommendationMode());
    }
  }

  @Test
  public void storesInheritedAndExplicitAutoModesInRevisionHistory() throws Exception {
    long id = repositoryWithMode(INHERIT);
    for (Mode mode : List.of(AUTO, INHERIT)) {
      aiTranslateAutomationConfigService.saveRepositoryRecommendationPreference(
          id, new RecommendationPreference(mode, null, null));
      assertThat(aiTranslateAutomationConfigService.getRepositoryContext(id).recommendationMode())
          .isEqualTo(mode);
    }
    assertThat(
            jdbcTemplate.queryForObject(
                "select recommendation_mode from repository_ai_translate_recommendation where repository_id = ?",
                String.class,
                id))
        .isEqualTo("INHERIT");
    assertThat(
            jdbcTemplate.queryForList(
                "select recommendation_mode from repository_ai_translate_recommendation_aud where repository_id = ? order by rev",
                String.class,
                id))
        .containsExactly("INHERIT", "AUTO", "INHERIT");
  }

  private long repositoryWithMode(Mode mode) throws Exception {
    long id = repositoryService.createRepository(testIdWatcher.getEntityName(mode.name())).getId();
    var preference = new RepositoryAiTranslateRecommendation(id);
    if (mode == AUTO_WITH_HINT || mode == MANUAL) {
      preference.configure(mode, "TARGET_ONLY_NEW", "ID_PREFIX");
    } else {
      preference.configure(mode, null, null);
    }
    repositoryAiTranslateRecommendationRepository.save(preference);
    return id;
  }

  private void setDailyPolicy(boolean enabled, Mode mode) {
    var config = aiTranslateAutomationConfigRepository.findFirstByOrderByIdAsc();
    config.setRecommendationsEnabled(enabled);
    config.setDefaultRecommendationMode(mode);
    aiTranslateAutomationConfigRepository.save(config);
  }
}
