package com.box.l10n.mojito.service.asset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.entity.AssetTextUnitToTMTextUnit;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.PluralForm;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TM;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.okapi.TextUnitUtils;
import com.box.l10n.mojito.service.assetExtraction.AssetExtractionRepository;
import com.box.l10n.mojito.service.assetExtraction.AssetExtractionService;
import com.box.l10n.mojito.service.assetExtraction.AssetTextUnitToTMTextUnitRepository;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.leveraging.LeveragerByContentForSourceLeveraging;
import com.box.l10n.mojito.service.leveraging.LeveragerByTmTextUnit;
import com.box.l10n.mojito.service.pluralform.PluralFormService;
import com.box.l10n.mojito.service.repository.statistics.RepositoryStatisticsJobScheduler;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.textunitdtocache.TextUnitDTOsCacheService;
import com.box.l10n.mojito.service.tm.textunitdtocache.UpdateType;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import com.google.common.collect.ImmutableList;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** Exercise normal virtual-source activation with a previously prepared, unused TM identity. */
public class VirtualAssetPreparedSourceTest {
  private ThreadBoundTransactionAdvice advice;

  @Before
  public void transactions() {
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    advice = new ThreadBoundTransactionAdvice(manager);
  }

  @After
  public void close() {
    advice.close();
  }

  @Test
  public void addAndReplaceAdoptPreparedSourceWithoutLeveragingOrRewritingTargets()
      throws Exception {
    for (boolean replace : new boolean[] {false, true}) {
      var f = new Fixture();
      try (var byNameLeveraging = mockConstruction(LeveragerByTmTextUnit.class)) {
        f.updater.updateTextUnits(f.asset, List.of(f.input), replace);
        assertThat(byNameLeveraging.constructed()).isEmpty();
      }

      var mapping = ArgumentCaptor.forClass(AssetTextUnitToTMTextUnit.class);
      verify(f.updater.assetTextUnitToTMTextUnitRepository).save(mapping.capture());
      assertThat(mapping.getValue().getTmTextUnit()).isSameAs(f.prepared);
      assertThat(mapping.getValue().getAssetTextUnit()).isSameAs(f.created);
      assertThat(mapping.getValue().getAssetExtraction()).isSameAs(f.extraction);
      if (replace) {
        verify(f.updater.assetTextUnitToTMTextUnitRepository)
            .deleteByAssetTextUnitIdIn(List.of(22L));
        verify(f.updater.assetTextUnitRepository).deleteInBatch(List.of(f.previousAssetTextUnit));
      } else {
        verify(f.updater.assetTextUnitToTMTextUnitRepository).deleteByAssetTextUnitId(22L);
        verify(f.updater.assetTextUnitRepository).deleteById(22L);
      }
      // The owner supplies the source metadata; an omitted position keeps the prior name's
      // position.
      verify(f.updater.assetExtractionService)
          .createAssetTextUnit(
              eq(40L),
              eq("cart.items.one"),
              eq("It’s one item"),
              eq("Item count"),
              same(f.plural),
              eq("There are many items"),
              eq(true),
              isNull(),
              isNull());
      assertThat(f.created.getContextPosition()).isEqualTo(4);
      assertThat(f.asset.getLastSuccessfulAssetExtraction()).isSameAs(f.extraction);
      assertThat(f.extraction.getLastModifiedDate()).isAfter(f.originalUpdate);
      verify(f.updater.assetExtractionRepository).save(f.extraction);
      verify(f.updater.tmTextUnitRepository).getReferenceById(200L);
      verifyNoMoreInteractions(f.updater.tmTextUnitRepository);
      verify(f.updater.textUnitDTOsCacheService)
          .getTextUnitDTOsForAssetAndLocale(7L, 41L, true, UpdateType.ALWAYS);
      verifyNoInteractions(f.updater.tmService, f.updater.leveragerByContentForSourceLeveraging);
      assertThat(f.previous.getSource()).isEqualTo("It's one item");
    }
  }

