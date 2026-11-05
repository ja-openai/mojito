package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.AssetExtractionByBranch;
import com.box.l10n.mojito.entity.AssetExtractionByBranch_;
import com.box.l10n.mojito.entity.AssetExtraction_;
import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.entity.AssetTextUnitToTMTextUnit;
import com.box.l10n.mojito.entity.AssetTextUnitToTMTextUnit_;
import com.box.l10n.mojito.entity.AssetTextUnit_;
import com.box.l10n.mojito.entity.Asset_;
import com.box.l10n.mojito.entity.Branch_;
import com.box.l10n.mojito.entity.Locale_;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.RepositoryLocale_;
import com.box.l10n.mojito.entity.Repository_;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant_;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariantLeveraging_;
import com.box.l10n.mojito.entity.TMTextUnitVariant_;
import com.box.l10n.mojito.entity.TMTextUnit_;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.hibernate.Session;
import org.hibernate.query.criteria.HibernateCriteriaBuilder;
import org.hibernate.query.criteria.JpaCriteriaQuery;
import org.hibernate.query.criteria.JpaFrom;
import org.hibernate.query.sqm.tree.SqmJoinType;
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

  // The preflight budget and row read must see the same source/target snapshot. A short independent
  // transaction also ends before the caller fetches the retained source template from blob storage.
  @Transactional(
      readOnly = true,
      isolation = Isolation.REPEATABLE_READ,
      propagation = Propagation.REQUIRES_NEW)
  public Optional<Data> load(Long repositoryId, Long assetId, Long branchId, Long localeId) {
    var cb = entityManager.unwrap(Session.class).getCriteriaBuilder();
    List<Metadata> metadata = loadMetadata(cb, repositoryId, assetId, branchId, localeId);
    if (metadata.size() != 1) return Optional.empty();
    Metadata document = metadata.getFirst();

    Size rowSize = rowSize(cb, repositoryId, document, localeId);
    if (rowSize.count() > AiTranslateDocumentContextProvider.MAX_UNITS
        || rowSize.characters() > AiTranslateDocumentContextProvider.MAX_CHARACTERS) {
      return Optional.empty();
    }
    // Merged extraction usages cannot be attributed to a single branch.
    Size usageSize = branchId == null ? new Size(0, 0) : usageSize(cb, repositoryId, document);
    if (usageSize.count() > MAX_USAGES
        || usageSize.characters() + rowSize.characters()
            > AiTranslateDocumentContextProvider.MAX_CHARACTERS) {
      return Optional.empty();
    }
    List<Row> rows = loadRows(cb, repositoryId, document, localeId);
    if (rows.size() != rowSize.count()) return Optional.empty();
    if (branchId == null) return Optional.of(new Data(document, rows, Map.of()));
    List<Usage> locations = loadUsages(cb, repositoryId, document);
    if (locations.size() != usageSize.count()) return Optional.empty();
    Map<Long, List<String>> usages = new LinkedHashMap<>();
    for (Usage usage : locations) {
      usages
          .computeIfAbsent(usage.textUnitId(), ignored -> new ArrayList<>())
          .add(usage.location());
    }
    return Optional.of(new Data(document, rows, usages));
  }

  private record Members(JpaFrom<?, AssetTextUnit> assetUnit, JpaFrom<?, TMTextUnit> textUnit) {}

  private static Members joinMembers(
      HibernateCriteriaBuilder cb,
      JpaCriteriaQuery<?> query,
      Long repositoryId,
      Metadata document) {
    var mapping = query.from(AssetTextUnitToTMTextUnit.class);
    var extraction = mapping.join(AssetTextUnitToTMTextUnit_.assetExtraction);
    var asset = extraction.join(AssetExtraction_.asset);
    var assetUnit = mapping.join(AssetTextUnitToTMTextUnit_.assetTextUnit);
    var textUnit = mapping.join(AssetTextUnitToTMTextUnit_.tmTextUnit);
    var revision = extraction.get(AssetExtraction_.contentMd5);
    query.where(
        cb.equal(extraction.get(AssetExtraction_.id), document.assetExtractionId()),
        document.sourceRevision() == null
            ? revision.isNull()
            : cb.equal(revision, document.sourceRevision()),
        cb.equal(asset.get(Asset_.id), document.assetId()),
        cb.equal(asset.get(Asset_.repository).get(Repository_.id), repositoryId),
        cb.equal(assetUnit.get(AssetTextUnit_.assetExtraction), extraction),
        cb.equal(textUnit.get(TMTextUnit_.asset), asset));
    return new Members(assetUnit, textUnit);
  }

  private record Targets(Path<TMTextUnitVariant> variant, Path<String> previousSource) {}

  private static Targets joinTargets(
      HibernateCriteriaBuilder cb, JpaFrom<?, TMTextUnit> textUnit, Long localeId) {
    var current = textUnit.join(TMTextUnitCurrentVariant.class, SqmJoinType.LEFT);
    current.on(
        cb.equal(current.get(TMTextUnitCurrentVariant_.tmTextUnit), textUnit),
        cb.equal(current.get(TMTextUnitCurrentVariant_.locale).get(Locale_.id), localeId));
    var variant = current.join(TMTextUnitCurrentVariant_.tmTextUnitVariant, JoinType.LEFT);
    variant.on(
        cb.equal(variant.get(TMTextUnitVariant_.tmTextUnit), textUnit),
        cb.equal(variant.get(TMTextUnitVariant_.locale).get(Locale_.id), localeId));
    var previousSource =
        variant
            .join(TMTextUnitVariant_.leveraging, JoinType.LEFT)
            .join(TMTextUnitVariantLeveraging_.sourceTmTextUnit, JoinType.LEFT);
    return new Targets(variant, previousSource.get(TMTextUnit_.content));
  }

  private record Size(long count, long characters) {}

  private Size rowSize(
      HibernateCriteriaBuilder cb, Long repositoryId, Metadata document, Long localeId) {
    var query = cb.createQuery(Size.class);
    var members = joinMembers(cb, query, repositoryId, document);
    var targets = joinTargets(cb, members.textUnit(), localeId);
    var assetUnit = members.assetUnit();
    var text =
        List.of(
            assetUnit.get(AssetTextUnit_.name),
            assetUnit.get(AssetTextUnit_.content),
            assetUnit.get(AssetTextUnit_.comment),
            members.textUnit().get(TMTextUnit_.content),
            targets.variant().get(TMTextUnitVariant_.content),
            targets.previousSource());
    Expression<Integer> characters = cb.literal(0);
    for (Path<String> field : text) {
      characters = cb.sum(characters, cb.coalesce(cb.length(field), 0));
    }
    query.select(
        cb.construct(
            Size.class,
            cb.count(members.textUnit().get(TMTextUnit_.id)),
            cb.coalesce(cb.sumAsLong(characters), 0L)));
    return entityManager.createQuery(query).getSingleResult();
  }

  private Size usageSize(HibernateCriteriaBuilder cb, Long repositoryId, Metadata document) {
    var query = cb.createQuery(Size.class);
    var members = joinMembers(cb, query, repositoryId, document);
    var location = members.assetUnit().join(AssetTextUnit_.usages);
    query.select(
        cb.construct(
            Size.class, cb.count(location), cb.coalesce(cb.sumAsLong(cb.length(location)), 0L)));
    return entityManager.createQuery(query).getSingleResult();
  }

  private List<Row> loadRows(
      HibernateCriteriaBuilder cb, Long repositoryId, Metadata document, Long localeId) {
    var query = cb.createQuery(Row.class);
    var members = joinMembers(cb, query, repositoryId, document);
    var targets = joinTargets(cb, members.textUnit(), localeId);
    var assetUnit = members.assetUnit();
    var textUnit = members.textUnit();
    var id = textUnit.get(TMTextUnit_.id);
    query
        .select(
            cb.construct(
                Row.class,
                id,
                assetUnit.get(AssetTextUnit_.name),
                assetUnit.get(AssetTextUnit_.content),
                assetUnit.get(AssetTextUnit_.comment),
                textUnit.get(TMTextUnit_.content),
                targets.variant().get(TMTextUnitVariant_.content),
                targets.variant().get(TMTextUnitVariant_.status),
                targets.variant().get(TMTextUnitVariant_.includedInLocalizedFile),
                targets.previousSource(),
                assetUnit.get(AssetTextUnit_.contextPosition)))
        .orderBy(cb.asc(id));
    return entityManager
        .createQuery(query)
        .setMaxResults(AiTranslateDocumentContextProvider.MAX_UNITS + 1)
        .getResultList();
  }

  private record Usage(Long textUnitId, String location) {}

  private List<Usage> loadUsages(
      HibernateCriteriaBuilder cb, Long repositoryId, Metadata document) {
    var query = cb.createQuery(Usage.class);
    var members = joinMembers(cb, query, repositoryId, document);
    var id = members.textUnit().get(TMTextUnit_.id);
    var location = members.assetUnit().join(AssetTextUnit_.usages);
    query.select(cb.construct(Usage.class, id, location)).orderBy(cb.asc(id), cb.asc(location));
    return entityManager.createQuery(query).setMaxResults(MAX_USAGES + 1).getResultList();
  }

  private List<Metadata> loadMetadata(
      HibernateCriteriaBuilder cb, Long repositoryId, Long assetId, Long branchId, Long localeId) {
    var query = cb.createQuery(Metadata.class);
    List<Predicate> filters = new ArrayList<>();
    Path<Asset> asset;
    Path<AssetExtraction> extraction;
    Expression<Long> selectedBranchId;

    if (branchId == null) {
      var currentAsset = query.from(Asset.class);
      asset = currentAsset;
      extraction = currentAsset.join(Asset_.lastSuccessfulAssetExtraction);
      selectedBranchId = cb.nullLiteral(Long.class);
    } else {
      var mapping = query.from(AssetExtractionByBranch.class);
      asset = mapping.join(AssetExtractionByBranch_.asset);
      extraction = mapping.join(AssetExtractionByBranch_.assetExtraction);
      var branch = mapping.join(AssetExtractionByBranch_.branch);
      selectedBranchId = branch.get(Branch_.id);
      filters.add(cb.equal(selectedBranchId, branchId));
      filters.add(cb.equal(branch.get(Branch_.repository), asset.get(Asset_.repository)));
      filters.add(cb.equal(branch.get(Branch_.deleted), cb.literal(false)));
      filters.add(cb.equal(mapping.get(AssetExtractionByBranch_.deleted), cb.literal(false)));
    }

    var repository = asset.get(Asset_.repository);
    var locales = query.subquery(Long.class);
    var locale = locales.from(RepositoryLocale.class);
    locales
        .select(locale.get(RepositoryLocale_.id))
        .where(
            cb.equal(locale.get(RepositoryLocale_.repository).get(Repository_.id), repositoryId),
            cb.equal(locale.get(RepositoryLocale_.locale).get(Locale_.id), localeId));

    filters.add(cb.equal(repository.get(Repository_.id), repositoryId));
    filters.add(cb.equal(asset.get(Asset_.id), assetId));
    filters.add(cb.equal(asset.get(Asset_.deleted), cb.literal(false)));
    filters.add(cb.equal(extraction.get(AssetExtraction_.asset), asset));
    filters.add(cb.exists(locales));
    query
        .select(
            cb.construct(
                Metadata.class,
                asset.get(Asset_.id),
                selectedBranchId,
                extraction.get(AssetExtraction_.id),
                extraction.get(AssetExtraction_.contentMd5),
                asset.get(Asset_.path)))
        .where(filters.toArray(Predicate[]::new));
    return entityManager.createQuery(query).setMaxResults(2).getResultList();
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
      Integer contextPosition) {}

  public record Data(
      Metadata metadata, List<Row> rows, Map<Long, List<String>> usagesByTextUnitId) {
    public Data {
      rows = List.copyOf(rows);
      Map<Long, List<String>> copied = new LinkedHashMap<>();
      usagesByTextUnitId.forEach((id, locations) -> copied.put(id, List.copyOf(locations)));
      usagesByTextUnitId = Map.copyOf(copied);
    }
  }
}
