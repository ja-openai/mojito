package com.box.l10n.mojito.service.assetExtraction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.localtm.merger.BranchStateTextUnit;
import com.box.l10n.mojito.localtm.merger.MultiBranchState;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.TextUnitIdMd5DTO;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class AssetExtractionPreparedSourceTest {

  private final TMTextUnitRepository units = mock(TMTextUnitRepository.class);
  private final AssetExtractionService service = service();

  @Test
  public void warmCacheAndAlreadyResolvedUnitsRequireNoDatabaseReads() {
    BranchStateTextUnit cached = unit("cached", null);
    BranchStateTextUnit alreadyResolved = unit("resolved", 30L);
    MultiBranchState result =
        service.resolveTmTextUnitIds(
            7L, state(cached, alreadyResolved), ImmutableMap.of("cached", cached(20L)));

    assertThat(result.getBranchStateTextUnits())
        .extracting(BranchStateTextUnit::getTmTextUnitId)
        .containsExactly(20L, 30L);
    assertThat(service.getBranchStateTextUnitsWithoutId(result)).isEmpty();
    verifyNoInteractions(units);
  }

  @Test
  public void preparedSourceMissingFromCacheIsNotCreatedOrLeveragedAgain() {
    BranchStateTextUnit prepared =
        BranchStateTextUnit.builder()
            .name("garden.welcome")
            .source("Let’s visit the garden")
            .comments("Welcome heading")
            .md5("prepared")
            .build();
    TextUnitDTO previous = cached(10L);
    previous.setName(prepared.getName());
    previous.setSource("Let's visit the garden");
    previous.setComment(prepared.getComments());
    previous.setAssetExtractionId(2L);
    previous.setLastSuccessfulAssetExtractionId(2L);
    when(units.getTextUnitIdMd5DTOByAssetIdAndMd5In(7L, List.of("prepared")))
        .thenReturn(List.of(new TextUnitIdMd5DTO(20L, "prepared")));

    MultiBranchState result =
        service.resolveTmTextUnitIds(7L, state(prepared), ImmutableMap.of("previous", previous));

    assertThat(result.getBranchStateTextUnits()).containsExactly(prepared.withTmTextUnitId(20L));
    ImmutableList<BranchStateTextUnit> toCreate = service.getBranchStateTextUnitsWithoutId(result);
    assertThat(toCreate).isEmpty();
    assertThat(service.getLeveragingMatchesForTextUnits(toCreate, ImmutableList.of(previous)))
        .isEmpty();
    verify(units).getTextUnitIdMd5DTOByAssetIdAndMd5In(7L, List.of("prepared"));
    verifyNoMoreInteractions(units);
  }

  @Test
  public void identitiesAbsentFromTheSameAssetRemainEligibleForCreation() {
    BranchStateTextUnit missing = unit("new", null);
    when(units.getTextUnitIdMd5DTOByAssetIdAndMd5In(7L, List.of("new"))).thenReturn(List.of());

    MultiBranchState result = service.resolveTmTextUnitIds(7L, state(missing), ImmutableMap.of());

    assertThat(service.getBranchStateTextUnitsWithoutId(result)).containsExactly(missing);
    verify(units).getTextUnitIdMd5DTOByAssetIdAndMd5In(7L, List.of("new"));
    verifyNoMoreInteractions(units);
  }

  @Test
  public void missingIdentityReadsAreDeduplicatedAndBoundedWithoutRefreshingCacheHits() {
    List<BranchStateTextUnit> input = new ArrayList<>();
    input.add(unit("cached", null));
    for (int i = 0; i < AssetExtractionService.BATCH_SIZE + 2; i++) {
      input.add(unit("missing-" + i, null));
    }
    input.add(unit("missing-0", null));
    List<List<String>> reads = new ArrayList<>();
    when(units.getTextUnitIdMd5DTOByAssetIdAndMd5In(eq(7L), anyList()))
        .thenAnswer(
            invocation -> {
              List<String> hashes = invocation.getArgument(1);
              reads.add(List.copyOf(hashes));
              return hashes.stream()
                  .map(
                      hash ->
                          new TextUnitIdMd5DTO(100L + Integer.parseInt(hash.substring(8)), hash))
                  .toList();
            });

    MultiBranchState result =
        service.resolveTmTextUnitIds(
            7L,
            new MultiBranchState(ImmutableList.copyOf(input), null),
            ImmutableMap.of("cached", cached(20L)));

    assertThat(reads).hasSize(2);
    assertThat(reads.get(0)).hasSize(AssetExtractionService.BATCH_SIZE);
    assertThat(reads.get(1)).containsExactly("missing-1000", "missing-1001");
    assertThat(reads.stream().flatMap(List::stream).toList())
        .doesNotHaveDuplicates()
        .doesNotContain("cached");
    assertThat(result.getBranchStateTextUnits()).hasSameSizeAs(input);
    assertThat(result.getBranchStateTextUnits().getFirst().getTmTextUnitId()).isEqualTo(20L);
    assertThat(result.getBranchStateTextUnits().getLast().getTmTextUnitId()).isEqualTo(100L);
    assertThat(service.getBranchStateTextUnitsWithoutId(result)).isEmpty();
  }

  private AssetExtractionService service() {
    AssetExtractionService extraction = new AssetExtractionService();
    extraction.tmTextUnitRepository = units;
    return extraction;
  }

  private static MultiBranchState state(BranchStateTextUnit... units) {
    return new MultiBranchState(ImmutableList.copyOf(units), null);
  }

  private static BranchStateTextUnit unit(String md5, Long id) {
    return BranchStateTextUnit.builder()
        .tmTextUnitId(id)
        .md5(md5)
        .name(md5)
        .source("Welcome")
        .build();
  }

  private static TextUnitDTO cached(Long id) {
    TextUnitDTO dto = new TextUnitDTO();
    dto.setTmTextUnitId(id);
    return dto;
  }
}
