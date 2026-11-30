package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItem.fromSearchRows;
import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetIntegrityChecker;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.client.TextUnitClient;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnitSearchBody;
import com.box.l10n.mojito.service.asset.AssetService;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerFactory;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.box.l10n.mojito.test.TestIdWatcher;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutorService;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

public class SourceChangePersistenceTest extends ServiceTestBase {
  @Rule public TestIdWatcher name = new TestIdWatcher();
  @Autowired SourceChangeService sourceChangeService;
  @Autowired TextUnitClient textUnitClient;
  @Autowired ObjectMapper objectMapper;
  @Autowired SourceChangeReceiptRepository sourceChangeReceiptRepository;
  @Autowired TMService tmService;
  @Autowired TMTextUnitRepository tmTextUnitRepository;
  @Autowired TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository;
  @Autowired RepositoryService repositoryService;
  @Autowired AssetService assetService;
  @MockitoSpyBean IntegrityCheckerFactory integrityCheckerFactory;
  @Autowired LocaleService localeService;
  @Autowired TMTextUnitCurrentVariantService tmTextUnitCurrentVariantService;
  @Autowired TMTextUnitVariantRepository tmTextUnitVariantRepository;
  Repository repository;
  Asset asset;
  TMTextUnit source;
  Long french;

  @Before
  public void setupSource() throws Exception {
    repository = repositoryService.createRepository(name.getEntityName("source-change"));
    repositoryService.addRepositoryLocale(repository, "fr-FR");
    french = localeService.findByBcp47Tag("fr-FR").getId();
    asset = assetService.createAssetWithContent(repository.getId(), "labels.json", "{}");
    source = source("Open menu");
    tmService.addCurrentTMTextUnitVariant(source.getId(), french, "Ouvrir", Status.APPROVED, true);
  }

  private TMTextUnit source(String text) {
    return tmService.addTMTextUnit(
        repository.getTm().getId(), asset.getId(), "menu.action", text, null);
  }

  private SourceChangeBundle change(TMTextUnit donor, String newText) {
    var search = new TextUnitSearchBody();
    search.setTmTextUnitIds(List.of(donor.getId()));
    var targets =
        textUnitClient.searchTextUnits(search).stream()
            .filter(row -> !row.localeId().equals(repository.getSourceLocale().getId()))
            .toList();
    var item = fromSearchRows(targets, targets.getFirst(), newText);
    return new SourceChangeBundle(
        UUID.randomUUID().toString(),
        true,
        List.of(objectMapper.convertValue(item, SourceChangeItem.class)));
  }

  private SourceChangeBundle apply(SourceChangeBundle preview) {
    return new SourceChangeBundle(preview.importId(), false, preview.strings());
  }

  @Test
  public void previewThenCopyAndReplayWithoutChangingOriginal() {
    var initial = change(source, "Open the menu");
    var preview = sourceChangeService.save(initial).strings().getFirst();
    assertThat(preview.status()).isEqualTo(SourceChangeItemStatus.PREVIEWED);
    assertThat(preview.newTmTextUnitId()).isNull();
    var apply = apply(initial);
    var saved = sourceChangeService.save(apply).strings().getFirst();
    assertThat(saved.status()).isEqualTo(SourceChangeItemStatus.APPLIED);
    var copied =
        tmTextUnitCurrentVariantRepository
            .findByLocale_IdAndTmTextUnit_Id(french, saved.newTmTextUnitId())
            .getTmTextUnitVariant();
    assertThat(copied.getContent()).isEqualTo("Ouvrir");
    assertThat(copied.getStatus()).isEqualTo(Status.APPROVED);
    assertThat(copied.isIncludedInLocalizedFile()).isTrue();
    assertThat(saved.translations().getFirst().tmTextUnitVariantId()).isEqualTo(copied.getId());
    var replay = sourceChangeService.save(apply).strings().getFirst();
    assertThat(replay.status()).isEqualTo(SourceChangeItemStatus.REPLAYED);
    assertThat(replay.newTmTextUnitId()).isEqualTo(saved.newTmTextUnitId());
    assertThat(tmTextUnitRepository.findById(source.getId()).orElseThrow().getContent())
        .isEqualTo("Open menu");
  }

