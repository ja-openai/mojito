package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.fileformat.LocalizationParseException;
import com.box.l10n.mojito.fileformat.MdxDocument;
import com.box.l10n.mojito.service.assetcontent.AssetContentBlobStorage;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries.Row;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.stereotype.Service;

/**
 * Supplies ordered MDX asset context only when its retained source and current rows align exactly.
 */
@Service
public class AiTranslateDocumentContextProvider {
  static final int MAX_UNITS = 2000;
  static final int MAX_CHARACTERS = 256_000;

  private final AiTranslateDocumentContextQueries queries;
  private final AssetContentBlobStorage blobs;

  public AiTranslateDocumentContextProvider(
      AiTranslateDocumentContextQueries queries, AssetContentBlobStorage blobs) {
    this.queries = queries;
    this.blobs = blobs;
  }

  public Optional<Snapshot> load(TextUnitDTO anchor, Long repositoryId, Long localeId) {
    if (anchor.getAssetId() == null
        || anchor.getBranchId() == null
        || repositoryId == null
        || localeId == null
        || anchor.getAssetPath() == null
        || !anchor.getAssetPath().toLowerCase(Locale.ROOT).endsWith(".mdx")) {
      return Optional.empty();
    }
    // Ordinary search DTOs point to the merged extraction. Resolve the actual branch document.
    Optional<AiTranslateDocumentContextQueries.Data> loaded =
        queries.load(repositoryId, anchor.getAssetId(), anchor.getBranchId(), localeId);
    if (loaded.isEmpty()) return Optional.empty();
    var data = loaded.get();
    var metadata = data.metadata();
    if (!Objects.equals(metadata.assetId(), anchor.getAssetId())
        || !Objects.equals(metadata.branchId(), anchor.getBranchId())
        || !Objects.equals(metadata.assetPath(), anchor.getAssetPath())
        || metadata.sourceRevision() == null
        || data.rows().size() > MAX_UNITS) {
      return Optional.empty();
    }
    String source =
        blobs
            .get(metadata.assetId(), metadata.branchId(), metadata.sourceRevision(), false)
            .orElse(null);
    if (source == null
        || source.length() > MAX_CHARACTERS
        || !DigestUtils.md5Hex(source).equals(metadata.sourceRevision())) {
      return Optional.empty();
    }
    MdxDocument document;
    try {
      document = MdxDocument.parse(source.getBytes(StandardCharsets.UTF_8));
    } catch (LocalizationParseException unsupported) {
      return Optional.empty();
    }
    if (document.blocks().size() > MAX_UNITS) return Optional.empty();

    Map<String, Row> byName = new HashMap<>();
    Set<Long> ids = new HashSet<>();
    int characters = 0;
    for (Row row : data.rows()) {
      if (row.tmTextUnitId() == null
          || !ids.add(row.tmTextUnitId())
          || row.source() == null
          || !Objects.equals(row.source(), row.tmSource())
          || byName.putIfAbsent(row.name(), row) != null) {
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

    List<Unit> units = new ArrayList<>();
    for (int position = 0; position < document.blocks().size(); position++) {
      MdxDocument.Block block = document.blocks().get(position);
      if (!block.translatable()) continue;
      Row row = byName.remove(block.id());
      if (row == null || !Objects.equals(block.source(), row.source())) return Optional.empty();
      String previousSource =
          row.target() == null
                  || row.previousSource() == null
                  || Objects.equals(row.source(), row.previousSource())
              ? null
              : row.previousSource();
      String targetState =
          row.target() == null
              ? "missing"
              : previousSource != null
                  ? "stale"
                  : !Boolean.TRUE.equals(row.includedInLocalizedFile())
                          || row.status() == null
                          || row.status() == TMTextUnitVariant.Status.TRANSLATION_NEEDED
                      ? "unknown"
                      : "current";
      units.add(
          new Unit(
              row.tmTextUnitId(),
              position,
              block.type() + ":" + block.depth(),
              row.source(),
              row.sourceDescription(),
              row.target(),
              targetState,
              previousSource));
    }
    if (!byName.isEmpty()
        || units.stream()
            .noneMatch(
                unit ->
                    Objects.equals(unit.tmTextUnitId(), anchor.getTmTextUnitId())
                        && Objects.equals(unit.source(), anchor.getSource()))) {
      return Optional.empty();
    }
    return Optional.of(
        new Snapshot(
            metadata.assetId(),
            metadata.assetExtractionId(),
            "MDX_BLOCKS",
            units,
            units.size(),
            true,
            metadata.branchId(),
            metadata.sourceRevision()));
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
      String previousSource) {}
}
