package com.box.l10n.mojito.service.asset;

import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.service.assetExtraction.AssetExtractionService;
import com.box.l10n.mojito.service.assetExtraction.AssetTextUnitToTMTextUnitRepository;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.assetcontent.AssetContentService;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryNameAlreadyUsedException;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.test.TestIdWatcher;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;

public class AssetSourceLocaleTest extends ServiceTestBase {
  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();
  @Autowired RepositoryService repositories;
  @Autowired LocaleService locales;
  @Autowired AssetService assetService;
  @Autowired AssetRepository assets;
  @Autowired VirtualAssetService virtualAssets;
  @Autowired AssetContentService contents;
  @Autowired AssetExtractionService extractions;
  @Autowired AssetTextUnitToTMTextUnitRepository mappings;
  @Autowired TMService tm;

  @Test
  public void extractionReusesExistingTextUnitInRepositorySourceLocale() throws Exception {
    Repository repository = createGermanRepository();
    Asset asset = assetService.createAsset(repository.getId(), "sample.properties", false);
    long id =
        tm.addTMTextUnit(repository.getTm().getId(), asset.getId(), "action", "Weiter", null)
            .getId();

    var content = contents.createAssetContent(asset, "action=Weiter\n");
    extractions.processAssetAsync(content.getId(), null, null, null, null).get();

    assertActiveTextUnit(asset.getId(), id);
  }

  @Test
  public void virtualBatchReusesExistingTextUnitInRepositorySourceLocale() throws Exception {
    Repository repository = createGermanRepository();
    VirtualAsset virtualAsset = new VirtualAsset();
    virtualAsset.setRepositoryId(repository.getId());
    virtualAsset.setPath("sample");
    long assetId = virtualAssets.createOrUpdateVirtualAsset(virtualAsset).getId();
    long id =
        tm.addTMTextUnit(repository.getTm().getId(), assetId, "action", "Weiter", null).getId();

    VirtualAssetTextUnit unit = new VirtualAssetTextUnit();
    unit.setName("action");
    unit.setContent("Weiter");
    virtualAssets.addTextUnits(assetId, List.of(unit)).get();

    assertActiveTextUnit(assetId, id);
  }

  private Repository createGermanRepository() throws RepositoryNameAlreadyUsedException {
    return repositories.createRepository(
        testIdWatcher.getEntityName("repository"), "", locales.findByBcp47Tag("de"), false);
  }

  private void assertActiveTextUnit(long assetId, long expectedId) {
    Asset asset = assets.findById(assetId).orElseThrow();
    assertThat(
            mappings.findUsedMappingsByAssetExtractionId(
                asset.getLastSuccessfulAssetExtraction().getId()))
        .extracting(AssetTextUnitToTMTextUnitRepository.UsedMapping::tmTextUnitId)
        .containsExactly(expectedId);
  }
}
