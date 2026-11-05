package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.service.assetcontent.AssetContentBlobStorage;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Data;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Metadata;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Row;
import java.util.List;
import java.util.Optional;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.Test;

public class AiTranslateDocumentContextProviderTest {
  private final AiTranslateDocumentContextQueries queries =
      mock(AiTranslateDocumentContextQueries.class);
  private final AssetContentBlobStorage blobs = mock(AssetContentBlobStorage.class);
  private final AiTranslateDocumentContextProvider provider =
      new AiTranslateDocumentContextProvider(queries, blobs);

  @Test
  public void initialTranslationUsesCurrentDocumentOrderAndStructureNotIdsOrNames() {
    String source =
        """
        {/* mojito-id: z.title */}
        # Welcome

        ---

        {/* mojito-id: a.intro */}
        Start here.

        {/* mojito-id: m.finish */}
        ## Finish
        """;
    prepare(
        source,
        List.of(
            row(2, "m.finish", "Finish", null),
            row(999, "a.intro", "Start here.", null),
            row(40, "z.title", "Welcome", null)));

    var snapshot = provider.load(2L, 4L, 1L, 3L).orElseThrow();

    assertThat(snapshot.units()).extracting("tmTextUnitId").containsExactly(40L, 999L, 2L);
    assertThat(snapshot.units()).extracting("position").containsExactly(0, 2, 3);
    assertThat(snapshot.units())
        .extracting("structure")
        .containsExactly("heading:1", "paragraph:0", "heading:2");
    assertThat(snapshot.units()).extracting("targetState").containsOnly("missing");
    assertThat(snapshot.order()).isEqualTo("MDX_BLOCKS");
    assertThat(snapshot.assetExtractionId()).isEqualTo(20L);
    assertThat(snapshot.branchId()).isEqualTo(4L);
    assertThat(snapshot.sourceRevision()).isEqualTo(DigestUtils.md5Hex(source));
    assertThat(snapshot.complete()).isTrue();
    assertThat(snapshot.totalUnitCount()).isEqualTo(3);
    verify(queries).load(1L, 2L, 4L, 3L);
  }

  @Test
  public void incrementalContextRetainsHumanTargetsAndProvenPriorSource() {
    prepare(
        block("heading", "Welcome") + block("new", "A new step.") + block("changed", "Next step."),
        List.of(
            row(1, "heading", "Welcome", "Bienvenue, chers lecteurs."),
            row(9, "new", "A new step.", null),
            new Row(
                2L,
                "changed",
                "Next step.",
                "Instruction",
                "Next step.",
                "Dernière étape.",
                TMTextUnitVariant.Status.TRANSLATION_NEEDED,
                true,
                "Final step.")));

    var units = provider.load(2L, 4L, 1L, 3L).orElseThrow().units();

    assertThat(units.getFirst().target()).isEqualTo("Bienvenue, chers lecteurs.");
    assertThat(units.getFirst().targetState()).isEqualTo("current");
    assertThat(units.get(1).target()).isNull();
    assertThat(units.get(1).targetState()).isEqualTo("missing");
    assertThat(units.get(2).targetState()).isEqualTo("stale");
    assertThat(units.get(2).previousSource()).isEqualTo("Final step.");
  }

  @Test
  public void reviewStatusDoesNotInventStalenessOrPriorSource() {
    prepare(
        block("review", "Read this.") + block("flagged", "Continue."),
        List.of(
            new Row(
                1L,
                "review",
                "Read this.",
                null,
                "Read this.",
                "Lisez ceci.",
                TMTextUnitVariant.Status.REVIEW_NEEDED,
                true,
                null),
            new Row(
                2L,
                "flagged",
                "Continue.",
                null,
                "Continue.",
                "Continuez.",
                TMTextUnitVariant.Status.TRANSLATION_NEEDED,
                true,
                null)));
    var units = provider.load(2L, 4L, 1L, 3L).orElseThrow().units();
    assertThat(units).extracting("targetState").containsExactly("current", "unknown");
    assertThat(units).extracting("previousSource").containsOnlyNulls();
  }

  @Test
  public void insertionAndReorderingFollowLatestTemplateWhileIdsStayUnchanged() {
    List<Row> rows =
        List.of(row(1, "first", "First.", "Premier."), row(2, "last", "Last.", "Dernier."));
    prepare(block("first", "First.") + block("last", "Last."), rows);
    assertThat(provider.load(2L, 4L, 1L, 3L).orElseThrow().units())
        .extracting("tmTextUnitId")
        .containsExactly(1L, 2L);

    prepare(
        block("last", "Last.") + block("middle", "New middle.") + block("first", "First."),
        List.of(rows.get(0), rows.get(1), row(500, "middle", "New middle.", null)));
    assertThat(provider.load(2L, 4L, 1L, 3L).orElseThrow().units())
        .extracting("tmTextUnitId")
        .containsExactly(2L, 500L, 1L);
  }

