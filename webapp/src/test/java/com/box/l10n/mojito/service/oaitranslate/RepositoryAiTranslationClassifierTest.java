package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.localtm.merger.BranchData;
import com.box.l10n.mojito.localtm.merger.BranchStateTextUnit;
import com.box.l10n.mojito.localtm.merger.MultiBranchState;
import com.box.l10n.mojito.service.asset.AssetService;
import com.box.l10n.mojito.service.asset.VirtualAsset;
import com.box.l10n.mojito.service.asset.VirtualAssetService;
import com.box.l10n.mojito.service.asset.VirtualAssetTextUnit;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateRelatedStringsProvider.Type;
import com.box.l10n.mojito.service.oaitranslate.RepositoryAiTranslationClassifier.Recommendation;
import com.box.l10n.mojito.service.oaitranslate.RepositoryAiTranslationClassifier.Unit;
import com.box.l10n.mojito.service.oaitranslate.RepositoryAiTranslationClassifier.Votes;
import com.box.l10n.mojito.service.pollableTask.PollableTaskService;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.test.TestIdWatcher;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;

public class RepositoryAiTranslationClassifierTest extends ServiceTestBase {
  @Autowired RepositoryAiTranslationClassifier repositoryAiTranslationClassifier;
  @Autowired AiTranslateAutomationConfigService aiTranslateAutomationConfigService;
  @Autowired RepositoryService repositoryService;
  @Autowired AssetService assetService;
  @Autowired PollableTaskService pollableTaskService;
  @Autowired VirtualAssetService virtualAssetService;
  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();

  @Test
  public void readsCurrentVirtualExtractionAndUsesDocumentPromptOnlyWithCompleteOrder()
      throws Exception {
    long repositoryId =
        repositoryService.createRepository(testIdWatcher.getEntityName("catalog")).getId();
    assertThat(repositoryAiTranslationClassifier.classify(repositoryId).sourceStringCount())
        .isZero();
    var asset = new VirtualAsset();
    asset.setRepositoryId(repositoryId);
    asset.setPath("guide");
    asset = virtualAssetService.createOrUpdateVirtualAsset(asset);
    var title = new VirtualAssetTextUnit();
    title.setName("title");
    title.setContent("Setup");
    title.setContextPosition(0);
    var body = new VirtualAssetTextUnit();
    body.setName("body");
    body.setContent("Choose an option.");
    body.setContextPosition(1);
    virtualAssetService.replaceTextUnits(asset.getId(), List.of(title, body)).get();
    assertThat(repositoryAiTranslationClassifier.classify(repositoryId).recommendation())
        .contains(new Recommendation(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, Type.ASSET));
    body.setContextPosition(null);
    virtualAssetService.replaceTextUnits(asset.getId(), List.of(title, body)).get();
    assertThat(repositoryAiTranslationClassifier.classify(repositoryId).recommendation()).isEmpty();
    var other = new VirtualAsset();
    other.setRepositoryId(repositoryId);
    other.setPath("unused");
    other = virtualAssetService.createOrUpdateVirtualAsset(other);
    title.setDoNotTranslate(true);
    virtualAssetService.replaceTextUnits(other.getId(), List.of(title)).get();
    assertThat(repositoryAiTranslationClassifier.classify(repositoryId).recommendation()).isEmpty();
    title.setDoNotTranslate(false);
    body.setContextPosition(null);
    virtualAssetService.replaceTextUnits(other.getId(), List.of(title, body)).get();
    assertThat(repositoryAiTranslationClassifier.classify(repositoryId).recommendation())
        .contains(standard(Type.ASSET));
    other.setDeleted(true);
    virtualAssetService.createOrUpdateVirtualAsset(other);
    asset.setDeleted(true);
    virtualAssetService.createOrUpdateVirtualAsset(asset);
    assertThat(repositoryAiTranslationClassifier.classify(repositoryId).sourceStringCount())
        .isZero();
  }

  @Test
  public void classifiesTheLatestPushedCatalogAfterStringsAreRemoved() throws Exception {
    var repository = repositoryService.createRepository(testIdWatcher.getEntityName("messages"));
    long repositoryId = repository.getId();
    var config = aiTranslateAutomationConfigService.getConfig();
    aiTranslateAutomationConfigService.resolveModes(config, repository, null, null);
    assertThat(
            aiTranslateAutomationConfigService
                .getRepositoryContext(repositoryId)
                .recommendationStatus())
        .isNull();
    push(repositoryId, "actions.add=Add\n");
    assertThat(
            aiTranslateAutomationConfigService
                .resolveModes(config, repository, null, null)
                .relatedStringsType())
        .isEqualTo(config.relatedStringsType());
    assertThat(
            aiTranslateAutomationConfigService
                .getRepositoryContext(repositoryId)
                .recommendationStatus())
        .isNull();

    push(repositoryId, "actions.add=Add\nactions.save=Save\n");
    assertThat(
            aiTranslateAutomationConfigService
                .getRepositoryContext(repositoryId)
                .recommendationStatus())
        .isNull();
    assertThat(
            aiTranslateAutomationConfigService
                .resolveModes(config, repository, null, null)
                .relatedStringsType())
        .isEqualTo("ID_PREFIX");
    push(repositoryId, "actions.add=Add\n");
    assertThat(repositoryAiTranslationClassifier.classify(repositoryId).recommendation()).isEmpty();
    assertThat(
            aiTranslateAutomationConfigService
                .resolveModes(config, repository, null, null)
                .relatedStringsType())
        .isEqualTo("ID_PREFIX");
  }