  @Test
  public void replaysAnOlderReceiptWithDestinationDetails() {
    var destination = source("Open the menu");
    tmService.addCurrentTMTextUnitVariant(destination.getId(), french, "Ouvrir");
    var request = apply(change(source, "Open the menu"));
    var saved = sourceChangeService.save(request).strings().getFirst();
    ObjectNode stored = objectMapper.valueToTree(saved);
    stored.put("destinationActive", false);
    stored.put("destinationFingerprint", "a".repeat(64));
    ((ObjectNode) stored.get("translations").get(0)).put("existingTarget", "Ouvrir");
    var receipt =
        sourceChangeReceiptRepository
            .findByImportIdAndItemId(request.importId(), saved.itemId())
            .orElseThrow();
    var retry = new SourceChangeBundle(UUID.randomUUID().toString(), false, request.strings());
    sourceChangeReceiptRepository.save(
        new SourceChangeReceipt(
            retry.importId(),
            saved.itemId(),
            receipt.getPayloadHash(),
            stored.toString(),
            receipt.getOperatorUserId()));

    var replayed = sourceChangeService.save(retry).strings().getFirst();
    assertThat(replayed.status()).isEqualTo(SourceChangeItemStatus.REPLAYED);
    assertThat(replayed.newTmTextUnitId()).isEqualTo(saved.newTmTextUnitId());
    assertThat(replayed.translations()).isEqualTo(saved.translations());
  }

  @Test
  public void concurrentIdenticalRequestsReturnTheSameCommittedReceipt() throws Exception {
    var initial = change(source, "Open the menu");
    var apply = apply(initial);
    var results = applyConcurrently(apply, apply);
    assertThat(results)
        .extracting(SourceChangeItemResult::status)
        .containsExactlyInAnyOrder(SourceChangeItemStatus.APPLIED, SourceChangeItemStatus.REPLAYED);
    assertThat(results.getFirst().newTmTextUnitId()).isEqualTo(results.getLast().newTmTextUnitId());
  }

  @Test
  public void competingTargetsForAnEmptyDestinationLeaveOneTranslation() throws Exception {
    var destination = source("Open the menu");
    var other = source("Open options");
    tmService.addCurrentTMTextUnitVariant(other.getId(), french, "Options");
    var first = apply(change(source, destination.getContent()));
    var second = apply(change(other, destination.getContent()));
    var results = applyConcurrently(first, second);
    assertThat(results)
        .extracting(SourceChangeItemResult::status)
        .containsExactlyInAnyOrder(SourceChangeItemStatus.APPLIED, SourceChangeItemStatus.CONFLICT);
    var winner =
        results.stream()
            .filter(r -> r.status() == SourceChangeItemStatus.APPLIED)
            .findFirst()
            .orElseThrow();
    var current =
        tmTextUnitCurrentVariantRepository
            .findByLocale_IdAndTmTextUnit_Id(french, destination.getId())
            .getTmTextUnitVariant();
    assertThat(current.getId()).isEqualTo(winner.translations().getFirst().tmTextUnitVariantId());
    assertThat(
            tmTextUnitVariantRepository.findAllByTmTextUnit_IdAndLocale_IdOrderByCreatedDateDesc(
                destination.getId(), french))
        .extracting(v -> v.getId())
        .containsExactly(current.getId());
  }

  private List<SourceChangeItemResult> applyConcurrently(
      SourceChangeBundle first, SourceChangeBundle second) throws Exception {
    var ready = new CountDownLatch(2);
    var start = new CountDownLatch(1);
    try (var workers =
        new DelegatingSecurityContextExecutorService(Executors.newFixedThreadPool(2))) {
      var a = workers.submit(() -> applyAfterStart(first, ready, start));
      var b = workers.submit(() -> applyAfterStart(second, ready, start));
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      start.countDown();
      return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
    }
  }

  private SourceChangeItemResult applyAfterStart(
      SourceChangeBundle request, CountDownLatch ready, CountDownLatch start)
      throws InterruptedException {
    ready.countDown();
    if (!start.await(10, TimeUnit.SECONDS))
      throw new IllegalStateException("Workers did not start");
    return sourceChangeService.save(request).strings().getFirst();
  }

