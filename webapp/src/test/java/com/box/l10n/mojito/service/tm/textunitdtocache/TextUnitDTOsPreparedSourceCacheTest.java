package com.box.l10n.mojito.service.tm.textunitdtocache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TM;
import com.box.l10n.mojito.service.asset.AssetRepository;
import com.box.l10n.mojito.service.assetExtraction.AssetTextUnitToTMTextUnitRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantDTO;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcherParameters;
import com.google.common.collect.ImmutableList;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

/**
 * The warmed root cache must discover prepared rows through the actual source-locale change feed.
 */
public class TextUnitDTOsPreparedSourceCacheTest {
  @Test
  public void nonDefaultSourceWatermarkFindsPreparedIdentityWithoutAnyTargetCurrentVariant() {
    var sourceLocale = new Locale();
    sourceLocale.setId(41L);
    sourceLocale.setBcp47Tag("en-GB");
    var tm = new TM();
    tm.setId(4L);
    var repository = new Repository();
    repository.setTm(tm);
    repository.setSourceLocale(sourceLocale);
    var extraction = new AssetExtraction();
    extraction.setId(40L);
    extraction.setVersion(2L);
    var asset = new Asset();
    asset.setId(7L);
    asset.setVirtual(true);
    asset.setRepository(repository);
    asset.setLastSuccessfulAssetExtraction(extraction);
    var old = new TextUnitDTO();
    old.setTmTextUnitId(100L);
    old.setTmTextUnitVariantId(101L);
    old.setSource("It's ready");
    old.setAssetExtractionId(40L);
    old.setLastSuccessfulAssetExtractionId(40L);
    var prepared = new TextUnitDTO();
    prepared.setTmTextUnitId(200L);
    prepared.setTmTextUnitVariantId(201L);
    prepared.setLocaleId(41L);
    prepared.setSource("It’s ready");
    prepared.setLastSuccessfulAssetExtractionId(40L);

    var before = ZonedDateTime.parse("2025-01-01T00:00:00Z");
    var after = before.plusMinutes(1);
    var cached = new TextUnitDTOsCacheBlobStorageJson();
    cached.setTextUnitDTOs(ImmutableList.of(old));
    cached.setCacheState(new TextUnitDTOsCacheState(40L, 2L, false, before, 102L));
    var cache = new TextUnitDTOsCacheService();
    cache.assetRepository = mock(AssetRepository.class);
    when(cache.assetRepository.findById(7L)).thenReturn(Optional.of(asset));
    cache.textUnitDTOsCacheBlobStorage = mock(TextUnitDTOsCacheBlobStorage.class);
    when(cache.textUnitDTOsCacheBlobStorage.getCacheEntry(7L, 41L)).thenReturn(Optional.of(cached));
    cache.tmTextUnitCurrentVariantRepository = mock(TMTextUnitCurrentVariantRepository.class);
    // Preparation writes a root variant under en-GB. No default-locale or other target exists yet.
    when(cache.tmTextUnitCurrentVariantRepository.findChangesByTmIdAndLocaleIdAndAssetIdSince(
            4L, 41L, 7L, before))
        .thenReturn(List.of(new TMTextUnitCurrentVariantDTO(200L, 201L, 41L, 7L, after, 202L)));
    cache.textUnitSearcher = mock(TextUnitSearcher.class);
    when(cache.textUnitSearcher.search(any())).thenReturn(List.of(prepared));
    cache.tmTextUnitRepository = mock(TMTextUnitRepository.class);
    cache.assetTextUnitToTMTextUnitRepository = mock(AssetTextUnitToTMTextUnitRepository.class);

    var result =
        cache.getTextUnitDTOsForAssetAndLocale(7L, sourceLocale.getId(), true, UpdateType.ALWAYS);

    assertThat(result).containsExactly(old, prepared);
    assertThat(prepared.isUsed()).isFalse();
    var search = ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(cache.textUnitSearcher).search(search.capture());
    assertThat(search.getValue().getLocaleId()).isEqualTo(41L);
    assertThat(search.getValue().getTmTextUnitIds()).containsExactly(200L);
    assertThat(search.getValue().isRootLocaleExcluded()).isFalse();
    assertThat(search.getValue().isPluralFormsFiltered()).isFalse();
    assertThat(search.getValue().getUsedFilter()).isNull();
    verify(cache.tmTextUnitCurrentVariantRepository)
        .findChangesByTmIdAndLocaleIdAndAssetIdSince(4L, 41L, 7L, before);
    verifyNoMoreInteractions(cache.tmTextUnitCurrentVariantRepository);
    verify(cache.textUnitDTOsCacheBlobStorage)
        .putTextUnitDTOs(7L, 41L, result, new TextUnitDTOsCacheState(40L, 2L, false, after, 202L));
    // Extraction state stayed unchanged, so this must exercise the warmed watermark path.
    verifyNoInteractions(cache.tmTextUnitRepository, cache.assetTextUnitToTMTextUnitRepository);
  }
}
