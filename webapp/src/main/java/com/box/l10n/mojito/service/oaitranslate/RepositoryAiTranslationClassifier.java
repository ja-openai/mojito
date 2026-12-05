package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.localtm.merger.MultiBranchState;
import com.box.l10n.mojito.service.assetExtraction.MultiBranchStateBlobStorage;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateRelatedStringsProvider.Type;
import com.box.l10n.mojito.utils.FilePosition;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class RepositoryAiTranslationClassifier {
  private static final int MAX_GROUP_SIZE = 31;

  public record Recommendation(AiTranslateType translateType, Type relatedStringsType) {}

  // At 20 unanimous votes, one more contrary string still leaves more than 95% agreement.
  private static final int MIN_STRINGS_WITHOUT_GROUPING = 20;

  public record Assessment(long sourceStringCount, Optional<Recommendation> recommendation) {
    boolean hasSufficientEvidence() {
      return recommendation.isPresent() || sourceStringCount >= MIN_STRINGS_WITHOUT_GROUPING;
    }
  }

  private static final Recommendation DOCUMENT =
      new Recommendation(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, Type.ASSET);

  private final EntityManager entityManager;
  private final MultiBranchStateBlobStorage multiBranchStateBlobStorage;

  public RepositoryAiTranslationClassifier(
      EntityManager entityManager, MultiBranchStateBlobStorage multiBranchStateBlobStorage) {
    this.entityManager = entityManager;
    this.multiBranchStateBlobStorage = multiBranchStateBlobStorage;
  }

  record Extraction(Long id, Long version, Boolean virtual) {}

  record SourceRow(
      Long unitId,
      Long tmUnitId,
      String name,
      Boolean doNotTranslate,
      Integer documentPosition,
      Integer documentCharacters,
      String usage) {}

  record Unit(
      long tmUnitId,
      String name,
      boolean doNotTranslate,
      Integer documentPosition,
      int documentCharacters,
      Set<String> paths) {}

  public Assessment classify(long repositoryId) {
    List<Extraction> extractions =
        entityManager
            .createQuery(
                """
        select e.id, e.version, a.virtual from Asset a join a.lastSuccessfulAssetExtraction e
        where a.repository.id = :repositoryId and a.repository.deleted = false
          and a.deleted = false and e.asset = a
          and exists (select 1 from AssetTextUnitToTMTextUnit m
                      where m.assetExtraction = e and m.assetTextUnit.doNotTranslate = false)
        """,
                Extraction.class)
            .setParameter("repositoryId", repositoryId)
            .getResultList();
    Votes votes = new Votes(extractions.size() > 1);
    for (Extraction extraction : extractions) {
      Optional<MultiBranchState> state =
          extraction.virtual() || extraction.version() == null
              ? Optional.empty()
              : multiBranchStateBlobStorage.getMultiBranchStateForAssetExtractionId(
                  extraction.id(), extraction.version());
      if (state.isPresent()) {
        votes.addAsset(activeUnits(state.get()));
      } else {
        votes.addAsset(loadUnits(extraction.id()));
      }
    }
    return new Assessment(votes.total, votes.recommendation());
  }

  static List<Unit> activeUnits(MultiBranchState state) {
    List<Unit> units = new ArrayList<>();
    for (var unit : state.branchStateTextUnits()) {
      // Push materializes the first active branch's usages; an empty branch map is historical.
      var firstBranch = unit.branchNameToBranchDatas().values().stream().findFirst();
      if (firstBranch.isPresent() && unit.tmTextUnitId() != null) {
        Set<String> paths = new HashSet<>();
        for (String usage : firstBranch.get().usages()) addPath(paths, usage);
        units.add(new Unit(unit.tmTextUnitId(), unit.name(), false, null, 0, paths));
      }
    }
    return units;
  }

  private Collection<Unit> loadUnits(long extractionId) {
    var rows =
        entityManager
            .createQuery(
                """
        select u.id, m.tmTextUnit.id, u.name, u.doNotTranslate,
               case when a.virtual = true and u.branch is null and u.contentMd5 = m.tmTextUnit.contentMd5
                    then u.contextPosition else null end,
               case when a.virtual = true then coalesce(length(u.name), 0)
                    + 2 * coalesce(length(u.content), 0) + coalesce(length(u.comment), 0) else 0 end,
               usage
        from AssetTextUnitToTMTextUnit m join m.assetExtraction e join e.asset a
        join m.assetTextUnit u left join u.usages usage
        where e.id = :extractionId and u.assetExtraction = e and m.tmTextUnit.asset = a
        """,
                SourceRow.class)
            .setParameter("extractionId", extractionId)
            .getResultList();
    Map<Long, Unit> units = new HashMap<>();
    for (SourceRow row : rows) {
      Unit unit =
          units.computeIfAbsent(
              row.unitId(),
              ignored ->
                  new Unit(
                      row.tmUnitId(),
                      row.name(),
                      row.doNotTranslate(),
                      row.documentPosition(),
                      row.documentCharacters(),
                      new HashSet<>()));
      addPath(unit.paths(), row.usage());
    }
    return units.values();
  }

  private static void addPath(Set<String> paths, String usage) {
    FilePosition.tryFrom(usage).ifPresent(position -> paths.add(position.path()));
  }

  static class Votes {
    private final Map<Recommendation, Long> counts = new HashMap<>();
    private final boolean multipleAssets;
    private long total;

    Votes(boolean multipleAssets) {
      this.multipleAssets = multipleAssets;
    }

    void addAsset(Collection<Unit> units) {
      Map<String, Integer> paths = new HashMap<>();
      Map<String, Integer> prefixes = new HashMap<>();
      for (Unit unit : units) {
        for (String path : unit.paths()) paths.merge(path, 1, Integer::sum);
        prefixes.merge(prefix(unit), 1, Integer::sum);
      }
      boolean document = orderedDocument(units);
      for (Unit unit : units) {
        if (unit.doNotTranslate()) continue;
        total++;
        if (document) {
          counts.merge(DOCUMENT, 1L, Long::sum);
        } else {
          Type type =
              multipleAssets && units.size() <= MAX_GROUP_SIZE && units.size() > 1
                  ? Type.ASSET
                  : contextFor(unit, paths, prefixes);
          if (type != null)
            counts.merge(new Recommendation(AiTranslateType.TARGET_ONLY_NEW, type), 1L, Long::sum);
        }
      }
    }

    Optional<Recommendation> recommendation() {
      if (total < 2) return Optional.empty();
      return counts.entrySet().stream()
          .filter(entry -> entry.getValue() * 100 > total * 95)
          .filter(
              entry ->
                  total >= MIN_STRINGS_WITHOUT_GROUPING
                      || entry.getKey().relatedStringsType() != Type.NONE)
          .map(Map.Entry::getKey)
          .findFirst();
    }
  }

  private static boolean orderedDocument(Collection<Unit> units) {
    if (units.size() < 2 || units.size() > AiTranslateDocumentContextProvider.MAX_UNITS)
      return false;
    Set<Integer> positions = new HashSet<>();
    Set<Long> tmUnitIds = new HashSet<>();
    long characters = 0;
    for (Unit unit : units) {
      if (unit.documentPosition() == null
          || unit.documentPosition() < 0
          || !positions.add(unit.documentPosition())
          || !tmUnitIds.add(unit.tmUnitId())) return false;
      characters += unit.documentCharacters();
    }
    // Leave room for locale-specific targets and previous sources in the request's context budget.
    return characters <= AiTranslateDocumentContextProvider.MAX_CHARACTERS / 2;
  }

  private static String prefix(Unit unit) {
    return unit.name() == null ? "" : AiTranslateRelatedStringsProvider.getPrefix(unit.name());
  }

  private static Type contextFor(
      Unit unit, Map<String, Integer> paths, Map<String, Integer> prefixes) {
    int largestPath = unit.paths().stream().mapToInt(paths::get).max().orElse(0);
    if (largestPath >= 2 && largestPath <= MAX_GROUP_SIZE) return Type.USAGES;
    String prefix = prefix(unit);
    int prefixSize = prefix.isBlank() ? 0 : prefixes.get(prefix);
    if (prefixSize >= 2 && prefixSize <= MAX_GROUP_SIZE) return Type.ID_PREFIX;
    return largestPath > MAX_GROUP_SIZE || prefixSize > MAX_GROUP_SIZE ? null : Type.NONE;
  }
}
