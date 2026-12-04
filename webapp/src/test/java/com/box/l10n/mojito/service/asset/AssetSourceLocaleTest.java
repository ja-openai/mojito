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
  @Autowired RepositoryService repositoryService;
  @Autowired LocaleService localeService;
  @Autowired AssetService assetService;
  @Autowired AssetRepository assetRepository;
  @Autowired VirtualAssetService virtualAssetService;
  @Autowired AssetContentService assetContentService;
  @Autowired AssetExtractionService assetExtractionService;
  @Autowired AssetTextUnitToTMTextUnitRepository assetTextUnitToTMTextUnitRepository;
  @Autowired TMService tmService;

  @Test
  public void extractionReusesExistingTextUnitInRepositorySourceLocale() throws Exception {
    Repository repository = createGermanRepository();
    Asset asset = assetService.createAsset(repository.getId(), "sample.properties", false);
    long id =
        tmService
            .addTMTextUnit(repository.getTm().getId(), asset.getId(), "action", "Weiter", null)
            .getId();

    var content = assetContentService.createAssetContent(asset, "action=Weiter\n");
    assetExtractionService.processAssetAsync(content.getId(), null, null, null, null).get();

    assertActiveTextUnit(asset.getId(), id);
  }

  @Test
  public void virtualBatchReusesExistingTextUnitInRepositorySourceLocale() throws Exception {
    Repository repository = createGermanRepository();
    VirtualAsset virtualAsset = new VirtualAsset();
    virtualAsset.setRepositoryId(repository.getId());
    virtualAsset.setPath("sample");
    long assetId = virtualAssetService.createOrUpdateVirtualAsset(virtualAsset).getId();
    long id =
        tmService
            .addTMTextUnit(repository.getTm().getId(), assetId, "action", "Weiter", null)
            .getId();

    VirtualAssetTextUnit unit = new VirtualAssetTextUnit();
    unit.setName("action");
    unit.setContent("Weiter");
    virtualAssetService.addTextUnits(assetId, List.of(unit)).get();

    assertActiveTextUnit(assetId, id);
  }

  private Repository createGermanRepository() throws RepositoryNameAlreadyUsedException {
    return repositoryService.createRepository(
        testIdWatcher.getEntityName("repository"), "", localeService.findByBcp47Tag("de"), false);
  }

  private void assertActiveTextUnit(long assetId, long expectedId) {
    Asset asset = assetRepository.findById(assetId).orElseThrow();
    assertThat(
            assetTextUnitToTMTextUnitRepository.findUsedMappingsByAssetExtractionId(
                asset.getLastSuccessfulAssetExtraction().getId()))
        .extracting(AssetTextUnitToTMTextUnitRepository.UsedMapping::tmTextUnitId)
        .containsExactly(expectedId);
  }
}
