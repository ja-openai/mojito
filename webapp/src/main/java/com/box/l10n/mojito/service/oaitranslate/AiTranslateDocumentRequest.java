package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextProvider.Snapshot;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput.TextUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Builds bounded document requests without expanding the set of translations to import. */
final class AiTranslateDocumentRequest {

  static final int MAX_INPUT_BYTES = 32_768;
  static final int MAX_SELECTED_UNITS = 64;

  private final ObjectMapper objectMapper;
  private final int maxInputBytes;
  private final int maxSelectedUnits;

  AiTranslateDocumentRequest(ObjectMapper objectMapper) {
    this(objectMapper, MAX_INPUT_BYTES, MAX_SELECTED_UNITS);
  }

  AiTranslateDocumentRequest(ObjectMapper objectMapper, int maxInputBytes, int maxSelectedUnits) {
    this.objectMapper = Objects.requireNonNull(objectMapper);
    if (maxInputBytes <= 0 || maxSelectedUnits <= 0) {
      throw new IllegalArgumentException("Document request limits must be positive");
    }
    this.maxInputBytes = maxInputBytes;
    this.maxSelectedUnits = maxSelectedUnits;
  }

  record CompletionDocumentInput(String locale, List<Long> selectedTextUnitIds, Document document) {
    CompletionDocumentInput {
      selectedTextUnitIds = List.copyOf(selectedTextUnitIds);
    }
  }

  record Document(
      Long assetId,
      Long branchId,
      Long assetExtractionId,
      String sourceRevision,
      String order,
      String coverage,
      int totalUnitCount,
      int omittedUnitCount,
      List<Unit> units) {
    Document {
      units = List.copyOf(units);
    }
  }

  record Unit(
      Long tmTextUnitId,
      int position,
      String structure,
      String source,
      String sourceDescription,
      TextUnit.ExistingTarget existingTarget,
      String targetState,
      String previousSource,
      List<TextUnit.GlossaryTerm> glossaryTerms,
      List<AiTranslateDocumentContextProvider.Occurrence> occurrences) {}

  List<CompletionDocumentInput> build(String locale, Snapshot snapshot, List<TextUnit> selected) {
    Objects.requireNonNull(locale, "locale");
    Objects.requireNonNull(snapshot, "snapshot");
    Set<Long> selectedIds = new HashSet<>();
    for (TextUnit unit : selected) {
      if (unit == null || unit.tmTextUnitId() == null || !selectedIds.add(unit.tmTextUnitId())) {
        throw new IllegalArgumentException(
            "Selected document text unit ids must be unique and non-null");
      }
    }
    if (selectedIds.isEmpty()) {
      return List.of();
    }

    Map<Long, AiTranslateDocumentContextProvider.Unit> contextById = new LinkedHashMap<>();
    snapshot.units().stream()
        .sorted(Comparator.comparingInt(AiTranslateDocumentContextProvider.Unit::position))
        .forEach(
            unit -> {
              if (unit.tmTextUnitId() == null
                  || contextById.putIfAbsent(unit.tmTextUnitId(), unit) != null) {
                throw new IllegalArgumentException(
                    "Document text unit ids must be unique and non-null");
              }
            });
    boolean missingSelected = false;
    for (TextUnit selectedUnit : selected) {
      var context = contextById.get(selectedUnit.tmTextUnitId());
      if (context != null && !Objects.equals(context.source(), selectedUnit.source())) {
        throw new IllegalArgumentException(
            "Selected source no longer matches the document snapshot");
      }
      if (context == null) {
        missingSelected = true;
        contextById.put(
            selectedUnit.tmTextUnitId(),
            new AiTranslateDocumentContextProvider.Unit(
                selectedUnit.tmTextUnitId(),
                -1,
                null,
                selectedUnit.source(),
                selectedUnit.sourceDescription(),
                selectedUnit.existingTarget() == null
                    ? null
                    : selectedUnit.existingTarget().content(),
                selectedUnit.existingTarget() == null ? "missing" : "unknown",
                null,
                List.of(),
                selectedUnit.existingTarget() != null
                    && selectedUnit.existingTarget().hasBrokenPlaceholders()));
      }
    }

    Map<Long, Unit> selectedInputs = new HashMap<>();
    Scope scope = new Scope(snapshot, contextById, selectedInputs, missingSelected);
    for (TextUnit selection : selected) {
      Long id = selection.tmTextUnitId();
      var context = contextById.get(id);
      Unit unit = selectedUnit(context, selection, context.occurrences());
      if (!unit.occurrences().isEmpty()
          && !fits(input(locale, scope, List.of(id), List.of(unit), 1))) {
        // The snapshot still supplies all locations for finding nearby references.
        unit = selectedUnit(context, selection, List.of());
      }
      selectedInputs.put(id, unit);
    }
    List<Long> orderedSelection =
        contextById.keySet().stream().filter(selectedIds::contains).toList();
    List<List<Long>> chunks = new ArrayList<>();
    List<Long> chunk = new ArrayList<>();
    for (Long id : orderedSelection) {
      List<Long> candidate = new ArrayList<>(chunk);
      candidate.add(id);
      if (candidate.size() > maxSelectedUnits
          || !fits(input(locale, scope, candidate, new HashSet<>(candidate)))) {
        if (!chunk.isEmpty()) {
          chunks.add(List.copyOf(chunk));
        }
        chunk = new ArrayList<>(List.of(id));
        if (!fits(input(locale, scope, chunk, Set.of(id)))) {
          throw new IllegalArgumentException(
              "Selected document text unit " + id + " exceeds the request size limit");
        }
      } else {
        chunk = candidate;
      }
    }
    chunks.add(List.copyOf(chunk));

    Map<Long, Integer> referenceBytes = new HashMap<>();
    return chunks.stream().map(ids -> addContext(locale, scope, ids, referenceBytes)).toList();
  }

