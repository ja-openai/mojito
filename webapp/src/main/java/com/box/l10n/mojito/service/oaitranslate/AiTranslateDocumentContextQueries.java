package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.TMTextUnitVariant;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads one current branch extraction and its aligned targets without loading entity graphs. */
@Repository
public class AiTranslateDocumentContextQueries {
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
      where extraction.id = :extractionId and extraction.contentMd5 = :revision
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
        entityManager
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
                  and extraction.asset = asset and extraction.contentMd5 is not null
                  and extraction.filterOptionsMd5 is not null and lower(asset.path) like '%.mdx'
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
    List<Row> rows =
        entityManager
            .createQuery(
                """
                select new com.box.l10n.mojito.service.oaitranslate.AiTranslateDocumentContextQueries$Row(
                  tu.id, atu.name, atu.content, atu.comment, tu.content,
                  variant.content, variant.status, variant.includedInLocalizedFile, previousSource.content)
                """
                    + MEMBERS,
                Row.class)
            .setParameter("repositoryId", repositoryId)
            .setParameter("assetId", assetId)
            .setParameter("extractionId", document.assetExtractionId())
            .setParameter("revision", document.sourceRevision())
            .setParameter("localeId", localeId)
            .setMaxResults(AiTranslateDocumentContextProvider.MAX_UNITS + 1)
            .getResultList();
    if (rows.size() != count) return Optional.empty();
    return Optional.of(new Data(document, List.copyOf(rows)));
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
      String previousSource) {}

  public record Data(Metadata metadata, List<Row> rows) {}
}