  @Test
  public void matchingTargetKeepsTheDestinationStatusAndComment() {
    var destination = source("Open the menu");
    var existing =
        tmService.addTMTextUnitCurrentVariant(
            destination.getId(), french, "Ouvrir", "Reviewed here", Status.REVIEW_NEEDED, false);
    var edit = change(source, destination.getContent());
    for (var request : List.of(edit, apply(edit))) {
      var result = sourceChangeService.save(request).strings().getFirst();
      var kept = result.translations().getFirst();
      assertThat(kept.outcome()).isEqualTo(SourceChangeTranslationOutcome.KEPT);
      assertThat(kept.tmTextUnitVariantId()).isEqualTo(existing.getTmTextUnitVariant().getId());
      assertThat(kept.status()).isEqualTo(Status.REVIEW_NEEDED);
      assertThat(kept.includedInLocalizedFile()).isFalse();
    }
    var current =
        tmTextUnitCurrentVariantRepository
            .findByLocale_IdAndTmTextUnit_Id(french, destination.getId())
            .getTmTextUnitVariant();
    assertThat(current.getComment()).isEqualTo("Reviewed here");
    assertThat(
            tmTextUnitVariantRepository.findAllByTmTextUnit_IdAndLocale_IdOrderByCreatedDateDesc(
                destination.getId(), french))
        .hasSize(1);
  }

  @Test
  public void conflictingTargetLeavesEveryLocaleAndTheReceiptUntouched() throws Exception {
    var destination = source("Open the menu");
    repositoryService.addRepositoryLocale(repository, "de-DE");
    var german = localeService.findByBcp47Tag("de-DE").getId();
    tmService.addCurrentTMTextUnitVariant(source.getId(), german, "Öffnen");
    var edit = change(source, destination.getContent());
    assertThat(sourceChangeService.save(edit).strings().getFirst().status())
        .isEqualTo(SourceChangeItemStatus.PREVIEWED);
    var existing = tmService.addCurrentTMTextUnitVariant(destination.getId(), french, "Afficher");
    for (var request : List.of(edit, apply(edit))) {
      var result = sourceChangeService.save(request).strings().getFirst();
      assertThat(result.status()).isEqualTo(SourceChangeItemStatus.CONFLICT);
      assertThat(result.error()).contains("fr-FR");
    }
    assertThat(
            tmTextUnitCurrentVariantRepository.findByLocale_IdAndTmTextUnit_Id(
                german, destination.getId()))
        .isNull();
    assertThat(
            tmTextUnitCurrentVariantRepository
                .findByLocale_IdAndTmTextUnit_Id(french, destination.getId())
                .getTmTextUnitVariant()
                .getId())
        .isEqualTo(existing.getId());
    tmService.addCurrentTMTextUnitVariant(destination.getId(), french, "Ouvrir");
    assertThat(sourceChangeService.save(apply(edit)).strings().getFirst().status())
        .isEqualTo(SourceChangeItemStatus.APPLIED);
  }

  @Test
  public void existingDeletedTranslationIsNotRecreated() {
    var destination = source("Open the menu");
    var existing =
        tmService.addTMTextUnitCurrentVariant(destination.getId(), french, "Ouvrir", null);
    tmTextUnitCurrentVariantService.removeCurrentVariant(existing.getId());
    var result =
        sourceChangeService
            .save(apply(change(source, destination.getContent())))
            .strings()
            .getFirst();
    assertThat(result.status()).isEqualTo(SourceChangeItemStatus.CONFLICT);
    assertThat(result.error()).contains("fr-FR");
    assertThat(
            tmTextUnitCurrentVariantRepository
                .findByLocale_IdAndTmTextUnit_Id(french, destination.getId())
                .getTmTextUnitVariant())
        .isNull();
  }

