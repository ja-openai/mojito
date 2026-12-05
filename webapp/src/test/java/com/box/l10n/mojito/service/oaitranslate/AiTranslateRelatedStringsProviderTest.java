package com.box.l10n.mojito.service.oaitranslate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateRelatedStringsProvider.RelatedString;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateRelatedStringsProvider.Type;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.Test;

public class AiTranslateRelatedStringsProviderTest {

  private final AssetTextUnitRepository assetTextUnitRepository =
      mock(AssetTextUnitRepository.class);
  private final AiTranslateRelatedStringsProvider provider =
      new AiTranslateRelatedStringsProvider(assetTextUnitRepository, Type.ASSET);

  @Test
  public void assetIncludesOtherStringsAndCommentsInStableNameAndIdOrder() {
    AssetExtraction extraction = extraction(10L, asset(1L, 1L));
    AssetTextUnit current = textUnit(1L, extraction, "screen.title", "Current", "Current comment");
    AssetTextUnit last = textUnit(2L, extraction, "z.other", "Last", null);
    AssetTextUnit second = textUnit(4L, extraction, "a.other", "Second", "Second comment");
    AssetTextUnit first = textUnit(3L, extraction, "a.other", "First", "First comment");
    when(assetTextUnitRepository.findByAssetExtractionId(10L))
        .thenReturn(List.of(last, second, current, first));

    List<RelatedString> expected =
        List.of(
            new RelatedString("First", "First comment"),
            new RelatedString("Second", "Second comment"),
            new RelatedString("Last", null));
    assertEquals(expected, provider.getRelatedStrings(dto(current)));
    assertEquals(expected, provider.getRelatedStrings(dto(current)));
    verify(assetTextUnitRepository).findByAssetExtractionId(10L);
    verifyNoMoreInteractions(assetTextUnitRepository);
  }

  @Test
  public void assetContextStaysWithinExtractionWhenOtherAssetsAndRepositoriesAreCached() {
    Asset originalAsset = asset(1L, 1L);
    List<AssetExtraction> extractions =
        List.of(
            extraction(10L, originalAsset),
            extraction(11L, originalAsset),
            extraction(20L, asset(2L, 1L)),
            extraction(30L, asset(3L, 2L)));
    for (AssetExtraction extraction : extractions) {
      AssetTextUnit current =
          textUnit(extraction.getId() * 10, extraction, "screen.title", "Current", null);
      AssetTextUnit related =
          textUnit(
              extraction.getId() * 10 + 1,
              extraction,
              "screen.action",
              "Related to extraction " + extraction.getId(),
              null);
      when(assetTextUnitRepository.findByAssetExtractionId(extraction.getId()))
          .thenReturn(List.of(current, related));
      assertEquals(
          List.of(new RelatedString(related.getContent(), null)),
          provider.getRelatedStrings(dto(current)));
    }

    TextUnitDTO original = new TextUnitDTO();
    original.setAssetExtractionId(10L);
    original.setAssetTextUnitId(100L);
    assertEquals(
        List.of(new RelatedString("Related to extraction 10", null)),
        provider.getRelatedStrings(original));
  }

  @Test
  public void cachedTextUnitFromAnotherExtractionDoesNotSupplyContext() {
    AssetExtraction firstExtraction = extraction(10L, asset(1L, 1L));
    AssetTextUnit current = textUnit(1L, firstExtraction, "screen.title", "Current", null);
    AssetTextUnit related = textUnit(2L, firstExtraction, "screen.action", "Related", null);
    when(assetTextUnitRepository.findByAssetExtractionId(10L))
        .thenReturn(List.of(current, related));
    when(assetTextUnitRepository.findByAssetExtractionId(20L)).thenReturn(List.of());
    assertEquals(1, provider.getRelatedStrings(dto(current)).size());

    TextUnitDTO mismatched = dto(current);
    mismatched.setAssetExtractionId(20L);
    assertTrue(provider.getRelatedStrings(mismatched).isEmpty());
  }