  private static class Fixture {
    final VirtualTextUnitBatchUpdaterService updater = new VirtualTextUnitBatchUpdaterService();
    final Asset asset = new Asset();
    final AssetExtraction extraction = new AssetExtraction();
    final AssetTextUnit previousAssetTextUnit = new AssetTextUnit();
    final AssetTextUnit created = new AssetTextUnit();
    final TMTextUnit prepared = new TMTextUnit();
    final TextUnitDTO previous = new TextUnitDTO();
    final VirtualAssetTextUnit input = new VirtualAssetTextUnit();
    final PluralForm plural = new PluralForm();
    final ZonedDateTime originalUpdate = ZonedDateTime.parse("2025-01-01T00:00:00Z");

    Fixture() {
      var repository = new Repository();
      repository.setId(10L);
      repository.setTm(new TM());
      var sourceLocale = new Locale();
      sourceLocale.setId(41L);
      sourceLocale.setBcp47Tag("en-GB");
      repository.setSourceLocale(sourceLocale);
      asset.setId(7L);
      asset.setPath("catalog");
      asset.setVirtual(true);
      asset.setRepository(repository);
      extraction.setId(40L);
      extraction.setLastModifiedDate(originalUpdate);
      asset.setLastSuccessfulAssetExtraction(extraction);
      previousAssetTextUnit.setId(22L);
      created.setId(23L);
      prepared.setId(200L);
      plural.setId(1L);
      plural.setName("one");
      previous.setName("cart.items.one");
      previous.setSource("It's one item");
      previous.setComment("Item count");
      previous.setDoNotTranslate(true);
      previous.setTmTextUnitId(100L);
      previous.setAssetTextUnitId(22L);
      previous.setAssetExtractionId(40L);
      previous.setLastSuccessfulAssetExtractionId(40L);
      var unused = new TextUnitDTO();
      unused.setName(previous.getName());
      unused.setSource("It’s one item");
      unused.setComment(previous.getComment());
      unused.setTmTextUnitId(prepared.getId());
      unused.setLastSuccessfulAssetExtractionId(40L);
      assertThat(previous.isUsed()).isTrue();
      assertThat(unused.isUsed()).isFalse();
      input.setName(unused.getName());
      input.setContent(unused.getSource());
      input.setComment(unused.getComment());
      input.setPluralForm("one");
      input.setPluralFormOther("There are many items");
      input.setDoNotTranslate(true);

      updater.assetExtractionService = mock(AssetExtractionService.class);
      when(updater.assetExtractionService.createAssetTextUnit(
              any(), any(), any(), any(), any(), any(), anyBoolean(), any(), any()))
          .thenReturn(created);
      updater.assetTextUnitRepository = mock(AssetTextUnitRepository.class);
      when(updater.assetTextUnitRepository.findContextPositionsByAssetExtractionId(40L))
          .thenReturn(List.of(new AssetTextUnitRepository.ContextPosition("cart.items.one", 4)));
      when(updater.assetTextUnitRepository.getReferenceById(22L)).thenReturn(previousAssetTextUnit);
      updater.assetTextUnitToTMTextUnitRepository = mock(AssetTextUnitToTMTextUnitRepository.class);
      updater.assetExtractionRepository = mock(AssetExtractionRepository.class);
      when(updater.assetExtractionRepository.getReferenceById(40L)).thenReturn(extraction);
      updater.tmTextUnitRepository = mock(TMTextUnitRepository.class);
      when(updater.tmTextUnitRepository.getReferenceById(200L)).thenReturn(prepared);
      updater.tmService = mock(TMService.class);
      updater.textUnitUtils = new TextUnitUtils();
      updater.pluralFormService = mock(PluralFormService.class);
      when(updater.pluralFormService.findByPluralFormString("one")).thenReturn(plural);
      updater.repositoryStatisticsJobScheduler = mock(RepositoryStatisticsJobScheduler.class);
      updater.leveragerByContentForSourceLeveraging =
          mock(LeveragerByContentForSourceLeveraging.class);
      updater.textUnitDTOsCacheService = mock(TextUnitDTOsCacheService.class);
      when(updater.textUnitDTOsCacheService.getTextUnitDTOsForAssetAndLocale(
              7L, 41L, true, UpdateType.ALWAYS))
          .thenReturn(ImmutableList.of(previous, unused));
    }
  }
}
