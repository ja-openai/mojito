package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.fileformat.LocalizationParseException;
import com.box.l10n.mojito.fileformat.MdxDocument;
import com.box.l10n.mojito.service.assetcontent.AssetContentBlobStorage;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Row;
import com.box.l10n.mojito.utils.FilePosition;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Supplies aligned bilingual asset context with authoritative order where available. */
@Service
public class AiTranslateDocumentContextProvider {
  static final int MAX_UNITS = 2000;
  static final int MAX_CHARACTERS = 256_000;

  private final AiTranslateDocumentContextQueries aiTranslateDocumentContextQueries;
  private final AssetContentBlobStorage assetContentBlobStorage;

  public AiTranslateDocumentContextProvider(
      AiTranslateDocumentContextQueries aiTranslateDocumentContextQueries,
      AssetContentBlobStorage assetContentBlobStorage) {
    this.aiTranslateDocumentContextQueries = aiTranslateDocumentContextQueries;
    this.assetContentBlobStorage = assetContentBlobStorage;
  }

  public Optional<Snapshot> load(Long assetId, Long branchId, Long repositoryId, Long localeId) {
    if (assetId == null || repositoryId == null || localeId == null) {
      return Optional.empty();
    }
    // Branchless virtual assets use their current extraction; ordinary branch contexts stay scoped.
    var loaded = aiTranslateDocumentContextQueries.load(repositoryId, assetId, branchId, localeId);
    if (loaded.isEmpty()) return Optional.empty();
    var data = loaded.get();
    var metadata = data.metadata();
    if (!Objects.equals(metadata.assetId(), assetId)
        || !Objects.equals(metadata.branchId(), branchId)
        || data.rows().isEmpty()
        || data.rows().size() > MAX_UNITS) {
      return Optional.empty();
    }

    Set<Long> ids = new HashSet<>();
    long characters = 0;
    for (Row row : data.rows()) {
      if (row.tmTextUnitId() == null
          || !ids.add(row.tmTextUnitId())
          || row.source() == null
          || !Objects.equals(row.source(), row.tmSource())) {
        return Optional.empty();
      }
      characters +=
          length(row.name())
              + length(row.source())
              + length(row.sourceDescription())
              + length(row.target())
              + length(row.previousSource());
      if (characters > MAX_CHARACTERS) return Optional.empty();
    }
    List<Unit> units;
    String order;
    var mdx = mdxUnits(data);
    if (mdx.isPresent()) {
      units = mdx.get();
      order = "MDX_BLOCKS";
    } else if (hasExplicitOrder(data.rows())) {
      units =
          data.rows().stream()
              .sorted(Comparator.comparingInt(Row::contextPosition))
              .map(row -> unit(row, row.contextPosition(), null, List.of()))
              .toList();
      order = "EXPLICIT_ASSET";
    } else {
      units =
          data.rows().stream()
              .sorted(
                  Comparator.comparing(Row::name, Comparator.nullsFirst(Comparator.naturalOrder()))
                      .thenComparing(Row::tmTextUnitId))
              .map(
                  row ->
                      unit(
                          row,
                          -1,
                          null,
                          occurrences(
                              data.usagesByTextUnitId()
                                  .getOrDefault(row.tmTextUnitId(), List.of()))))
              .toList();
      order =
          units.stream().anyMatch(unit -> !unit.occurrences().isEmpty())
              ? "SOURCE_USAGES"
              : "UNKNOWN";
    }
    return Optional.of(
        new Snapshot(
            metadata.assetId(),
            metadata.assetExtractionId(),
            order,
            units,
            units.size(),
            true,
            metadata.branchId(),
            metadata.sourceRevision()));
  }

  private static boolean hasExplicitOrder(List<Row> rows) {
    Set<Integer> positions = new HashSet<>();
    for (Row row : rows) {
      if (row.contextPosition() == null
          || row.contextPosition() < 0
          || !positions.add(row.contextPosition())) {
        return false;
      }
    }
    return true;
  }

