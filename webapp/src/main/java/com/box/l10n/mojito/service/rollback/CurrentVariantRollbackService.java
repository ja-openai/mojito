package com.box.l10n.mojito.service.rollback;

import com.box.l10n.mojito.JSR310Migration;
import com.box.l10n.mojito.entity.Locale_;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant_;
import com.box.l10n.mojito.entity.TMTextUnit_;
import com.box.l10n.mojito.entity.TM_;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitUpdatePolicyService;
import com.google.common.base.Preconditions;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import org.hibernate.envers.AuditReader;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.query.AuditEntity;
import org.hibernate.envers.query.AuditQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * @author aloison
 */
@Service
public class CurrentVariantRollbackService {

  /** logger */
  static Logger logger = LoggerFactory.getLogger(CurrentVariantRollbackService.class);

  @Autowired EntityManager entityManager;

  @Autowired TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository;

  @Autowired TMTextUnitUpdatePolicyService updatePolicyService;

  /**
   * Rollbacks the current variants of the given TM to the state at the given date.
   *
   * @param rollbackDateTime Date at which the {@link TMTextUnitCurrentVariant}s will be rollbacked
   *     to
   * @param tmId ID of the TM the {@link TMTextUnitCurrentVariant}s to be rolled back should belong
   *     to
   */
  @Transactional
  public void rollbackCurrentVariantsFromTMToDate(ZonedDateTime rollbackDateTime, Long tmId) {
    rollbackCurrentVariantsFromTMToDate(
        rollbackDateTime, tmId, new CurrentVariantRollbackParameters());
  }

  /**
   * Rollbacks the current variants of the given TM to the state at the given date. It will rollback
   * the current variants for the given parameters (per locale, per TMTextUnit).
   *
   * @param rollbackDateTime Date at which the {@link TMTextUnitCurrentVariant}s will be rollbacked
   *     to
   * @param tmId ID of the TM the {@link TMTextUnitCurrentVariant}s to be rolled back should belong
   *     to
   * @param extraParameters Extra parameters to filter what to rollback (should not be null)
   */
  @Transactional
  public void rollbackCurrentVariantsFromTMToDate(
      ZonedDateTime rollbackDateTime, Long tmId, CurrentVariantRollbackParameters extraParameters) {

    Preconditions.checkNotNull(extraParameters, "Extra parameters should not be null");

    Map<TranslationKey, TMTextUnitCurrentVariant> historicalVariants = new LinkedHashMap<>();
    for (var historical : findHistoricalVariants(rollbackDateTime, tmId, extraParameters)) {
      historicalVariants.put(key(historical), historical);
    }
    var keys =
        new TreeSet<>(
            Comparator.comparing(TranslationKey::textUnitId)
                .thenComparing(TranslationKey::localeId));
    keys.addAll(historicalVariants.keySet());
    findCurrentVariants(tmId, extraParameters).forEach(current -> keys.add(key(current)));

    // The policy belongs to the present translation, not the historical target being restored.
    // Watch and reread each row; the final revision fence rejects concurrent policy changes.
    for (var key : keys) {
      var current = updatePolicyService.readCurrentForWrite(key.textUnitId(), key.localeId());
      var policy = TMTextUnitUpdatePolicyService.policy(current);
      if (policy == TranslationUpdatePolicy.READ_ONLY) {
        continue;
      }
      var historical = historicalVariants.get(key);
      if (historical == null) {
        if (current == null) continue;
        if (policy == TranslationUpdatePolicy.NORMAL) {
          tmTextUnitCurrentVariantRepository.delete(current);
        } else if (current.getTmTextUnitVariant() != null) {
          current.setTmTextUnitVariant(null);
          tmTextUnitCurrentVariantRepository.save(current);
        }
      } else if (current == null) {
        // Historical policies must not be resurrected by a target rollback.
        tmTextUnitCurrentVariantRepository.save(copyAsNewCurrentVariant(historical));
      } else if (!Objects.equals(variantId(current), variantId(historical))) {
        current.setTmTextUnitVariant(historical.getTmTextUnitVariant());
        tmTextUnitCurrentVariantRepository.save(current);
      }
    }
  }