  @Test
  public void skippedLocaleKeepsItsDestinationTranslation() throws Exception {
    repositoryService.addRepositoryLocale(repository, "de-DE");
    var german = localeService.findByBcp47Tag("de-DE").getId();
    var destination = source("Open the menu");
    var existing = tmService.addCurrentTMTextUnitVariant(destination.getId(), german, "Öffnen");
    var saved =
        sourceChangeService
            .save(apply(change(source, destination.getContent())))
            .strings()
            .getFirst();
    assertThat(saved.status()).isEqualTo(SourceChangeItemStatus.APPLIED);
    assertThat(saved.translations())
        .filteredOn(t -> t.localeId().equals(german))
        .extracting(SourceChangeTranslationResult::outcome)
        .containsExactly(SourceChangeTranslationOutcome.SKIPPED);
    assertThat(
            tmTextUnitCurrentVariantRepository
                .findByLocale_IdAndTmTextUnit_Id(german, destination.getId())
                .getTmTextUnitVariant()
                .getId())
        .isEqualTo(existing.getId());
  }

  @Test
  public void changingDonorAfterSearchConflictsOnSave() {
    var edit = change(source, "Open the menu");
    tmService.addCurrentTMTextUnitVariant(source.getId(), french, "Afficher");
    var result = sourceChangeService.save(apply(edit)).strings().getFirst();
    assertThat(result.status()).isEqualTo(SourceChangeItemStatus.CONFLICT);
    assertThat(result.error()).contains("Original translation changed", "fr-FR");
  }

  @Test
  public void loadsIntegrityCheckersOncePerSourceOnlyWhenAddingTranslations() throws Exception {
    repositoryService.addRepositoryLocale(repository, "de-DE");
    repositoryService.addRepositoryLocale(repository, "es");
    tmService.addCurrentTMTextUnitVariant(
        source.getId(), localeService.findByBcp47Tag("de-DE").getId(), "Öffnen");
    var edit = change(source, "Open the menu");
    clearInvocations(integrityCheckerFactory);

    assertThat(sourceChangeService.save(edit).strings().getFirst().status())
        .isEqualTo(SourceChangeItemStatus.PREVIEWED);
    verify(integrityCheckerFactory).getTextUnitCheckers(any());
    assertThat(sourceChangeService.save(apply(edit)).strings().getFirst().status())
        .isEqualTo(SourceChangeItemStatus.APPLIED);
    verify(integrityCheckerFactory, times(2)).getTextUnitCheckers(any());

    var existing = sourceChangeService.save(change(source, "Open the menu")).strings().getFirst();
    assertThat(existing.translations())
        .extracting(SourceChangeTranslationResult::outcome)
        .containsExactlyInAnyOrder(
            SourceChangeTranslationOutcome.KEPT,
            SourceChangeTranslationOutcome.KEPT,
            SourceChangeTranslationOutcome.SKIPPED);
    verify(integrityCheckerFactory, times(2)).getTextUnitCheckers(any());
  }

  @Test
  public void failedTargetIntegrityIsRecordedWithoutBlockingTheSource() throws Exception {
    var edit = change(source, "Open {name}");
    assertThat(
            sourceChangeService
                .save(edit)
                .strings()
                .getFirst()
                .translations()
                .getFirst()
                .integrityError())
        .isNull();
    var checker = new AssetIntegrityChecker();
    checker.setAssetExtension("json");
    checker.setIntegrityCheckerType(
        com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerType
            .MESSAGE_FORMAT);
    repositoryService.updateAssetIntegrityCheckers(repository, Set.of(checker));
    var preview = sourceChangeService.save(edit).strings().getFirst();
    assertThat(preview.translations().getFirst().integrityError()).isNotBlank();
    var saved = sourceChangeService.save(apply(edit)).strings().getFirst();
    assertThat(saved.status()).isEqualTo(SourceChangeItemStatus.APPLIED);
    var variant =
        tmTextUnitCurrentVariantRepository
            .findByLocale_IdAndTmTextUnit_Id(french, saved.newTmTextUnitId())
            .getTmTextUnitVariant();
    assertThat(variant.getStatus()).isEqualTo(Status.TRANSLATION_NEEDED);
    assertThat(variant.isIncludedInLocalizedFile()).isFalse();
    assertThat(variant.getTmTextUnitVariantComments())
        .anyMatch(c -> c.getContent().equals(saved.translations().getFirst().integrityError()));
  }
}