  private CompletionDocumentInput addContext(
      String locale, Scope scope, List<Long> selectedIds, Map<Long, Integer> referenceBytes) {
    CompletionDocumentInput wholeDocument =
        input(locale, scope, selectedIds, scope.contextById().keySet());
    if (fits(wholeDocument)) {
      return wholeDocument;
    }
    Set<Long> included = new HashSet<>(selectedIds);
    // Stable identity is not a location. An unordered large scope has no defensible neighborhood.
    List<Long> candidates;
    if (scope.ordered()) {
      candidates = contextCandidates(scope, selectedIds);
    } else {
      Set<String> paths = selectedPaths(scope, selectedIds);
      Set<Long> sameFiles = new HashSet<>(included);
      scope.contextById().values().stream()
          .filter(unit -> unit.occurrences().stream().anyMatch(o -> paths.contains(o.scope())))
          .map(AiTranslateDocumentContextProvider.Unit::tmTextUnitId)
          .forEach(sameFiles::add);
      CompletionDocumentInput scoped = input(locale, scope, selectedIds, sameFiles);
      if (fits(scoped)) return scoped;
      candidates = usageCandidates(scope, selectedIds, paths);
    }
    // Compact JSON array elements are separated by a single comma. The envelope changes
    // with the omitted count and coverage, so size it for the next accepted element.
    int unitBytes =
        size(input(locale, scope, selectedIds, included))
            - size(input(locale, scope, selectedIds, List.of(), included.size()));
    int budget = unitBudget(locale, scope, selectedIds, included.size() + 1);
    for (Long id : candidates) {
      int bytes =
          referenceBytes.computeIfAbsent(
              id, key -> size(referenceUnit(scope.contextById().get(key))));
      if (unitBytes + 1 + bytes <= budget) {
        included.add(id);
        unitBytes += 1 + bytes;
        budget = unitBudget(locale, scope, selectedIds, included.size() + 1);
      }
    }
    return input(locale, scope, selectedIds, included);
  }

  private int unitBudget(String locale, Scope scope, List<Long> selectedIds, int includedCount) {
    return maxInputBytes - size(input(locale, scope, selectedIds, List.of(), includedCount));
  }

