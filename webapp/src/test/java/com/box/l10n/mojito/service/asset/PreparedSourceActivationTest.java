package com.box.l10n.mojito.service.asset;

import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.rest.client.SourceChangeBundleClient;
import com.box.l10n.mojito.rest.client.TextUnitClient;
import com.box.l10n.mojito.rest.client.TextUnitClient.Status;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnit;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnitSearchBody;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItem;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeItemStatus;
import com.box.l10n.mojito.service.assetExtraction.AssetExtractionService;
import com.box.l10n.mojito.service.assetExtraction.AssetTextUnitToTMTextUnitRepository;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.assetcontent.AssetContentService;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.textunitdtocache.TextUnitDTOsCacheService;
import com.box.l10n.mojito.service.tm.textunitdtocache.UpdateType;
import com.box.l10n.mojito.test.TestIdWatcher;
import java.util.List;
import java.util.UUID;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;

public class PreparedSourceActivationTest extends ServiceTestBase {
  @Autowired SourceChangeBundleClient sourceChangeBundleClient;
  @Autowired TextUnitClient textUnitClient;

  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();
  @Autowired RepositoryService repositoryService;
  @Autowired AssetService assetService;
  @Autowired AssetRepository assetRepository;
  @Autowired VirtualAssetService virtualAssetService;
  @Autowired AssetContentService assetContentService;
  @Autowired AssetExtractionService assetExtractionService;
  @Autowired AssetTextUnitToTMTextUnitRepository assetTextUnitToTMTextUnitRepository;
  @Autowired TextUnitDTOsCacheService textUnitDTOsCacheService;
  @Autowired LocaleService localeService;
  @Autowired TMService tmService;

  @Test
  public void extractionActivatesExactReplacementWithoutLeveragingSkippedTranslations()
      throws Exception {
    Repository repository =
        repositoryService.createRepository(
            testIdWatcher.getEntityName("extracted"),
            "",
            localeService.findByBcp47Tag("es"),
            false);
    Asset asset = assetService.createAsset(repository.getId(), "sample.properties", false);
    push(asset, "Continuar...");
    var prepared = prepare(repository, asset, "Continuar…");
    push(asset, "Continuar…");
    assertActivated(asset, prepared);
  }

  @Test
  public void virtualUpdateActivatesExactReplacementWithoutLeveragingSkippedTranslations()
      throws Exception {
    Repository repository =
        repositoryService.createRepository(
            testIdWatcher.getEntityName("virtual"), "", localeService.findByBcp47Tag("de"), false);
    var virtual = new VirtualAsset();
    virtual.setRepositoryId(repository.getId());
    virtual.setPath("sample");
    var assetId = virtualAssetService.createOrUpdateVirtualAsset(virtual).getId();
    Asset asset = assetRepository.findById(assetId).orElseThrow();
    virtualAssetService.addTextUnit(assetId, "button", "Fortfahren...", null, null, null, false);
    var prepared = prepare(repository, asset, "Fortfahren…");
    virtualAssetService.addTextUnit(assetId, "button", "Fortfahren…", null, null, null, false);
    assertActivated(asset, prepared);
  }

  private void push(Asset asset, String source) throws Exception {
    var updated = assetContentService.createAssetContent(asset, "button=" + source + "\n");
    assetExtractionService.processAssetAsync(updated.getId(), null, null, null, null).get();
  }

  private record Prepared(long replacementId, String source, long variantId) {}

  private Prepared prepare(Repository repository, Asset asset, String replacement)
      throws Exception {
    long originalId = activeId(asset);
    long french = repositoryService.addRepositoryLocale(repository, "fr-FR").getLocale().getId();
    long italian = repositoryService.addRepositoryLocale(repository, "it").getLocale().getId();
    tmService.addCurrentTMTextUnitVariant(
        originalId, french, "Continuer", TMTextUnitVariant.Status.REVIEW_NEEDED, true);
    tmService.addCurrentTMTextUnitVariant(originalId, italian, "Continua");
    textUnitDTOsCacheService.getTextUnitDTOsForAssetAndLocale(
        asset.getId(), repository.getSourceLocale().getId(), true, UpdateType.ALWAYS);
    var rows = search(originalId, List.of("fr-FR"));
    assertThat(rows).hasSize(1);
    var item = SourceChangeItem.fromSearchRows(rows, rows.getFirst(), replacement);
    var bundle = new SourceChangeBundle(UUID.randomUUID().toString(), true, List.of(item));

    var preview = sourceChangeBundleClient.save(bundle).strings().getFirst();
    assertThat(preview.status()).isEqualTo(SourceChangeItemStatus.PREVIEWED);
    var result =
        sourceChangeBundleClient
            .save(new SourceChangeBundle(bundle.importId(), false, List.of(item)))
            .strings()
            .getFirst();
    assertThat(result.status()).isEqualTo(SourceChangeItemStatus.APPLIED);
    long replacementId = result.newTmTextUnitId();
    long variantId = result.translations().getFirst().tmTextUnitVariantId();
    assertThat(activeId(asset)).isEqualTo(originalId);
    return new Prepared(replacementId, replacement, variantId);
  }

  private void assertActivated(Asset asset, Prepared prepared) {
    assertThat(activeId(asset)).isEqualTo(prepared.replacementId());
    var targets = search(prepared.replacementId(), List.of("fr-FR", "it"));
    assertThat(targets).hasSize(2).allMatch(row -> prepared.source().equals(row.source()));
    var french =
        targets.stream()
            .filter(row -> row.targetLocale().equals("fr-FR"))
            .findFirst()
            .orElseThrow();
    assertThat(french.tmTextUnitVariantId()).isEqualTo(prepared.variantId());
    assertThat(french.target()).isEqualTo("Continuer");
    assertThat(french.status()).isEqualTo(Status.REVIEW_NEEDED);
    assertThat(french.includedInLocalizedFile()).isTrue();
    var italian =
        targets.stream().filter(row -> row.targetLocale().equals("it")).findFirst().orElseThrow();
    assertThat(italian.tmTextUnitVariantId()).isNull();
    assertThat(italian.target()).isNull();
  }

  private List<TextUnit> search(long sourceId, List<String> locales) {
    var request = new TextUnitSearchBody();
    request.setTmTextUnitIds(List.of(sourceId));
    request.setLocaleTags(locales);
    return textUnitClient.searchTextUnits(request);
  }

  private long activeId(Asset asset) {
    var extraction =
        assetRepository.findById(asset.getId()).orElseThrow().getLastSuccessfulAssetExtraction();
    var used =
        assetTextUnitToTMTextUnitRepository.findUsedMappingsByAssetExtractionId(extraction.getId());
    assertThat(used).hasSize(1);
    return used.iterator().next().tmTextUnitId();
  }
}