  protected List<TMTextUnitCurrentVariant> findCurrentVariants(
      Long tmId, CurrentVariantRollbackParameters extraParameters) {
    CriteriaBuilder criteriaBuilder = entityManager.getCriteriaBuilder();
    CriteriaQuery<TMTextUnitCurrentVariant> criteria =
        criteriaBuilder.createQuery(TMTextUnitCurrentVariant.class);
    Root<TMTextUnitCurrentVariant> root = criteria.from(TMTextUnitCurrentVariant.class);

    List<Predicate> predicates = new ArrayList<>();

    Predicate tmPredicate =
        criteriaBuilder.equal(root.get(TMTextUnitCurrentVariant_.tm).get(TM_.id), tmId);
    predicates.add(tmPredicate);

    List<Long> localeIdsToRollback = extraParameters.getLocaleIds();
    if (localeIdsToRollback != null && !localeIdsToRollback.isEmpty()) {
      Predicate localesPredicate =
          criteriaBuilder.isTrue(
              root.get(TMTextUnitCurrentVariant_.locale).get(Locale_.id).in(localeIdsToRollback));
      predicates.add(localesPredicate);
    }

    List<Long> tmTextUnitIdsToRollback = extraParameters.getTmTextUnitIds();
    if (tmTextUnitIdsToRollback != null && !tmTextUnitIdsToRollback.isEmpty()) {
      Predicate tmTextUnitPredicate =
          criteriaBuilder.isTrue(
              root.get(TMTextUnitCurrentVariant_.tmTextUnit)
                  .get(TMTextUnit_.id)
                  .in(tmTextUnitIdsToRollback));
      predicates.add(tmTextUnitPredicate);
    }

    criteria.where(predicates.toArray(new Predicate[0]));

    return entityManager.createQuery(criteria).getResultList();
  }

  protected List<TMTextUnitCurrentVariant> findHistoricalVariants(
      ZonedDateTime rollbackDateTime, Long tmId, CurrentVariantRollbackParameters extraParameters) {
    AuditQuery auditQuery = buildInsertAuditQuery(rollbackDateTime, tmId, extraParameters);
    return (List<TMTextUnitCurrentVariant>) auditQuery.getResultList();
  }

  private record TranslationKey(Long textUnitId, Long localeId) {}

  private static TranslationKey key(TMTextUnitCurrentVariant variant) {
    return new TranslationKey(variant.getTmTextUnit().getId(), variant.getLocale().getId());
  }

  private static Long variantId(TMTextUnitCurrentVariant current) {
    return current.getTmTextUnitVariant() == null ? null : current.getTmTextUnitVariant().getId();
  }

  private TMTextUnitCurrentVariant copyAsNewCurrentVariant(
      TMTextUnitCurrentVariant currentVariantAtRollbackDate) {
    TMTextUnitCurrentVariant currentVariant = new TMTextUnitCurrentVariant();
    currentVariant.setTm(currentVariantAtRollbackDate.getTm());
    currentVariant.setAsset(currentVariantAtRollbackDate.getAsset());
    currentVariant.setTmTextUnit(currentVariantAtRollbackDate.getTmTextUnit());
    currentVariant.setTmTextUnitVariant(currentVariantAtRollbackDate.getTmTextUnitVariant());
    currentVariant.setLocale(currentVariantAtRollbackDate.getLocale());
    currentVariant.setCreatedByUser(currentVariantAtRollbackDate.getCreatedByUser());
    currentVariant.setCreatedDate(currentVariantAtRollbackDate.getCreatedDate());
    currentVariant.setLastModifiedDate(currentVariantAtRollbackDate.getLastModifiedDate());
    return currentVariant;
  }

  /**
   * Builds the query to insert new {@link com.box.l10n.mojito.entity.TMTextUnitCurrentVariant}s as
   * they were at the rollback date.
   *
   * @param rollbackDateTime Date at which the {@link TMTextUnitCurrentVariant}s will be rollbacked
   *     to
   * @param tmId ID of the TM the {@link TMTextUnitCurrentVariant}s to be rolled back should belong
   *     to
   * @param extraParameters Extra parameters to filter what to rollback
   * @return The insert audit query
   */
  protected AuditQuery buildInsertAuditQuery(
      ZonedDateTime rollbackDateTime, Long tmId, CurrentVariantRollbackParameters extraParameters) {

    logger.trace("Building the insert tmTextUnitCurrentVariants audit query");

    AuditReader auditReader = AuditReaderFactory.get(entityManager);
    Number revNumberAtDate =
        auditReader.getRevisionNumberForDate(JSR310Migration.dateTimeToDate(rollbackDateTime));

    AuditQuery auditQuery =
        auditReader
            .createQuery()
            .forEntitiesAtRevision(
                TMTextUnitCurrentVariant.class,
                TMTextUnitCurrentVariant.class.getName(),
                revNumberAtDate,
                true)
            .add(AuditEntity.property("tm_id").eq(tmId));

    List<Long> localeIdsToRollback = extraParameters.getLocaleIds();
    if (localeIdsToRollback != null && !localeIdsToRollback.isEmpty()) {
      var locales = AuditEntity.disjunction();
      for (Long localeIdToRollback : localeIdsToRollback) {
        locales.add(AuditEntity.relatedId("locale").eq(localeIdToRollback));
      }
      auditQuery.add(locales);
    }

    List<Long> tmTextUnitIdsToRollback = extraParameters.getTmTextUnitIds();
    if (tmTextUnitIdsToRollback != null && !tmTextUnitIdsToRollback.isEmpty()) {
      var textUnits = AuditEntity.disjunction();
      for (Long tmTextUnitIdToRollback : tmTextUnitIdsToRollback) {
        textUnits.add(AuditEntity.relatedId("tmTextUnit").eq(tmTextUnitIdToRollback));
      }
      auditQuery.add(textUnits);
    }

    return auditQuery;
  }
}