  @Test
  public void oversizedMdxStopsContextProcessing() {
    String source = block("title", "Current.");
    prepare(
        source + " ".repeat(AiTranslateDocumentContextProvider.MAX_CHARACTERS - source.length()),
        List.of(row(1, "title", "Current.", null)));
    assertThat(provider.load(2L, 4L, 1L, 3L).orElseThrow().order()).isEqualTo("MDX_BLOCKS");

    prepare(
        source
            + " ".repeat(AiTranslateDocumentContextProvider.MAX_CHARACTERS - source.length() + 1),
        List.of(row(1, "title", "Current.", null)));
    assertThatThrownBy(() -> provider.load(2L, 4L, 1L, 3L))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("AI context limit");
  }

  @Test
  public void missingTemplateOrUnprovenAlignmentDisablesDocumentMode() {
    String source = block("title", "Current.");
    prepare(source, List.of(row(1, "title", "Old.", "Ancien.")));
    assertThat(provider.load(2L, 4L, 1L, 3L)).isEmpty();

    prepare(source, List.of(row(1, "title", "Current.", null)));
    when(blobs.get(2L, 4L, DigestUtils.md5Hex(source), false)).thenReturn(Optional.empty());
    assertThat(provider.load(2L, 4L, 1L, 3L)).isEmpty();
  }

  @Test
  public void duplicateOrExtraRowsAndWrongTmSourceCannotBecomeAlignedContext() {
    String source = block("title", "Current.");
    Row current = row(1, "title", "Current.", null);
    for (List<Row> rows :
        List.of(
            List.of(current, current),
            List.of(current, row(2, "extra", "Unrelated.", null)),
            List.of(new Row(1L, "title", "Current.", null, "Old.", null, null, null, null)))) {
      prepare(source, rows);
      assertThat(provider.load(2L, 4L, 1L, 3L)).isEmpty();
    }
  }

  @Test
  public void branchAndAssetBoundariesCannotBeSubstituted() {
    String source = block("title", "Current.");
    prepare(source, List.of(row(1, "title", "Current.", null)));
    when(queries.load(1L, 2L, 5L, 3L))
        .thenReturn(
            Optional.of(
                new Data(
                    new Metadata(2L, 4L, 20L, DigestUtils.md5Hex(source), "guide.mdx"),
                    List.of(row(1, "title", "Current.", null)))));
    assertThat(provider.load(2L, 5L, 1L, 3L)).isEmpty();
    verify(blobs, org.mockito.Mockito.never()).get(2L, 5L, DigestUtils.md5Hex(source), false);
  }

  @Test
  public void genericCatalogAndMissingBranchDoNotGuessDocumentBoundaries() {
    assertThat(provider.load(2L, null, 1L, 3L)).isEmpty();
    verifyNoInteractions(queries);
    when(queries.load(1L, 2L, 4L, 3L))
        .thenReturn(
            Optional.of(
                new Data(
                    new Metadata(2L, 4L, 20L, "hash", "messages.json"),
                    List.of(row(1, "title", "Current.", null)))));
    assertThat(provider.load(2L, 4L, 1L, 3L)).isEmpty();
    verifyNoInteractions(blobs);
  }

  @Test
  public void oversizedTemplateTargetsAndUnsupportedMdxDoNotPretendCompleteCoverage() {
    String source = block("title", "Current.");
    prepare(source, List.of(row(1, "title", "Current.", "x".repeat(256_001))));
    assertThat(provider.load(2L, 4L, 1L, 3L)).isEmpty();
    prepare("{dynamicExpression}\n", List.of(row(1, "title", "Current.", null)));
    assertThat(provider.load(2L, 4L, 1L, 3L)).isEmpty();
  }

  private void prepare(String source, List<Row> rows) {
    String revision = DigestUtils.md5Hex(source);
    when(queries.load(1L, 2L, 4L, 3L))
        .thenReturn(Optional.of(new Data(new Metadata(2L, 4L, 20L, revision, "guide.mdx"), rows)));
    when(blobs.get(2L, 4L, revision, false)).thenReturn(Optional.of(source));
  }

  private static Row row(long id, String name, String source, String target) {
    return new Row(
        id, name, source, null, source, target, TMTextUnitVariant.Status.APPROVED, true, null);
  }

  private static String block(String id, String source) {
    return "{/* mojito-id: " + id + " */}\n" + source + "\n\n";
  }
}
