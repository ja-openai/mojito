package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.utils.FilePosition;
import com.google.common.collect.ImmutableList;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

class AiTranslateRelatedStringsProvider {

  static int CHARACTER_LIMIT = 10000;

  private static final Logger logger =
      LoggerFactory.getLogger(AiTranslateRelatedStringsProvider.class);

  private final AssetTextUnitRepository assetTextUnitRepository;
  private final Type type;

  private final ConcurrentHashMap<Long, List<AssetTextUnit>> assetExtractionMap =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<Long, AssetTextUnit> assetTextUnitById =
      new ConcurrentHashMap<>();
  private final ConcurrentHashMap<Long, Map<String, List<AssetTextUnitWithPosition>>>
      usageMapCache = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<Long, Map<String, List<AssetTextUnit>>> idPrefixMapCache =
      new ConcurrentHashMap<>();

  AiTranslateRelatedStringsProvider(AssetTextUnitRepository assetTextUnitRepository, Type type) {
    this.assetTextUnitRepository = assetTextUnitRepository;
    this.type = type;
  }

  enum Type {
    USAGES,
    ID_PREFIX,
    ASSET,
    NONE;

    static Type fromString(String type) {
      Type result = NONE;
      if (type != null) {
        result = valueOf(type.toUpperCase(Locale.ROOT));
      }
      return result;
    }
  }

  record RelatedString(String source, String description) {}

  record AssetTextUnitWithPosition(AssetTextUnit assetTextUnit, Long position) {}

  /**
   * Everything must be lazy in case we don't use the option. It is very heavy on memory usage but
   * relatively fast since all asset text units are load per asset, in most case we have one big
   * asset per repository.
   */
  List<RelatedString> getRelatedStrings(TextUnitDTO textUnitDTO) {

    if (Type.NONE.equals(type)) {
      return ImmutableList.of();
    }

    initCachesForAssetExtraction(textUnitDTO.getAssetExtractionId());

    AssetTextUnit assetTextUnit = assetTextUnitById.get(textUnitDTO.getAssetTextUnitId());

    if (assetTextUnit != null
        && assetTextUnit.getAssetExtraction().getId().equals(textUnitDTO.getAssetExtractionId())) {
      Stream<RelatedString> relatedStrings =
          switch (type) {
            case USAGES -> getRelatedStringsByUsages(assetTextUnit);
            case ID_PREFIX -> getRelatedStringsByIdPrefix(assetTextUnit);
            case ASSET -> getRelatedStringsByAsset(assetTextUnit);
            case NONE -> {
              logger.error("Must have exited earlier to avoid unnecessary computation");
              yield Stream.empty();
            }
          };
      List<RelatedString> filteredByCharLimit =
          filterByCharLimit(relatedStrings.iterator(), CHARACTER_LIMIT);
      logger.debug(
          "Related strings (type: {}, count: {}): {}",
          type,
          filteredByCharLimit.size(),
          filteredByCharLimit);
      return filteredByCharLimit;
    } else {
      logger.warn(
          "The text unit dto does not have a matching asset text unit in the current asset extraction. This"
              + "is probably due to concurrent updates, return no related strings.");
      return ImmutableList.of();
    }
  }

  private Stream<RelatedString> getRelatedStringsByAsset(AssetTextUnit assetTextUnit) {
    return assetExtractionMap.get(assetTextUnit.getAssetExtraction().getId()).stream()
        .filter(atu -> !atu.getId().equals(assetTextUnit.getId()))
        .map(atu -> new RelatedString(atu.getContent(), atu.getComment()));
  }

  private Stream<RelatedString> getRelatedStringsByIdPrefix(AssetTextUnit assetTextUnit) {
    Long id = assetTextUnit.getAssetExtraction().getId();
    initCachesForAssetExtraction(id);
    String prefix = getPrefix(assetTextUnit.getName());
    return idPrefixMapCache.get(id).get(prefix).stream()
        .filter(atu -> !atu.getId().equals(assetTextUnit.getId()))
        .map(atu -> new RelatedString(atu.getContent(), atu.getComment()));
  }

  static String getPrefix(String id) {
    int dot = id.indexOf('.');
    return (dot == -1) ? id : id.substring(0, dot);
  }

  private Stream<RelatedString> getRelatedStringsByUsages(AssetTextUnit assetTextUnit) {

    return assetTextUnit.getUsages().stream()
        .map(FilePosition::tryFrom)
        .flatMap(Optional::stream)
        .flatMap(
            filePosition ->
                usageMapCache
                    .get(assetTextUnit.getAssetExtraction().getId())
                    .getOrDefault(filePosition.path(), List.of())
                    .stream()
                    .sorted(Comparator.comparingLong(AssetTextUnitWithPosition::position))
                    .filter(atu -> !atu.assetTextUnit().getId().equals(assetTextUnit.getId()))
                    .map(
                        atu ->
                            new RelatedString(
                                atu.assetTextUnit().getContent(),
                                atu.assetTextUnit().getComment())));
  }

  void initCachesForAssetExtraction(long assetExtractionId) {
    assetExtractionMap.computeIfAbsent(
        assetExtractionId,
        id -> {
          List<AssetTextUnit> byAssetExtractionId =
              assetTextUnitRepository.findByAssetExtractionId(id);

          for (AssetTextUnit atu : byAssetExtractionId) {
            assetTextUnitById.putIfAbsent(atu.getId(), atu);
          }

          if (Type.USAGES.equals(type)) {
            usageMapCache.computeIfAbsent(
                assetExtractionId,
                __ ->
                    byAssetExtractionId.stream()
                        .flatMap(
                            atu ->
                                atu.getUsages().stream()
                                    .map(FilePosition::tryFrom)
                                    .flatMap(Optional::stream)
                                    .map(
                                        filePosition ->
                                            Map.entry(
                                                filePosition.path(),
                                                new AssetTextUnitWithPosition(
                                                    atu,
                                                    filePosition.line() == null
                                                        ? atu.getId()
                                                        : filePosition.line()))))
                        .collect(
                            Collectors.groupingBy(
                                Map.Entry::getKey,
                                Collectors.mapping(Map.Entry::getValue, Collectors.toList()))));
          } else if (Type.ID_PREFIX.equals(type)) {
            idPrefixMapCache.computeIfAbsent(
                assetExtractionId,
                __ ->
                    byAssetExtractionId.stream()
                        .collect(Collectors.groupingBy(atu -> getPrefix(atu.getName()))));
          }

          if (Type.ASSET.equals(type)) {
            // Keep the bounded context stable regardless of the database's row order.
            return byAssetExtractionId.stream()
                .sorted(
                    Comparator.comparing(
                            AssetTextUnit::getName,
                            Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(AssetTextUnit::getId))
                .toList();
          }

          return byAssetExtractionId;
        });
  }

  private static List<RelatedString> filterByCharLimit(
      Iterator<RelatedString> relatedStrings, int charLimit) {

    final int JSON_OVERHEAD = 30;
    List<RelatedString> result = new ArrayList<>();
    int totalCharCount = 0;

    while (relatedStrings.hasNext()) {
      RelatedString rs = relatedStrings.next();

      int charCount =
          (rs.source() == null ? 0 : rs.source().length())
              + (rs.description() == null ? 0 : rs.description().length())
              + JSON_OVERHEAD;

      if (totalCharCount + charCount > charLimit) break;

      totalCharCount += charCount;
      result.add(rs);
    }

    return List.copyOf(result);
  }
}