  private void push(long repositoryId, String content) throws Exception {
    var pushed =
        assetService.addOrUpdateAssetAndProcessIfNeeded(
            repositoryId,
            "messages.properties",
            content,
            false,
            "main",
            null,
            null,
            null,
            null,
            null);
    pollableTaskService.waitForPollableTask(pushed.getPollableTask().getId());
    pushed.get();
  }

  @Test
  public void pushStateUsesOnlyActiveUnitsAndTheSameBranchUsagesAsExtraction() {
    var primary =
        new BranchData(ImmutableSet.of("view.ts:2:1", "view.ts:3:1", "other.ts:999999999999:1"));
    var secondary = new BranchData(ImmutableSet.of("other.ts:1"));
    var units =
        ImmutableList.of(
            BranchStateTextUnit.builder()
                .tmTextUnitId(10L)
                .name("action.save")
                .branchNameToBranchDatas(ImmutableMap.of("main", primary, "other", secondary))
                .build(),
            BranchStateTextUnit.builder().tmTextUnitId(11L).name("action.removed").build());
    assertThat(
            RepositoryAiTranslationClassifier.activeUnits(
                MultiBranchState.of().withBranchStateTextUnits(units)))
        .containsExactly(new Unit(10, "action.save", false, null, 0, Set.of("view.ts")));
  }

  @Test
  public void prefersUsagesThenIdPrefixAcrossLargeCatalogs() {
    var votes = new Votes(false);
    votes.addAsset(
        IntStream.range(0, 22_000).mapToObj(i -> unit(i, "menu." + i, "view-" + i / 10)).toList());
    assertThat(votes.recommendation()).contains(standard(Type.USAGES));

    votes = new Votes(false);
    votes.addAsset(
        IntStream.range(0, 100)
            .mapToObj(i -> unit(i, "view" + i / 10 + ".item" + i, "whole-catalog"))
            .toList());
    assertThat(votes.recommendation()).contains(standard(Type.ID_PREFIX));
  }

  @Test
  public void soleSmallCatalogCanUseMoreSpecificGroups() {
    var votes = new Votes(false);
    votes.addAsset(
        IntStream.range(0, 16).mapToObj(i -> unit(i, "id" + i, "form" + i / 4)).toList());
    assertThat(votes.recommendation()).contains(standard(Type.USAGES));
    votes = new Votes(false);
    votes.addAsset(
        IntStream.range(0, 16)
            .mapToObj(i -> unit(i, "form" + i / 4 + ".id" + i, "path" + i))
            .toList());
    assertThat(votes.recommendation()).contains(standard(Type.ID_PREFIX));
  }

  @Test
  public void requiresEnoughUngroupedStringsToRecommendNoContext() {
    var votes = new Votes(false);
    votes.addAsset(IntStream.range(0, 19).mapToObj(i -> unit(i, "key" + i, "path" + i)).toList());
    assertThat(votes.recommendation()).isEmpty();
    votes.addAsset(List.of(unit(19, "key19", "path19")));
    assertThat(votes.recommendation()).contains(standard(Type.NONE));
  }

  @Test
  public void weighsTranslatableStringsAndAbstainsWithMixedOrUnboundedEvidence() {
    var votes = new Votes(true);
    votes.addAsset(IntStream.range(0, 100).mapToObj(i -> unit(i, "key" + i, "path" + i)).toList());
    votes.addAsset(List.of(unit(101, "first", "shared"), unit(102, "second", "shared")));
    votes.addAsset(
        IntStream.range(0, 100)
            .mapToObj(i -> new Unit(i, "unused" + i, true, null, 0, Set.of("ignored")))
            .toList());
    assertThat(votes.recommendation()).contains(standard(Type.NONE));
    votes.addAsset(IntStream.range(0, 20).mapToObj(i -> unit(i, "key" + i, "small")).toList());
    assertThat(votes.recommendation()).isEmpty();

    votes = new Votes(false);
    votes.addAsset(
        IntStream.range(0, 100).mapToObj(i -> unit(i, "shared.item" + i, "large")).toList());
    assertThat(votes.recommendation()).isEmpty();
  }

  private static Unit unit(int id, String name, String path) {
    return new Unit(id, name, false, null, 0, Set.of(path));
  }

  private static Recommendation standard(Type context) {
    return new Recommendation(AiTranslateType.TARGET_ONLY_NEW, context);
  }
}
