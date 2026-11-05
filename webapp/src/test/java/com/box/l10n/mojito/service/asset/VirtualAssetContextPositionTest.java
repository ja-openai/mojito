package com.box.l10n.mojito.service.asset;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TM;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.service.assetExtraction.AssetExtractionRepository;
import com.box.l10n.mojito.service.assetExtraction.AssetExtractionService;
import com.box.l10n.mojito.service.assetExtraction.AssetTextUnitToTMTextUnitRepository;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.pluralform.PluralFormService;
import com.box.l10n.mojito.service.repository.statistics.RepositoryStatisticsJobScheduler;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class VirtualAssetContextPositionTest {
  @Test
  public void movingUnchangedSourceUpdatesPositionWithoutReplacingTranslationIdentity() {
    Fixture fixture = new Fixture();
    VirtualAssetTextUnit input = input("Original source");
    input.setContextPosition(0);

    fixture.save(input, true);

    fixture.assertUpdatedMetadata(0, false);
    verify(fixture.updater.repositoryStatisticsJobScheduler).schedule(10L);
    verify(fixture.updater.tmService, never())
        .addTMTextUnit(any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  public void missingPositionClearsUnchangedAndRevisedSources() {
    for (boolean replace : new boolean[] {false, true}) {
      Fixture unchanged = new Fixture();
      unchanged.save(input("Original source"), replace);
      unchanged.assertUpdatedMetadata(null, false);
      verify(unchanged.updater.repositoryStatisticsJobScheduler).schedule(10L);

      Fixture revised = new Fixture();
      revised.save(input("Revised source"), replace);
      verify(revised.updater.assetExtractionService)
          .createAssetTextUnit(
              40L, "paragraph", "Revised source", null, null, null, false, null, null, null);
      verify(revised.updater.assetTextUnitRepository).deleteById(22L);
      verify(revised.updater.assetTextUnitRepository, never())
          .updateVirtualMetadata(any(), any(), anyBoolean(), any());
    }
  }

  @Test
  public void unchangedPositionAndFlagSkipMetadataReadsWritesAndStatistics() {
    Fixture fixture = new Fixture();
    VirtualAssetTextUnit input = input("Original source");
    input.setContextPosition(2);
    fixture.save(input, false);
    verifyNoInteractions(
        fixture.updater.assetTextUnitRepository, fixture.updater.repositoryStatisticsJobScheduler);
  }

  @Test
  public void flagChangeIsAppliedEvenWhenPositionIsCleared() {
    Fixture fixture = new Fixture();
    VirtualAssetTextUnit input = input("Original source");
    input.setDoNotTranslate(true);
    fixture.save(input, false);
    fixture.assertUpdatedMetadata(null, true);
    verify(fixture.updater.repositoryStatisticsJobScheduler).schedule(10L);
  }

  @Test
  public void multipleMetadataChangesScheduleStatisticsOnce() {
    Fixture fixture = new Fixture();
    VirtualAssetTextUnit moved = input("Original source");
    moved.setContextPosition(0);
    VirtualAssetTextUnit flagged = input("Another source");
    flagged.setName("another");
    flagged.setDoNotTranslate(true);
    TextUnitDTO previous = new TextUnitDTO();
    previous.setAssetTextUnitId(23L);
    previous.setAssetExtractionId(40L);
    previous.setLastSuccessfulAssetExtractionId(40L);

    fixture.updater.saveVirtualTextUnits(
        new HashMap<>(Map.of("moved", moved, "flagged", flagged)),
        new HashMap<>(Map.of("moved", fixture.previous, "flagged", previous)),
        new HashMap<>(),
        fixture.asset,
        false);

    fixture.assertUpdatedMetadata(0, false);
    verify(fixture.updater.assetTextUnitRepository)
        .updateVirtualMetadata(eq(23L), eq(null), eq(true), any(ZonedDateTime.class));
    verify(fixture.updater.repositoryStatisticsJobScheduler).schedule(10L);
  }

  @Test
  public void partialUpdateOnlyChangesTheSubmittedUnit() {
    Fixture fixture = new Fixture();
    TextUnitDTO omitted = new TextUnitDTO();
    omitted.setAssetTextUnitId(23L);
    omitted.setAssetExtractionId(40L);
    omitted.setLastSuccessfulAssetExtractionId(40L);

    fixture.updater.saveVirtualTextUnits(
        new HashMap<>(Map.of("incoming", input("Original source"))),
        new HashMap<>(Map.of("incoming", fixture.previous, "omitted", omitted)),
        new HashMap<>(),
        fixture.asset,
        false);

    fixture.assertUpdatedMetadata(null, false);
  }

  @Test
  public void insertionPassesTheSubmittedPositionToCreation() {
    for (Integer position : new Integer[] {null, 5}) {
      Fixture fixture = new Fixture();
      VirtualAssetTextUnit input = input("New paragraph");
      input.setName("new-paragraph");
      input.setContextPosition(position);
      fixture.save(input, false);

      verify(fixture.updater.assetExtractionService)
          .createAssetTextUnit(
              40L, "new-paragraph", "New paragraph", null, null, null, false, null, null, position);
      verify(fixture.updater.assetTextUnitRepository, never())
          .updateVirtualMetadata(any(), any(), anyBoolean(), any());
    }
  }

  private static VirtualAssetTextUnit input(String source) {
    var input = new VirtualAssetTextUnit();
    input.setName("paragraph");
    input.setContent(source);
    return input;
  }

  private static class Fixture {
    final VirtualTextUnitBatchUpdaterService updater = new VirtualTextUnitBatchUpdaterService();
    final Asset asset = new Asset();
    final TextUnitDTO previous = new TextUnitDTO();

    Fixture() {
      Repository repository = new Repository();
      repository.setId(10L);
      repository.setTm(new TM());
      asset.setRepository(repository);
      AssetExtraction extraction = new AssetExtraction();
      extraction.setId(40L);
      asset.setLastSuccessfulAssetExtraction(extraction);
      previous.setName("paragraph");
      previous.setSource("Original source");
      previous.setAssetTextUnitId(22L);
      previous.setContextPosition(2);
      previous.setTmTextUnitId(11L);
      previous.setAssetExtractionId(40L);
      previous.setLastSuccessfulAssetExtractionId(40L);
      updater.assetTextUnitRepository = mock(AssetTextUnitRepository.class);
      updater.assetTextUnitToTMTextUnitRepository = mock(AssetTextUnitToTMTextUnitRepository.class);
      updater.assetExtractionRepository = mock(AssetExtractionRepository.class);
      updater.assetExtractionService = mock(AssetExtractionService.class);
      when(updater.assetExtractionService.createAssetTextUnit(
              any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any(), any()))
          .thenReturn(new AssetTextUnit());
      updater.tmTextUnitRepository = mock(TMTextUnitRepository.class);
      updater.pluralFormService = mock(PluralFormService.class);
      updater.repositoryStatisticsJobScheduler = mock(RepositoryStatisticsJobScheduler.class);
      updater.tmService = mock(TMService.class);
      TMTextUnit saved = new TMTextUnit();
      saved.setId(99L);
      when(updater.tmService.addTMTextUnit(any(), any(), any(), any(), any(), any(), any(), any()))
          .thenReturn(saved);
    }

    void assertUpdatedMetadata(Integer position, boolean doNotTranslate) {
      verify(updater.assetTextUnitRepository)
          .updateVirtualMetadata(
              eq(22L), eq(position), eq(doNotTranslate), any(ZonedDateTime.class));
    }

    void save(VirtualAssetTextUnit input, boolean replace) {
      boolean unchanged = input.getContent().equals("Original source");
      updater.saveVirtualTextUnits(
          new HashMap<>(Map.of("incoming", input)),
          new HashMap<>(unchanged ? Map.of("incoming", previous) : Map.of()),
          new HashMap<>(Map.of("paragraph", previous)),
          asset,
          replace);
    }
  }
}