  private List<Long> contextCandidates(Scope scope, List<Long> selectedIds) {
    List<AiTranslateDocumentContextProvider.Unit> units = List.copyOf(scope.contextById().values());
    List<Integer> anchors = new ArrayList<>();
    for (int i = 0; i < units.size(); i++) {
      if (selectedIds.contains(units.get(i).tmTextUnitId())) {
        anchors.add(i);
      }
    }
    Set<Long> candidates = new LinkedHashSet<>();
    addRadius(units, anchors, candidates, 1);
    // One containing heading per selection anchors the local window's subject. A heading is
    // contained by a shallower heading, not the previous peer section.
    for (int anchor : anchors) {
      int selectedHeadingDepth = headingDepth(units.get(anchor).structure());
      for (int i = anchor - 1; i >= 0; i--) {
        int depth = headingDepth(units.get(i).structure());
        if (depth > 0 && (selectedHeadingDepth == 0 || depth < selectedHeadingDepth)) {
          candidates.add(units.get(i).tmTextUnitId());
          break;
        }
      }
    }
    for (int radius = 2; radius < units.size(); radius++) {
      addRadius(units, anchors, candidates, radius);
    }
    candidates.removeAll(selectedIds);
    return List.copyOf(candidates);
  }

  private static Set<String> selectedPaths(Scope scope, List<Long> selectedIds) {
    Set<String> paths = new HashSet<>();
    selectedIds.forEach(
        id ->
            scope
                .contextById()
                .get(id)
                .occurrences()
                .forEach(occurrence -> paths.add(occurrence.scope())));
    return paths;
  }

  private record Located(Long id, AiTranslateDocumentContextProvider.Occurrence occurrence) {}

  private List<Long> usageCandidates(Scope scope, List<Long> selectedIds, Set<String> paths) {
    List<List<Located>> files = new ArrayList<>();
    List<List<Integer>> anchorsByFile = new ArrayList<>();
    for (String path : paths.stream().sorted().toList()) {
      List<Located> locations =
          scope.contextById().values().stream()
              .flatMap(
                  unit ->
                      unit.occurrences().stream()
                          .filter(o -> path.equals(o.scope()) && o.line() != null)
                          .map(o -> new Located(unit.tmTextUnitId(), o)))
              .sorted(
                  Comparator.comparing((Located l) -> l.occurrence().line())
                      .thenComparing(
                          l -> l.occurrence().column(),
                          Comparator.nullsFirst(Comparator.naturalOrder()))
                      .thenComparing(Located::id))
              .toList();
      List<Integer> anchors = new ArrayList<>();
      for (int i = 0; i < locations.size(); i++) {
        if (selectedIds.contains(locations.get(i).id())) anchors.add(i);
      }
      files.add(locations);
      anchorsByFile.add(anchors);
    }
    Set<Long> candidates = new LinkedHashSet<>();
    int largest = files.stream().mapToInt(List::size).max().orElse(0);
    for (int radius = 1; radius < largest; radius++) {
      for (int file = 0; file < files.size(); file++) {
        List<Located> locations = files.get(file);
        for (int anchor : anchorsByFile.get(file)) {
          if (anchor - radius >= 0) candidates.add(locations.get(anchor - radius).id());
          if (anchor + radius < locations.size())
            candidates.add(locations.get(anchor + radius).id());
        }
      }
    }
    candidates.removeAll(selectedIds);
    return List.copyOf(candidates);
  }

  private static int headingDepth(String structure) {
    if (structure != null && structure.length() == 9 && structure.startsWith("heading:")) {
      int depth = structure.charAt(8) - '0';
      return depth >= 1 && depth <= 6 ? depth : 0;
    }
    return 0;
  }

  private static void addRadius(
      List<AiTranslateDocumentContextProvider.Unit> units,
      List<Integer> anchors,
      Set<Long> candidates,
      int radius) {
    for (int anchor : anchors) {
      if (anchor - radius >= 0) {
        candidates.add(units.get(anchor - radius).tmTextUnitId());
      }
      if (anchor + radius < units.size()) {
        candidates.add(units.get(anchor + radius).tmTextUnitId());
      }
    }
  }

