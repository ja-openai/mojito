package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextProvider.Snapshot;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextProvider.Unit;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentRequest.CompletionDocumentInput;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentRequest.Document;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput.TextUnit;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class AiTranslateDocumentRequestTest {

  private final ObjectMapper objectMapper = new ObjectMapper();
  private final AiTranslateDocumentRequest builder = new AiTranslateDocumentRequest(objectMapper);

  @Test
  public void smallUnorderedVirtualAssetIncludesFullBilingualContext() {
    Unit existing = unit(1, -1, "A title", "Un titre révisé");
    Unit added = unit(99, -1, "New paragraph", null);
    Snapshot virtual =
        new Snapshot(10L, 20L, "UNKNOWN", List.of(existing, added), 2, true, null, null);

    CompletionDocumentInput result =
        builder.build("fr", virtual, List.of(selected(added))).getFirst();

    assertThat(result.document().coverage()).isEqualTo("complete");
    assertThat(result.document().order()).isEqualTo("UNKNOWN");
    assertThat(result.document().units()).hasSize(2);
    assertThat(result.document().units().getFirst().existingTarget().content())
        .isEqualTo("Un titre révisé");
    assertThat(result.selectedTextUnitIds()).containsExactly(99L);
  }

  @Test
  public void explicitAssetPositionsWorkWithoutTemplateOrBranch() {
    Unit first = unit(10, 0, "First", "Premier");
    Unit inserted = unit(99, 5, "Inserted", null);
    Unit last = unit(20, 10, "Last", "Dernier");
    Snapshot virtual =
        new Snapshot(
            10L, 20L, "EXPLICIT_ASSET", List.of(last, inserted, first), 3, true, null, null);

    CompletionDocumentInput result =
        builder.build("fr", virtual, List.of(selected(inserted))).getFirst();

    assertThat(result.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(10L, 99L, 20L);
    assertThat(result.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::position)
        .containsExactly(0, 5, 10);
  }

  @Test
  public void largeCatalogChoosesSharedFileContextInsteadOfUnrelatedPrefix() {
    Unit unrelated = located(1, "x".repeat(30_000), "unrelated.ts", 1, 1);
    Unit later = located(2, "After", "view.ts", 12, 9);
    Unit added = located(99, "New", "view.ts", 12, 5);
    Unit before = located(3, "Before", "view.ts", 12, 1);
    Snapshot snapshot =
        new Snapshot(
            10L,
            20L,
            "SOURCE_USAGES",
            List.of(unrelated, later, added, before),
            4,
            true,
            30L,
            null);
    CompletionDocumentInput full =
        builder.build("fr", snapshot, List.of(selected(added))).getFirst();
    int limit = bytes(retain(full, 2L, 3L, 99L));

    CompletionDocumentInput result =
        new AiTranslateDocumentRequest(objectMapper, limit, 64)
            .build("fr", snapshot, List.of(selected(added)))
            .getFirst();

    assertThat(result.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(3L, 99L, 2L);
    assertThat(result.document().coverage()).isEqualTo("partial");
    assertThat(result.document().units())
        .allSatisfy(unit -> assertThat(unit.position()).isEqualTo(-1));
  }

  @Test
  public void repeatedOccurrencesRetainSeparateScopesAndProximityWithinEachFile() {
    Unit selected =
        new Unit(
            99L,
            -1,
            null,
            "Shared",
            null,
            null,
            "missing",
            null,
            List.of(
                new AiTranslateDocumentContextProvider.Occurrence("a.ts", 10, 1),
                new AiTranslateDocumentContextProvider.Occurrence("b.ts", 20, 1)),
            false);
    Unit left = located(1, "Near A", "a.ts", 9, 1);
    Unit right = located(2, "Near B", "b.ts", 21, 1);
    Unit distant = located(3, "x".repeat(25_000), "a.ts", 1, 1);
    Snapshot snapshot =
        new Snapshot(
            10L, 20L, "SOURCE_USAGES", List.of(distant, selected, right, left), 4, true, 30L, null);
    CompletionDocumentInput full =
        builder.build("fr", snapshot, List.of(selected(selected))).getFirst();
    int limit = bytes(retain(full, 99L, 1L, 2L));

    CompletionDocumentInput result =
        new AiTranslateDocumentRequest(objectMapper, limit, 64)
            .build("fr", snapshot, List.of(selected(selected)))
            .getFirst();

    assertThat(result.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(1L, 99L, 2L);
    assertThat(result.document().units().get(1).occurrences()).hasSize(2);
    assertThat(result.selectedTextUnitIds()).containsExactly(99L);
    assertThat(bytes(result)).isLessThanOrEqualTo(limit);
  }

  @Test
  public void oversizedUsageListStillProvidesSameFileContextForSelectedText() {
    String path = "views/greeting.xml";
    var occurrences = new ArrayList<AiTranslateDocumentContextProvider.Occurrence>();
    for (int line = 1; line <= 1_000; line++) {
      occurrences.add(new AiTranslateDocumentContextProvider.Occurrence(path, line, 1));
    }
    Unit greeting =
        new Unit(1L, -1, null, "Hello", null, null, "missing", null, occurrences, false);
    Unit neighbor = located(2, "Welcome", path, 1_001, 1);
    Unit unrelated = located(3, "x".repeat(32_768), "other.xml", 1, 1);
    Snapshot snapshot =
        new Snapshot(
            10L, 20L, "SOURCE_USAGES", List.of(greeting, neighbor, unrelated), 3, true, 30L, null);

    var request = builder.build("fr", snapshot, List.of(selected(greeting))).getFirst();

    assertThat(request.selectedTextUnitIds()).containsExactly(1L);
    assertThat(request.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::source)
        .containsExactly("Hello", "Welcome");
    assertThat(request.document().units().getFirst().occurrences()).isEmpty();
    assertThat(bytes(request)).isLessThanOrEqualTo(AiTranslateDocumentRequest.MAX_INPUT_BYTES);
  }

  @Test
  public void unavailableInventoryDoesNotPretendSelectedTextIsWholeAsset() {
    Unit selected = unit(99, -1, "Selected", null);
    Snapshot unavailable = new Snapshot(10L, 20L, "UNKNOWN", List.of(), -1, false, null, null);

    CompletionDocumentInput result =
        builder.build("fr", unavailable, List.of(selected(selected))).getFirst();

    assertThat(result.document().coverage()).isEqualTo("unavailable");
    assertThat(result.document().totalUnitCount()).isEqualTo(-1);
    assertThat(result.document().omittedUnitCount()).isEqualTo(-1);
    assertThat(result.selectedTextUnitIds()).containsExactly(99L);
  }

  private static Unit located(long id, String source, String path, int line, int column) {
    return new Unit(
        id,
        -1,
        null,
        source,
        null,
        null,
        "missing",
        null,
        List.of(new AiTranslateDocumentContextProvider.Occurrence(path, line, column)),
        false);
  }

  @Test
  public void initialTranslationSharesOneOrderedDocumentAndExplicitSelection() {
    Unit title = unit(80, 0, "A short guide", null);
    Unit intro = unit(20, 1, "Start here.", null);
    Unit action = unit(5, 3, "Continue.", null);

    CompletionDocumentInput input =
        builder
            .build(
                "fr",
                snapshot(action, title, intro),
                List.of(selected(action), selected(title), selected(intro)))
            .getFirst();

    assertThat(input.selectedTextUnitIds()).containsExactly(80L, 20L, 5L);
    assertThat(input.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(80L, 20L, 5L);
    assertThat(input.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::position)
        .containsExactly(0, 1, 3);
    assertThat(input.document().coverage()).isEqualTo("complete");
    assertThat(input.document().omittedUnitCount()).isZero();
    assertThat(input.document().sourceRevision()).isEqualTo("revision-one");
    assertThat(input.document().branchId()).isEqualTo(30L);
    assertThat(objectMapper.valueToTree(input).has("textUnitsToTranslate")).isFalse();
  }

  @Test
  public void incrementalAdditionUsesExistingTranslationsAsReferenceOnly() {
    Unit opening = unit(1, 0, "Welcome.", "Bienvenue.");
    Unit addition = unit(2, 1, "Read this guide.", null);
    Unit closing = unit(3, 2, "Thank you.", "Merci beaucoup.");

    CompletionDocumentInput input =
        builder
            .build("fr", snapshot(opening, addition, closing), List.of(selected(addition)))
            .getFirst();

    assertThat(input.selectedTextUnitIds()).containsExactly(2L);
    assertThat(input.document().units().getFirst().existingTarget().content())
        .isEqualTo("Bienvenue.");
    assertThat(input.document().units().getLast().existingTarget().content())
        .isEqualTo("Merci beaucoup.");
    assertThat(input.document().units().get(1).existingTarget()).isNull();
    assertThat(input.document().units().get(1).targetState()).isEqualTo("missing");
    assertThat(opening.target()).isEqualTo("Bienvenue.");
    assertThat(closing.target()).isEqualTo("Merci beaucoup.");
  }

  @Test
  public void changedSourceRetainsProvenPriorSourceAndSelectedMetadata() {
    Unit changed =
        new Unit(
            1L,
            0,
            "paragraph",
            "Open two files.",
            "Instructions",
            "Ouvrez un fichier.",
            "stale",
            "Open one file.",
            List.of(),
            false);
    TextUnit.ExistingTarget existing =
        new TextUnit.ExistingTarget(
            changed.target(),
            "Preserve the formal register.",
            true,
            List.of("Missing placeholder"));
    TextUnit selection =
        new TextUnit(
            1L,
            changed.source(),
            changed.sourceDescription(),
            existing,
            List.of(new TextUnit.GlossaryTerm("file", null, "fichier", null, false)),
            List.of());

    var result =
        builder
            .build("fr", snapshot(changed), List.of(selection))
            .getFirst()
            .document()
            .units()
            .getFirst();

    assertThat(result.targetState()).isEqualTo("stale");
    assertThat(result.previousSource()).isEqualTo("Open one file.");
    assertThat(result.existingTarget()).isEqualTo(existing);
    assertThat(result.glossaryTerms()).hasSize(1);
  }

  @Test
  public void targetThatDiffersFromProvenPairDoesNotInheritItsStaleRelationship() {
    Unit changed =
        new Unit(
            1L,
            0,
            "paragraph",
            "Two files.",
            null,
            "Un fichier.",
            "stale",
            "One file.",
            List.of(),
            false);
    TextUnit selection =
        new TextUnit(
            1L,
            changed.source(),
            null,
            new TextUnit.ExistingTarget("Deux fichiers.", null, false, List.of()),
            List.of(),
            List.of());

    var result =
        builder
            .build("fr", snapshot(changed), List.of(selection))
            .getFirst()
            .document()
            .units()
            .getFirst();

    assertThat(result.targetState()).isEqualTo("unknown");
    assertThat(result.previousSource()).isNull();
  }

  @Test
  public void currentDocumentPositionWinsOverSelectionOrderAndIdentity() {
    Unit moved = unit(1, 5, "Moved near the end.", null);
    Unit inserted = unit(90, 1, "Inserted before existing content.", null);
    Unit original = unit(5, 3, "Original content.", null);

    CompletionDocumentInput input =
        builder
            .build(
                "fr",
                snapshot(moved, original, inserted),
                List.of(selected(moved), selected(inserted)))
            .getFirst();

    assertThat(input.selectedTextUnitIds()).containsExactly(90L, 1L);
    assertThat(input.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(90L, 5L, 1L);
  }

  @Test
  public void boundedContextNearDocumentEndDoesNotTakeAnArbitraryPrefix() {
    List<Unit> units = paragraphs(6, 300);
    Snapshot snapshot = snapshot(units.toArray(Unit[]::new));
    CompletionDocumentInput full =
        builder.build("fr", snapshot, List.of(selected(units.getLast()))).getFirst();
    int limit = bytes(retain(full, 5L, 6L));

    CompletionDocumentInput bounded =
        new AiTranslateDocumentRequest(objectMapper, limit, 64)
            .build("fr", snapshot, List.of(selected(units.getLast())))
            .getFirst();

    assertThat(bounded.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(5L, 6L);
    assertThat(bounded.document().coverage()).isEqualTo("partial");
    assertThat(bounded.document().omittedUnitCount()).isEqualTo(4);
    assertThat(bytes(bounded)).isLessThanOrEqualTo(limit);
  }

  @Test
  public void oversizedImmediateNeighborDoesNotHideTheOtherNeighbor() {
    Unit before = unit(1, 0, "x".repeat(30_000), null);
    Unit selected = unit(2, 2, "New text", null);
    Unit after = unit(3, 4, "Nearby reference", "Référence proche");
    Snapshot snapshot = snapshot(before, selected, after);
    CompletionDocumentInput full =
        builder.build("fr", snapshot, List.of(selected(selected))).getFirst();
    int limit = bytes(retain(full, 2L, 3L));

    CompletionDocumentInput bounded =
        new AiTranslateDocumentRequest(objectMapper, limit, 64)
            .build("fr", snapshot, List.of(selected(selected)))
            .getFirst();

    assertThat(bounded.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(2L, 3L);
    assertThat(bounded.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::position)
        .containsExactly(2, 4);
  }

  @Test
  public void localNeighborsThenContainingHeadingPrecedeMoreDistantBodyText() {
    List<Unit> units = paragraphs(6, 200);
    units.set(
        0, new Unit(1L, 0, "heading:1", "Topic", null, null, "missing", null, List.of(), false));
    Snapshot snapshot = snapshot(units.toArray(Unit[]::new));
    CompletionDocumentInput full =
        builder.build("fr", snapshot, List.of(selected(units.get(4)))).getFirst();
    int limit = bytes(retain(full, 1L, 4L, 5L, 6L));

    CompletionDocumentInput bounded =
        new AiTranslateDocumentRequest(objectMapper, limit, 64)
            .build("fr", snapshot, List.of(selected(units.get(4))))
            .getFirst();

    assertThat(bounded.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(1L, 4L, 5L, 6L);
  }

  @Test
  public void unknownOrderDoesNotUseIdsAsProximity() {
    List<Unit> units = paragraphs(5, 300);
    Snapshot snapshot = new Snapshot(10L, 20L, "UNKNOWN", units, 5, true, 30L, "revision-one");
    CompletionDocumentInput full =
        builder.build("fr", snapshot, List.of(selected(units.get(2)))).getFirst();
    int limit = bytes(retain(full, 2L, 3L));

    CompletionDocumentInput bounded =
        new AiTranslateDocumentRequest(objectMapper, limit, 64)
            .build("fr", snapshot, List.of(selected(units.get(2))))
            .getFirst();

    assertThat(bounded.document().units())
        .extracting(AiTranslateDocumentRequest.Unit::tmTextUnitId)
        .containsExactly(3L);
    assertThat(bounded.document().order()).isEqualTo("UNKNOWN");
    assertThat(bounded.document().coverage()).isEqualTo("partial");
  }

  @Test
  public void byteBudgetIncludesEscapesAndMultibyteText() {
    Unit selected = unit(1, 0, "\"日本語\"\n".repeat(30), "\"Français\"\n".repeat(30));
    CompletionDocumentInput input =
        builder.build("fr", snapshot(selected), List.of(selected(selected))).getFirst();
    int exactBytes =
        objectMapper.writeValueAsStringUnchecked(input).getBytes(StandardCharsets.UTF_8).length;

    assertThat(
            new AiTranslateDocumentRequest(objectMapper, exactBytes, 64)
                .build("fr", snapshot(selected), List.of(selected(selected))))
        .containsExactly(input);
    assertThatThrownBy(
            () ->
                new AiTranslateDocumentRequest(objectMapper, exactBytes - 1, 64)
                    .build("fr", snapshot(selected), List.of(selected(selected))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("exceeds the request size limit");
  }

  @Test
  public void splitsSelectedIdsWithoutDroppingOrDuplicatingRequestedWork() {
    List<Unit> units = paragraphs(5, 40);

    List<CompletionDocumentInput> requests =
        new AiTranslateDocumentRequest(objectMapper, 32_768, 2)
            .build(
                "fr",
                snapshot(units.toArray(Unit[]::new)),
                units.stream().map(AiTranslateDocumentRequestTest::selected).toList());

    assertThat(requests)
        .extracting(CompletionDocumentInput::selectedTextUnitIds)
        .containsExactly(List.of(1L, 2L), List.of(3L, 4L), List.of(5L));
    assertThat(requests).allSatisfy(request -> assertThat(request.document().units()).hasSize(5));
    assertThat(requests)
        .allSatisfy(request -> assertThat(bytes(request)).isLessThanOrEqualTo(32_768));
  }

  @Test
  public void referenceTargetPreservesRejectionWithoutClaimingNoErrors() {
    Unit ref =
        new Unit(1L, 0, null, "Hello {name}", null, "Bonjour", "unknown", null, List.of(), true);
    Unit added = unit(2L, 1, "Continue", null);
    var result = builder.build("fr", snapshot(ref, added), List.of(selected(added))).getFirst();
    var target = result.document().units().getFirst().existingTarget();
    assertThat(target.hasBrokenPlaceholders()).isTrue();
    assertThat(target.integrityCheckErrors()).isNull();
  }

  @Test
  public void largeDocumentsDoNotReserializeEveryRetainedUnitPerCandidate() {
    class CountingMapper extends ObjectMapper {
      int documentUnitsSerialized;

      @Override
      public byte[] writeValueAsBytes(Object value) {
        if (value instanceof CompletionDocumentInput input)
          documentUnitsSerialized += input.document().units().size();
        return super.writeValueAsBytes(value);
      }
    }
    CountingMapper counting = new CountingMapper();
    AiTranslateService.configureObjectMapper(counting);
    List<Unit> units = paragraphs(256, 35);
    int limit = 2_000;
    CompletionDocumentInput result =
        new AiTranslateDocumentRequest(counting, limit, 64)
            .build("fr", snapshot(units.toArray(Unit[]::new)), List.of(selected(units.get(240))))
            .getFirst();
    assertThat(counting.writeValueAsBytes(result).length).isLessThanOrEqualTo(limit);
    assertThat(counting.documentUnitsSerialized).isLessThan(3 * units.size());
  }

  @Test
  public void splitsBySerializedSizeBeforeAddingOptionalContext() {
    List<Unit> units = paragraphs(3, 800);
    Snapshot snapshot = snapshot(units.toArray(Unit[]::new));
    CompletionDocumentInput full =
        builder
            .build("fr", snapshot, List.of(selected(units.get(0)), selected(units.get(1))))
            .getFirst();
    int limit = bytes(retain(full, 1L, 2L));

    List<CompletionDocumentInput> requests =
        new AiTranslateDocumentRequest(objectMapper, limit, 64)
            .build(
                "fr",
                snapshot,
                units.stream().map(AiTranslateDocumentRequestTest::selected).toList());

    assertThat(requests)
        .extracting(CompletionDocumentInput::selectedTextUnitIds)
        .containsExactly(List.of(1L, 2L), List.of(3L));
    assertThat(requests)
        .allSatisfy(request -> assertThat(bytes(request)).isLessThanOrEqualTo(limit));
  }

  @Test
  public void individuallyOversizedSelectionFailsWithoutTruncation() {
    Unit selected = unit(1, 0, "x".repeat(32_768), null);

    assertThatThrownBy(() -> builder.build("fr", snapshot(selected), List.of(selected(selected))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Selected document text unit 1 exceeds");
    assertThat(selected.source()).hasSize(32_768);
  }

  @Test
  public void rejectsDuplicateSelectedIdsAndMismatchedSourceBeforeBuildingAnyRequest() {
    Unit context = unit(1, 0, "Current source", null);

    assertThatThrownBy(
            () ->
                builder.build(
                    "fr", snapshot(context), List.of(selected(context), selected(context))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("unique");
    assertThatThrownBy(
            () ->
                builder.build(
                    "fr", snapshot(context), List.of(selected(unit(1, 0, "Old source", null)))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("no longer matches");
    assertThatThrownBy(
            () -> builder.build("fr", snapshot(context, context), List.of(selected(context))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("unique");
    assertThatThrownBy(
            () ->
                builder.build(
                    "fr",
                    snapshot(context),
                    List.of(new TextUnit(null, "Source", null, null, List.of(), List.of()))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("non-null");
  }

  @Test
  public void missingSelectionHasNoInventedPositionOrCompleteCoverage() {
    Unit context = unit(1, 0, "Existing source", "Texte existant");
    Unit selected = unit(2, 1, "New source", null);

    CompletionDocumentInput request =
        builder.build("fr", snapshot(context), List.of(selected(selected))).getFirst();

    assertThat(request.document().order()).isEqualTo("UNKNOWN");
    assertThat(request.document().coverage()).isEqualTo("partial");
    assertThat(request.document().units().getLast().position()).isEqualTo(-1);
    assertThat(request.selectedTextUnitIds()).containsExactly(2L);
  }

  @Test
  public void incompleteSnapshotCannotClaimCompleteDocumentCoverage() {
    Unit selected = unit(1, 0, "Selected source", null);
    Snapshot incomplete =
        new Snapshot(10L, 20L, "MDX_BLOCKS", List.of(selected), 7, false, 30L, "revision-one");

    CompletionDocumentInput request =
        builder.build("fr", incomplete, List.of(selected(selected))).getFirst();

    assertThat(request.document().coverage()).isEqualTo("partial");
    assertThat(request.document().totalUnitCount()).isEqualTo(7);
    assertThat(request.document().omittedUnitCount()).isEqualTo(6);
  }

  private int bytes(CompletionDocumentInput input) {
    return objectMapper.writeValueAsBytes(input).length;
  }

  private static CompletionDocumentInput retain(CompletionDocumentInput input, Long... ids) {
    Document full = input.document();
    List<AiTranslateDocumentRequest.Unit> units =
        full.units().stream().filter(unit -> List.of(ids).contains(unit.tmTextUnitId())).toList();
    return new CompletionDocumentInput(
        input.locale(),
        input.selectedTextUnitIds(),
        new Document(
            full.assetId(),
            full.branchId(),
            full.assetExtractionId(),
            full.sourceRevision(),
            full.order(),
            "partial",
            full.totalUnitCount(),
            full.totalUnitCount() - units.size(),
            units));
  }

  private static List<Unit> paragraphs(int count, int size) {
    List<Unit> result = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      result.add(unit(i + 1, i, String.valueOf((char) ('a' + i)).repeat(size), null));
    }
    return result;
  }

  private static Snapshot snapshot(Unit... units) {
    return new Snapshot(
        10L, 20L, "MDX_BLOCKS", List.of(units), units.length, true, 30L, "revision-one");
  }

  private static Unit unit(long id, int position, String source, String target) {
    return new Unit(
        id,
        position,
        "paragraph",
        source,
        null,
        target,
        target == null ? "missing" : "current",
        null,
        List.of(),
        false);
  }

  private static TextUnit selected(Unit unit) {
    return new TextUnit(
        unit.tmTextUnitId(),
        unit.source(),
        unit.sourceDescription(),
        unit.target() == null
            ? null
            : new TextUnit.ExistingTarget(unit.target(), null, false, List.of()),
        List.of(),
        List.of());
  }
}
