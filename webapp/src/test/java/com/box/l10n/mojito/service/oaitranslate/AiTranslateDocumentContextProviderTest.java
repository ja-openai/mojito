package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.service.assetcontent.AssetContentBlobStorage;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Data;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Metadata;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Row;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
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

    var snapshot = provider.load(anchor(999, "Start here."), 1L, 3L).orElseThrow();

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

    var units = provider.load(anchor(9, "A new step."), 1L, 3L).orElseThrow().units();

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
    var units = provider.load(anchor(1, "Read this."), 1L, 3L).orElseThrow().units();
    assertThat(units).extracting("targetState").containsExactly("current", "unknown");
    assertThat(units).extracting("previousSource").containsOnlyNulls();
  }

  @Test
  public void insertionAndReorderingFollowLatestTemplateWhileIdsStayUnchanged() {
    List<Row> rows =
        List.of(row(1, "first", "First.", "Premier."), row(2, "last", "Last.", "Dernier."));
    prepare(block("first", "First.") + block("last", "Last."), rows);
    assertThat(provider.load(anchor(1, "First."), 1L, 3L).orElseThrow().units())
        .extracting("tmTextUnitId")
        .containsExactly(1L, 2L);

    prepare(
        block("last", "Last.") + block("middle", "New middle.") + block("first", "First."),
        List.of(rows.get(0), rows.get(1), row(500, "middle", "New middle.", null)));
    assertThat(provider.load(anchor(500, "New middle."), 1L, 3L).orElseThrow().units())
        .extracting("tmTextUnitId")
        .containsExactly(2L, 500L, 1L);
  }

  @Test
  public void sourceAlignmentIsRequiredButMissingTemplateOnlyDisablesMdxOrdering() {
    String source = block("title", "Current.");
    prepare(source, List.of(row(1, "title", "Old.", "Ancien.")));
    assertThat(provider.load(anchor(1, "Current."), 1L, 3L)).isEmpty();

    prepare(source, List.of(row(1, "title", "Current.", null)));
    assertThat(provider.load(anchor(1, "Old."), 1L, 3L)).isEmpty();

    when(blobs.get(2L, 4L, DigestUtils.md5Hex(source), false)).thenReturn(Optional.empty());
    var withoutTemplate = provider.load(anchor(1, "Current."), 1L, 3L).orElseThrow();
    assertThat(withoutTemplate.order()).isEqualTo("UNKNOWN");
    assertThat(withoutTemplate.units()).extracting("source").containsExactly("Current.");
    assertThat(withoutTemplate.units()).extracting("position").containsExactly(-1);

    prepare(source, List.of(row(1, "title", "Current.", null)));
    when(blobs.get(2L, 4L, DigestUtils.md5Hex(source), false))
        .thenReturn(Optional.of(block("title", "Different template.")));
    assertThat(provider.load(anchor(1, "Current."), 1L, 3L).orElseThrow().order())
        .isEqualTo("UNKNOWN");
  }

  @Test
  public void duplicateIdsAndWrongTmSourceCannotBecomeAlignedContext() {
    String source = block("title", "Current.");
    Row current = row(1, "title", "Current.", null);
    for (List<Row> rows :
        List.of(
            List.of(current, current),
            List.of(new Row(1L, "title", "Current.", null, "Old.", null, null, null, null)))) {
      prepare(source, rows);
      assertThat(provider.load(anchor(1, "Current."), 1L, 3L)).isEmpty();
    }
  }

  @Test
  public void extraExtractedRowUsesGenericContextRatherThanIncompleteMdxOrder() {
    prepare(
        block("title", "Current."),
        List.of(
            row(1, "title", "Current.", null),
            row(2, "extra", "Additional current unit.", "Autre texte.")));

    var snapshot = provider.load(anchor(1, "Current."), 1L, 3L).orElseThrow();

    assertThat(snapshot.order()).isEqualTo("UNKNOWN");
    assertThat(snapshot.totalUnitCount()).isEqualTo(2);
    assertThat(snapshot.units()).extracting("tmTextUnitId").containsExactlyInAnyOrder(1L, 2L);
    assertThat(snapshot.units()).extracting("position").containsOnly(-1);
  }

  @Test
  public void branchAndAssetBoundariesCannotBeSubstituted() {
    String source = block("title", "Current.");
    prepare(source, List.of(row(1, "title", "Current.", null)));
    TextUnitDTO otherBranch = anchor(1, "Current.");
    otherBranch.setBranchId(5L);
    when(queries.load(1L, 2L, 5L, 3L))
        .thenReturn(
            Optional.of(
                new Data(
                    new Metadata(2L, 4L, 20L, DigestUtils.md5Hex(source), "guide.mdx"),
                    List.of(row(1, "title", "Current.", null)))));
    assertThat(provider.load(otherBranch, 1L, 3L)).isEmpty();
    verify(blobs, org.mockito.Mockito.never()).get(2L, 5L, DigestUtils.md5Hex(source), false);
  }

  @Test
  public void genericJsonCatalogIncludesAlignedSourceAndTargetsWithoutRawTemplate() {
    prepareGeneric(
        "messages.json",
        4L,
        List.of(
            row(500, "a.new", "A new sentence.", null),
            row(1, "z.existing", "Existing sentence.", "Phrase déjà révisée.")),
        Map.of());
    TextUnitDTO catalog = anchor(500, "A new sentence.");
    catalog.setAssetPath("messages.json");

    var snapshot = provider.load(catalog, 1L, 3L).orElseThrow();

    assertThat(snapshot.order()).isEqualTo("UNKNOWN");
    assertThat(snapshot.complete()).isTrue();
    assertThat(snapshot.units()).extracting("position").containsOnly(-1);
    assertThat(snapshot.units())
        .extracting("source")
        .containsExactly("A new sentence.", "Existing sentence.");
    assertThat(snapshot.units()).extracting("target").containsExactly(null, "Phrase déjà révisée.");
    assertThat(snapshot.units()).extracting("targetState").containsExactly("missing", "current");
    verifyNoInteractions(blobs);
  }

  @Test
  public void virtualAssetHasNoBranchOrRawHashAndPreservesReferenceTargets() {
    prepareGeneric(
        "virtual-page",
        null,
        List.of(
            row(1, "title", "Welcome", "Bienvenue chez nous"), row(2, "body", "New body", null)),
        Map.of());
    TextUnitDTO virtual = anchor(2, "New body");
    virtual.setBranchId(null);
    virtual.setAssetPath("virtual-page");

    var snapshot = provider.load(virtual, 1L, 3L).orElseThrow();

    assertThat(snapshot.branchId()).isNull();
    assertThat(snapshot.sourceRevision()).isNull();
    assertThat(snapshot.order()).isEqualTo("UNKNOWN");
    assertThat(snapshot.units()).extracting("target").containsExactly(null, "Bienvenue chez nous");
    verifyNoInteractions(blobs);
  }

  @Test
  public void explicitAssetPositionsWinOverNamesIdsAndInputOrder() {
    prepareGeneric(
        "virtual-page",
        null,
        List.of(
            positioned(row(1, "a.last", "Last", "Dernier"), 8),
            positioned(row(999, "z.middle", "Inserted in the middle", null), 4),
            positioned(row(5, "m.first", "First", "Premier"), 1)),
        Map.of());
    TextUnitDTO virtual = anchor(999, "Inserted in the middle");
    virtual.setBranchId(null);

    var snapshot = provider.load(virtual, 1L, 3L).orElseThrow();

    assertThat(snapshot.order()).isEqualTo("EXPLICIT_ASSET");
    assertThat(snapshot.units()).extracting("tmTextUnitId").containsExactly(5L, 999L, 1L);
    assertThat(snapshot.units()).extracting("position").containsExactly(1, 4, 8);
  }

  @Test
  public void partialDuplicateOrNegativePositionsCannotInventAnAssetOrder() {
    Row first = row(1, "first", "First", null);
    Row last = row(2, "last", "Last", null);
    for (List<Row> rows :
        List.of(
            List.of(positioned(first, 0), last),
            List.of(positioned(first, 1), positioned(last, 1)),
            List.of(positioned(first, -1), positioned(last, 2)))) {
      prepareGeneric("virtual-page", null, rows, Map.of());
      TextUnitDTO virtual = anchor(1, "First");
      virtual.setBranchId(null);

      var snapshot = provider.load(virtual, 1L, 3L).orElseThrow();

      assertThat(snapshot.order()).isEqualTo("UNKNOWN");
      assertThat(snapshot.units()).extracting("position").containsOnly(-1);
    }
  }

  @Test
  public void currentBranchUsagesRetainRepeatedOccurrencesAndNumericLineColumnOrder() {
    prepareGeneric(
        "messages.json",
        4L,
        List.of(row(1, "action", "Save", "Enregistrer")),
        Map.of(
            1L,
            List.of(
                "screen.tsx:20:3",
                "dialog.tsx:9:2",
                "screen.tsx:2:8",
                "screen.tsx:2:3",
                "screen.tsx:2:3",
                "scope-only.tsx",
                "invalid.tsx:0:0",
                "overflow.tsx:999999999999999999999",
                ":4:2",
                "")));

    var snapshot = provider.load(anchor(1, "Save"), 1L, 3L).orElseThrow();

    assertThat(snapshot.order()).isEqualTo("SOURCE_USAGES");
    assertThat(snapshot.units().getFirst().position()).isEqualTo(-1);
    assertThat(snapshot.units().getFirst().occurrences())
        .containsExactly(
            new AiTranslateDocumentContextProvider.Occurrence("dialog.tsx", 9, 2),
            new AiTranslateDocumentContextProvider.Occurrence("invalid.tsx", null, null),
            new AiTranslateDocumentContextProvider.Occurrence("scope-only.tsx", null, null),
            new AiTranslateDocumentContextProvider.Occurrence("screen.tsx", 2, 3),
            new AiTranslateDocumentContextProvider.Occurrence("screen.tsx", 2, 8),
            new AiTranslateDocumentContextProvider.Occurrence("screen.tsx", 20, 3));
    assertThat(AiTranslateDocumentContextProvider.occurrences(Arrays.asList(null, "", "   ")))
        .isEmpty();
    verifyNoInteractions(blobs);
  }

  @Test
  public void branchlessMergedUsagesDoNotPretendToBelongToOneCurrentSourceFile() {
    prepareGeneric(
        "messages.json",
        null,
        List.of(row(1, "action", "Save", "Enregistrer")),
        Map.of(1L, List.of("screen.tsx:2:3")));
    TextUnitDTO branchless = anchor(1, "Save");
    branchless.setBranchId(null);

    var snapshot = provider.load(branchless, 1L, 3L).orElseThrow();

    assertThat(snapshot.order()).isEqualTo("UNKNOWN");
    assertThat(snapshot.units().getFirst().occurrences()).isEmpty();
  }

  @Test
  public void oversizedTargetDisablesContextButUnavailableMdxStructureKeepsGenericUnits() {
    String source = block("title", "Current.");
    prepare(source, List.of(row(1, "title", "Current.", "x".repeat(256_001))));
    assertThat(provider.load(anchor(1, "Current."), 1L, 3L)).isEmpty();
    prepare("x".repeat(256_001), List.of(row(1, "title", "Current.", null)));
    assertThat(provider.load(anchor(1, "Current."), 1L, 3L).orElseThrow().order())
        .isEqualTo("UNKNOWN");
    prepare("{dynamicExpression}\n", List.of(row(1, "title", "Current.", null)));
    assertThat(provider.load(anchor(1, "Current."), 1L, 3L).orElseThrow().order())
        .isEqualTo("UNKNOWN");
  }

  private void prepare(String source, List<Row> rows) {
    String revision = DigestUtils.md5Hex(source);
    when(queries.load(1L, 2L, 4L, 3L))
        .thenReturn(Optional.of(new Data(new Metadata(2L, 4L, 20L, revision, "guide.mdx"), rows)));
    when(blobs.get(2L, 4L, revision, false)).thenReturn(Optional.of(source));
  }

  private void prepareGeneric(
      String path, Long branchId, List<Row> rows, Map<Long, List<String>> usages) {
    when(queries.load(1L, 2L, branchId, 3L))
        .thenReturn(
            Optional.of(new Data(new Metadata(2L, branchId, 20L, null, path), rows, usages)));
  }

  private static Row positioned(Row row, Integer position) {
    return new Row(
        row.tmTextUnitId(),
        row.name(),
        row.source(),
        row.sourceDescription(),
        row.tmSource(),
        row.target(),
        row.status(),
        row.includedInLocalizedFile(),
        row.previousSource(),
        position);
  }

  private static Row row(long id, String name, String source, String target) {
    return new Row(
        id, name, source, null, source, target, TMTextUnitVariant.Status.APPROVED, true, null);
  }

  private static String block(String id, String source) {
    return "{/* mojito-id: " + id + " */}\n" + source + "\n\n";
  }

  private static TextUnitDTO anchor(long id, String source) {
    TextUnitDTO anchor = new TextUnitDTO();
    anchor.setTmTextUnitId(id);
    anchor.setSource(source);
    anchor.setAssetId(2L);
    anchor.setAssetExtractionId(99L); // Search result's merged extraction is not document identity.
    anchor.setBranchId(4L);
    anchor.setAssetPath("guide.mdx");
    return anchor;
  }
}