  @Test
  public void assetContextKeepsExistingCharacterBudgetIncludingCommentsAndOverhead() {
    AssetExtraction extraction = extraction(10L, asset(1L, 1L));
    AssetTextUnit current = textUnit(1L, extraction, "current", "Current", null);
    AssetTextUnit exactLimit =
        textUnit(2L, extraction, "a.context", "x".repeat(9960), "y".repeat(10));
    AssetTextUnit overflow = textUnit(3L, extraction, "b.context", "Overflow", null);
    when(assetTextUnitRepository.findByAssetExtractionId(10L))
        .thenReturn(List.of(overflow, current, exactLimit));

    assertEquals(10000, AiTranslateRelatedStringsProvider.CHARACTER_LIMIT);
    assertEquals(
        List.of(new RelatedString(exactLimit.getContent(), exactLimit.getComment())),
        provider.getRelatedStrings(dto(current)));
  }

  @Test
  public void assetContextOmitsAnOversizedFirstString() {
    AssetExtraction extraction = extraction(10L, asset(1L, 1L));
    AssetTextUnit current = textUnit(1L, extraction, "current", "Current", null);
    AssetTextUnit oversized = textUnit(2L, extraction, "a.context", "x".repeat(9971), null);
    AssetTextUnit afterBudget = spy(textUnit(3L, extraction, "b.context", "Other", null));
    when(assetTextUnitRepository.findByAssetExtractionId(10L))
        .thenReturn(List.of(current, oversized, afterBudget));

    assertTrue(provider.getRelatedStrings(dto(current)).isEmpty());
    verify(afterBudget, never()).getContent();
  }

  @Test
  public void unusableCoordinatesDoNotHideRelatedStringsFromValidUsages() {
    var usages = new AiTranslateRelatedStringsProvider(assetTextUnitRepository, Type.USAGES);
    var extraction = extraction(10L, asset(1L, 1L));
    var current = textUnit(1L, extraction, "current", "Current", null);
    current.setUsages(Set.of("view.ts:2", "other.ts:999999999999:1"));
    var related = textUnit(2L, extraction, "related", "Related", null);
    related.setUsages(Set.of("view.ts:3", "other.ts:1:999999999999"));
    when(assetTextUnitRepository.findByAssetExtractionId(10L))
        .thenReturn(List.of(current, related));

    assertEquals(
        List.of(new RelatedString("Related", null)), usages.getRelatedStrings(dto(current)));
  }

  @Test
  public void noneDoesNotLoadContext() {
    var noneProvider = new AiTranslateRelatedStringsProvider(assetTextUnitRepository, Type.NONE);

    assertTrue(noneProvider.getRelatedStrings(new TextUnitDTO()).isEmpty());
    verifyNoInteractions(assetTextUnitRepository);
  }

  @Test
  public void modeParsingDoesNotDependOnDefaultLocale() {
    Locale original = Locale.getDefault();
    try {
      Locale.setDefault(Locale.forLanguageTag("tr"));
      assertEquals(Type.ID_PREFIX, Type.fromString("id_prefix"));
      assertEquals(Type.ASSET, Type.fromString("asset"));
      assertEquals(Type.NONE, Type.fromString(null));
    } finally {
      Locale.setDefault(original);
    }
  }

  private Asset asset(long id, long repositoryId) {
    Repository repository = new Repository();
    repository.setId(repositoryId);
    Asset asset = new Asset();
    asset.setId(id);
    asset.setRepository(repository);
    asset.setPath("messages.properties");
    return asset;
  }

  private AssetExtraction extraction(long id, Asset asset) {
    AssetExtraction extraction = new AssetExtraction();
    extraction.setId(id);
    extraction.setAsset(asset);
    return extraction;
  }

  private AssetTextUnit textUnit(
      long id, AssetExtraction extraction, String name, String source, String comment) {
    AssetTextUnit textUnit = new AssetTextUnit();
    textUnit.setId(id);
    textUnit.setAssetExtraction(extraction);
    textUnit.setName(name);
    textUnit.setContent(source);
    textUnit.setComment(comment);
    textUnit.setUsages(Set.of());
    return textUnit;
  }

  private TextUnitDTO dto(AssetTextUnit textUnit) {
    TextUnitDTO dto = new TextUnitDTO();
    dto.setAssetTextUnitId(textUnit.getId());
    dto.setAssetExtractionId(textUnit.getAssetExtraction().getId());
    return dto;
  }
}