  private CompletionDocumentInput input(
      String locale, Scope scope, List<Long> selectedIds, Set<Long> included) {
    List<Unit> units =
        scope.contextById().values().stream()
            .filter(unit -> included.contains(unit.tmTextUnitId()))
            .sorted(contextOrder(scope, selectedIds))
            .map(
                unit ->
                    selectedIds.contains(unit.tmTextUnitId())
                        ? scope.selectedInputs().get(unit.tmTextUnitId())
                        : referenceUnit(unit))
            .toList();
    return input(locale, scope, selectedIds, units, units.size());
  }

  private CompletionDocumentInput input(
      String locale, Scope scope, List<Long> selectedIds, List<Unit> units, int includedCount) {
    Snapshot snapshot = scope.snapshot();
    int totalUnits =
        snapshot.totalUnitCount() < 0
            ? -1
            : Math.max(snapshot.totalUnitCount(), scope.contextById().size());
    int omittedUnits = totalUnits < 0 ? -1 : totalUnits - includedCount;
    boolean complete = snapshot.complete() && !scope.missingSelected() && omittedUnits == 0;
    return new CompletionDocumentInput(
        locale,
        selectedIds,
        new Document(
            snapshot.assetId(),
            snapshot.branchId(),
            snapshot.assetExtractionId(),
            snapshot.sourceRevision(),
            scope.missingSelected() ? "UNKNOWN" : snapshot.order(),
            totalUnits < 0 ? "unavailable" : complete ? "complete" : "partial",
            totalUnits,
            omittedUnits,
            units));
  }

  private Comparator<AiTranslateDocumentContextProvider.Unit> contextOrder(
      Scope scope, List<Long> selectedIds) {
    if (scope.ordered())
      return Comparator.comparingInt(AiTranslateDocumentContextProvider.Unit::position);
    Set<String> paths = selectedPaths(scope, selectedIds);
    Comparator<AiTranslateDocumentContextProvider.Occurrence> locations =
        Comparator.comparing(AiTranslateDocumentContextProvider.Occurrence::scope)
            .thenComparing(
                AiTranslateDocumentContextProvider.Occurrence::line,
                Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(
                AiTranslateDocumentContextProvider.Occurrence::column,
                Comparator.nullsLast(Comparator.naturalOrder()));
    return Comparator.comparing(
        unit ->
            unit.occurrences().stream()
                .filter(o -> paths.isEmpty() || paths.contains(o.scope()))
                .min(locations)
                .orElse(null),
        Comparator.nullsLast(locations));
  }

  private static Unit referenceUnit(AiTranslateDocumentContextProvider.Unit context) {
    return new Unit(
        context.tmTextUnitId(),
        context.position(),
        context.structure(),
        context.source(),
        context.sourceDescription(),
        context.target() == null
            ? null
            : new TextUnit.ExistingTarget(
                context.target(), null, context.hasBrokenPlaceholders(), null),
        context.targetState(),
        context.previousSource(),
        List.of(),
        context.occurrences());
  }

  private static Unit selectedUnit(
      AiTranslateDocumentContextProvider.Unit context,
      TextUnit selected,
      List<AiTranslateDocumentContextProvider.Occurrence> occurrences) {
    String target = selected.existingTarget() == null ? null : selected.existingTarget().content();
    boolean sameTarget = Objects.equals(target, context.target());
    return new Unit(
        selected.tmTextUnitId(),
        context.position(),
        context.structure(),
        selected.source(),
        selected.sourceDescription(),
        selected.existingTarget(),
        target == null ? "missing" : sameTarget ? context.targetState() : "unknown",
        sameTarget ? context.previousSource() : null,
        selected.glossaryTerms(),
        occurrences);
  }

  private boolean fits(CompletionDocumentInput input) {
    return size(input) <= maxInputBytes;
  }

  private int size(Object value) {
    return objectMapper.writeValueAsBytes(value).length;
  }

  private record Scope(
      Snapshot snapshot,
      Map<Long, AiTranslateDocumentContextProvider.Unit> contextById,
      Map<Long, Unit> selectedInputs,
      boolean missingSelected) {
    boolean ordered() {
      return !missingSelected && Set.of("MDX_BLOCKS", "EXPLICIT_ASSET").contains(snapshot.order());
    }
  }
}
