package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.TMTextUnitVariant;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads current asset membership, aligned targets and usage locations without entity graphs. */
@Repository
public class AiTranslateDocumentContextQueries {
  static final int MAX_USAGES = 10_000;

  private final EntityManager entityManager;

  public AiTranslateDocumentContextQueries(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  private static final String MEMBERS =
      """
      from AssetTextUnitToTMTextUnit mapping
      join mapping.assetExtraction extraction join extraction.asset asset
      join mapping.assetTextUnit atu join mapping.tmTextUnit tu
      left join TMTextUnitCurrentVariant currentVariant
        on currentVariant.tmTextUnit = tu and currentVariant.locale.id = :localeId
      left join currentVariant.tmTextUnitVariant variant
        on variant.tmTextUnit = tu and variant.locale.id = :localeId
      left join variant.leveraging leveraging
      left join leveraging.sourceTmTextUnit previousSource
      where extraction.id = :extractionId
        and (extraction.contentMd5 = :revision
          or (extraction.contentMd5 is null and :revision is null))
        and asset.id = :assetId and asset.repository.id = :repositoryId
        and atu.assetExtraction = extraction and tu.asset = asset
      """;

  // The preflight budget and row read must see the same source/target snapshot. A short independent
  // transaction also ends before the caller fetches the retained source template from blob storage.
  @Transactional(
      readOnly = true,
      isolation = Isolation.REPEATABLE_READ,
      propagation = Propagation.REQUIRES_NEW)
  public Optional<Data> load(Long repositoryId, Long assetId, Long branchId, Long localeId) {
    List<Metadata> metadata =
        branchId == null
            ? loadAssetMetadata(repositoryId, assetId, localeId)
            : loadBranchMetadata(repositoryId, assetId, branchId, localeId);
    if (metadata.size() != 1) return Optional.empty();
    Metadata document = metadata.getFirst();
    Object[] size =
        entityManager
            .createQuery(
                """
                select count(tu.id), sum(
                  coalesce(length(atu.name), 0) + coalesce(length(atu.content), 0)
                  + coalesce(length(atu.comment), 0) + coalesce(length(tu.content), 0)
                  + coalesce(length(variant.content), 0)
                  + coalesce(length(previousSource.content), 0))
                """
                    + MEMBERS,
                Object[].class)
            .setParameter("repositoryId", repositoryId)
            .setParameter("assetId", assetId)
            .setParameter("extractionId", document.assetExtractionId())
            .setParameter("revision", document.sourceRevision())
            .setParameter("localeId", localeId)
            .getSingleResult();
    long count = ((Number) size[0]).longValue();
    long characters = size[1] == null ? 0 : ((Number) size[1]).longValue();
    if (count > AiTranslateDocumentContextProvider.MAX_UNITS
        || characters > AiTranslateDocumentContextProvider.MAX_CHARACTERS) {
      return Optional.empty();
    }
    String usageMembers =
        MEMBERS.replace(
            "left join TMTextUnitCurrentVariant",
            "join atu.usages location left join TMTextUnitCurrentVariant");
    Object[] usageSize =
        entityManager
            .createQuery(
                "select count(location), sum(length(location)) " + usageMembers, Object[].class)
            .setParameter("repositoryId", repositoryId)
            .setParameter("assetId", assetId)
            .setParameter("extractionId", document.assetExtractionId())
            .setParameter("revision", document.sourceRevision())
            .setParameter("localeId", localeId)
            .getSingleResult();
    long usageCount = ((Number) usageSize[0]).longValue();
    long usageCharacters = usageSize[1] == null ? 0 : ((Number) usageSize[1]).longValue();
    if (usageCount > MAX_USAGES
        || usageCharacters + characters > AiTranslateDocumentContextProvider.MAX_CHARACTERS) {
      return Optional.empty();
    }
    List<Row> rows =
        entityManager
            .createQuery(
                """
                select new com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries$Row(
                  tu.id, atu.name, atu.content, atu.comment, tu.content,
                  variant.content, variant.status, variant.includedInLocalizedFile, previousSource.content,
                  atu.contextPosition)
                """
                    + MEMBERS
                    + " order by tu.id",
                Row.class)
            .setParameter("repositoryId", repositoryId)
            .setParameter("assetId", assetId)
            .setParameter("extractionId", document.assetExtractionId())
            .setParameter("revision", document.sourceRevision())
            .setParameter("localeId", localeId)
            .setMaxResults(AiTranslateDocumentContextProvider.MAX_UNITS + 1)
            .getResultList();
    if (rows.size() != count) return Optional.empty();
    List<Object[]> locations =
        entityManager
            .createQuery(
                "select tu.id, location " + usageMembers + " order by tu.id, location",
                Object[].class)
            .setParameter("repositoryId", repositoryId)
            .setParameter("assetId", assetId)
            .setParameter("extractionId", document.assetExtractionId())
            .setParameter("revision", document.sourceRevision())
            .setParameter("localeId", localeId)
            .setMaxResults(MAX_USAGES + 1)
            .getResultList();
    if (locations.size() != usageCount) return Optional.empty();
    Map<Long, List<String>> usages = new LinkedHashMap<>();
    for (Object[] location : locations) {
      usages
          .computeIfAbsent((Long) location[0], ignored -> new ArrayList<>())
          .add((String) location[1]);
    }
    return Optional.of(new Data(document, rows, usages));
  }

  private List<Metadata> loadBranchMetadata(
      Long repositoryId, Long assetId, Long branchId, Long localeId) {
    return entityManager
        .createQuery(
            """
            select new com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries$Metadata(
              asset.id, branch.id, extraction.id, extraction.contentMd5, asset.path)
            from AssetExtractionByBranch mapping
            join mapping.asset asset join mapping.branch branch
            join mapping.assetExtraction extraction
            where asset.repository.id = :repositoryId and asset.id = :assetId
              and branch.id = :branchId and branch.repository = asset.repository
              and mapping.deleted = false and branch.deleted = false and asset.deleted = false
              and extraction.asset = asset
              and exists (select rl.id from RepositoryLocale rl
                where rl.repository = asset.repository and rl.locale.id = :localeId)
            """,
            Metadata.class)
        .setParameter("repositoryId", repositoryId)
        .setParameter("assetId", assetId)
        .setParameter("branchId", branchId)
        .setParameter("localeId", localeId)
        .setMaxResults(2)
        .getResultList();
  }

  private List<Metadata> loadAssetMetadata(Long repositoryId, Long assetId, Long localeId) {
    return entityManager
        .createQuery(
            """
            select asset.id, extraction.id, extraction.contentMd5, asset.path
            from Asset asset join asset.lastSuccessfulAssetExtraction extraction
            where asset.repository.id = :repositoryId and asset.id = :assetId
              and asset.deleted = false and extraction.asset = asset
              and exists (select rl.id from RepositoryLocale rl
                where rl.repository = asset.repository and rl.locale.id = :localeId)
            """,
            Object[].class)
        .setParameter("repositoryId", repositoryId)
        .setParameter("assetId", assetId)
        .setParameter("localeId", localeId)
        .setMaxResults(2)
        .getResultList()
        .stream()
        .map(
            row ->
                new Metadata((Long) row[0], null, (Long) row[1], (String) row[2], (String) row[3]))
        .toList();
  }

  public record Metadata(
      Long assetId,
      Long branchId,
      Long assetExtractionId,
      String sourceRevision,
      String assetPath) {}

  public record Row(
      Long tmTextUnitId,
      String name,
      String source,
      String sourceDescription,
      String tmSource,
      String target,
      TMTextUnitVariant.Status status,
      Boolean includedInLocalizedFile,
      String previousSource,
      Integer contextPosition) {
    public Row(
        Long tmTextUnitId,
        String name,
        String source,
        String sourceDescription,
        String tmSource,
        String target,
        TMTextUnitVariant.Status status,
        Boolean includedInLocalizedFile,
        String previousSource) {
      this(
          tmTextUnitId,
          name,
          source,
          sourceDescription,
          tmSource,
          target,
          status,
          includedInLocalizedFile,
          previousSource,
          null);
    }
  }

  public record Data(
      Metadata metadata, List<Row> rows, Map<Long, List<String>> usagesByTextUnitId) {
    public Data {
      rows = List.copyOf(rows);
      Map<Long, List<String>> copied = new LinkedHashMap<>();
      usagesByTextUnitId.forEach((id, locations) -> copied.put(id, List.copyOf(locations)));
      usagesByTextUnitId = Map.copyOf(copied);
    }

    public Data(Metadata metadata, List<Row> rows) {
      this(metadata, rows, Map.of());
    }
  }
}
