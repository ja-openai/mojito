package com.box.l10n.mojito.service.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TM;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.assetExtraction.AssetExtractionRepository;
import com.box.l10n.mojito.service.assetExtraction.AssetExtractionService;
import com.box.l10n.mojito.service.assetExtraction.AssetTextUnitToTMTextUnitRepository;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.pluralform.PluralFormService;
import com.box.l10n.mojito.service.repository.statistics.RepositoryStatisticsJobScheduler;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.Test;

public class VirtualAssetContextPositionTest {
  @Test
  public void preservesOmittedNullAndValueThroughClientAndQueuedJson() {
    for (JsonInclude.Include inclusion :
        new JsonInclude.Include[] {JsonInclude.Include.ALWAYS, JsonInclude.Include.NON_NULL}) {
      ObjectMapper mapper = new ObjectMapper();
      mapper.setSerializationInclusion(inclusion);
      for (String json :
          new String[] {"{}", "{\"contextPosition\":null}", "{\"contextPosition\":7}"}) {
        VirtualAssetTextUnit input = mapper.readValueUnchecked(json, VirtualAssetTextUnit.class);
        boolean specified = json.contains("contextPosition");
        assertThat(input.hasContextPosition()).isEqualTo(specified);
        assertThat(input.getContextPosition()).isEqualTo(json.contains("7") ? 7 : null);
        String serialized = mapper.writeValueAsStringUnchecked(input);
        assertThat(
                mapper
                    .readValueUnchecked(serialized, com.fasterxml.jackson.databind.JsonNode.class)
                    .has("contextPosition"))
            .isEqualTo(specified);
        var client =
            mapper.readValueUnchecked(
                serialized, com.box.l10n.mojito.rest.entity.VirtualAssetTextUnit.class);
        assertThat(client.hasContextPosition()).isEqualTo(specified);
        VirtualAssetTextUnit queued =
            mapper.readValueUnchecked(
                mapper.writeValueAsStringUnchecked(client), VirtualAssetTextUnit.class);
        assertThat(queued.hasContextPosition()).isEqualTo(specified);
        assertThat(queued.getContextPosition()).isEqualTo(input.getContextPosition());
      }
    }
    assertThatThrownBy(() -> new VirtualAssetTextUnit().setContextPosition(-1))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void movingUnchangedSourceUpdatesPositionWithoutReplacingTranslationIdentity() {
    Fixture fixture = new Fixture();
    VirtualAssetTextUnit input = input("Original source");
    input.setContextPosition(5);

    fixture.save(input, true, Map.of("paragraph", 2));

    assertThat(fixture.existing.getContextPosition()).isEqualTo(5);
    verify(fixture.updater.assetTextUnitRepository).save(fixture.existing);
    verify(fixture.updater.tmService, never())
        .addTMTextUnit(any(), any(), any(), any(), any(), any(), any(), any());
  }

  @Test
  public void omittedPositionPreservesSameNameAcrossSourceEditsAndReplacement() {
    for (boolean replace : new boolean[] {false, true}) {
      Fixture fixture = new Fixture();
      fixture.save(input("Revised source"), replace, Map.of("paragraph", 2));
      assertThat(fixture.created.getContextPosition()).isEqualTo(2);
      verify(fixture.updater.assetTextUnitRepository).deleteById(22L);
    }
  }

  @Test
  public void explicitNullClearsPositionForUnchangedAndChangedSource() {
    for (String source : new String[] {"Original source", "Revised source"}) {
      Fixture fixture = new Fixture();
      VirtualAssetTextUnit input = input(source);
      input.setContextPosition(null);
      fixture.save(input, false, Map.of("paragraph", 2));
      assertThat(
              source.equals("Original source")
                  ? fixture.existing.getContextPosition()
                  : fixture.created.getContextPosition())
          .isNull();
    }
  }

  @Test
  public void anUnpositionedInsertionDoesNotInventAnOrdinal() {
    Fixture fixture = new Fixture();
    VirtualAssetTextUnit input = input("New paragraph");
    input.setName("new-paragraph");
    fixture.save(input, false, Map.of("paragraph", 2));
    assertThat(fixture.created.getContextPosition()).isNull();
  }

  @Test
  public void omittedPositionOnUnchangedSourceDoesNotRewriteMetadata() {
    Fixture fixture = new Fixture();
    fixture.save(input("Original source"), true, Map.of("paragraph", 2));
    assertThat(fixture.existing.getContextPosition()).isEqualTo(2);
    verify(fixture.updater.assetTextUnitRepository, never()).save(any());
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
    final AssetTextUnit existing = new AssetTextUnit();
    final AssetTextUnit created = new AssetTextUnit();
    final TextUnitDTO previous = new TextUnitDTO();

    Fixture() {
      Repository repository = new Repository();
      repository.setId(10L);
      repository.setTm(new TM());
      asset.setRepository(repository);
      AssetExtraction extraction = new AssetExtraction();
      extraction.setId(40L);
      asset.setLastSuccessfulAssetExtraction(extraction);
      existing.setId(22L);
      existing.setContextPosition(2);
      previous.setName("paragraph");
      previous.setSource("Original source");
      previous.setAssetTextUnitId(22L);
      previous.setTmTextUnitId(11L);
      previous.setAssetExtractionId(40L);
      previous.setLastSuccessfulAssetExtractionId(40L);
      updater.assetTextUnitRepository = mock(AssetTextUnitRepository.class);
      when(updater.assetTextUnitRepository.findById(22L)).thenReturn(Optional.of(existing));
      updater.assetTextUnitToTMTextUnitRepository = mock(AssetTextUnitToTMTextUnitRepository.class);
      updater.assetExtractionRepository = mock(AssetExtractionRepository.class);
      updater.assetExtractionService = mock(AssetExtractionService.class);
      when(updater.assetExtractionService.createAssetTextUnit(
              any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any()))
          .thenReturn(created);
      updater.tmTextUnitRepository = mock(TMTextUnitRepository.class);
      updater.pluralFormService = mock(PluralFormService.class);
      updater.repositoryStatisticsJobScheduler = mock(RepositoryStatisticsJobScheduler.class);
      updater.tmService = mock(TMService.class);
      TMTextUnit saved = new TMTextUnit();
      saved.setId(99L);
      when(updater.tmService.addTMTextUnit(any(), any(), any(), any(), any(), any(), any(), any()))
          .thenReturn(saved);
    }

    void save(VirtualAssetTextUnit input, boolean replace, Map<String, Integer> positions) {
      boolean unchanged = input.getContent().equals("Original source");
      updater.saveVirtualTextUnits(
          new HashMap<>(Map.of("incoming", input)),
          new HashMap<>(unchanged ? Map.of("incoming", previous) : Map.of()),
          new HashMap<>(Map.of("paragraph", previous)),
          asset,
          replace,
          positions);
    }
  }
}