  private Optional<List<Unit>> mdxUnits(AiTranslateDocumentContextQueries.Data data) {
    var metadata = data.metadata();
    if (metadata.branchId() == null
        || metadata.sourceRevision() == null
        || metadata.assetPath() == null
        || !metadata.assetPath().toLowerCase(Locale.ROOT).endsWith(".mdx")) {
      return Optional.empty();
    }
    var source =
        assetContentBlobStorage.get(
            metadata.assetId(), metadata.branchId(), metadata.sourceRevision(), false);
    if (source.isEmpty() || source.get().length() > MAX_CHARACTERS) return Optional.empty();
    MdxDocument document;
    try {
      document = MdxDocument.parse(source.get().getBytes(StandardCharsets.UTF_8));
    } catch (LocalizationParseException unsupported) {
      return Optional.empty();
    }
    if (document.blocks().size() > MAX_UNITS) return Optional.empty();
    Map<String, Row> byName = new HashMap<>();
    for (Row row : data.rows()) {
      if (byName.putIfAbsent(row.name(), row) != null) return Optional.empty();
    }
    List<Unit> units = new ArrayList<>();
    for (int position = 0; position < document.blocks().size(); position++) {
      var block = document.blocks().get(position);
      if (!block.translatable()) continue;
      Row row = byName.remove(block.id());
      if (row == null || !Objects.equals(block.source(), row.source())) return Optional.empty();
      units.add(unit(row, position, block.type() + ":" + block.depth(), List.of()));
    }
    return byName.isEmpty() ? Optional.of(List.copyOf(units)) : Optional.empty();
  }

  private static Unit unit(Row row, int position, String structure, List<Occurrence> occurrences) {
    String previousSource =
        row.target() == null || Objects.equals(row.source(), row.previousSource())
            ? null
            : row.previousSource();
    String targetState =
        row.target() == null
            ? "missing"
            : previousSource != null
                ? "stale"
                : row.status() == null
                        || row.status() == TMTextUnitVariant.Status.TRANSLATION_NEEDED
                        || !Boolean.TRUE.equals(row.includedInLocalizedFile())
                    ? "unknown"
                    : "current";
    return new Unit(
        row.tmTextUnitId(),
        position,
        structure,
        row.source(),
        row.sourceDescription(),
        row.target(),
        targetState,
        previousSource,
        occurrences,
        row.target() != null && !Boolean.TRUE.equals(row.includedInLocalizedFile()));
  }

  static List<Occurrence> occurrences(List<String> usages) {
    List<Occurrence> occurrences = new ArrayList<>();
    for (String usage : usages) {
      if (usage == null || usage.isBlank()) continue;
      try {
        FilePosition position = FilePosition.from(usage);
        if (position.path().isBlank()) continue;
        occurrences.add(
            new Occurrence(
                position.path(),
                position.line() != null && position.line() > 0 ? position.line() : null,
                position.col() != null && position.col() > 0 ? position.col() : null));
      } catch (IllegalArgumentException malformed) {
        // Invalid locations provide no reliable proximity signal.
      }
    }
    return occurrences.stream()
        .distinct()
        .sorted(
            Comparator.comparing(Occurrence::scope)
                .thenComparing(Occurrence::line, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(Occurrence::column, Comparator.nullsLast(Comparator.naturalOrder())))
        .toList();
  }

  private static int length(String value) {
    return value == null ? 0 : value.length();
  }

  public record Snapshot(
      Long assetId,
      Long assetExtractionId,
      String order,
      List<Unit> units,
      int totalUnitCount,
      boolean complete,
      Long branchId,
      String sourceRevision) {
    public Snapshot {
      units = List.copyOf(units);
    }
  }

  public record Unit(
      Long tmTextUnitId,
      int position,
      String structure,
      String source,
      String sourceDescription,
      String target,
      String targetState,
      String previousSource,
      List<Occurrence> occurrences,
      boolean hasBrokenPlaceholders) {
    public Unit {
      occurrences = List.copyOf(occurrences);
    }
  }

  public record Occurrence(String scope, Integer line, Integer column) {}
}
