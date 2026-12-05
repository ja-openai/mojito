package com.box.l10n.mojito.service.badtranslation;

import com.box.l10n.mojito.entity.TranslationIncident;
import com.box.l10n.mojito.entity.TranslationIncidentStatus;
import jakarta.persistence.LockModeType;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface TranslationIncidentRepository
    extends JpaRepository<TranslationIncident, Long>,
        JpaSpecificationExecutor<TranslationIncident> {

  Optional<TranslationIncident> findByActiveIntakeFingerprint(String fingerprint);

  @Query(
      "select i from TranslationIncident i where i.selectedTmTextUnitId = :unitId and"
          + " i.resolvedLocaleId = :localeId and i.status ="
          + " com.box.l10n.mojito.entity.TranslationIncidentStatus.OPEN order by i.id desc")
  List<TranslationIncident> findRecentOpenForString(
      @Param("unitId") Long unitId, @Param("localeId") Long localeId, Pageable pageable);

  @Modifying
  @Query(
      """
      update TranslationIncident i
      set i.intakeFingerprint = :key, i.activeIntakeFingerprint = :key,
          i.version = i.version + 1, i.lastModifiedDate = :modified
      where i.id = :id and i.version = :version and i.intakeFingerprint is null
        and i.status = com.box.l10n.mojito.entity.TranslationIncidentStatus.OPEN
      """)
  void keyLegacyOpenIncident(
      @Param("id") Long id,
      @Param("version") long version,
      @Param("key") String key,
      @Param("modified") ZonedDateTime modified);

  Optional<TranslationIncident> findByReviewFindingId(String findingId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  Optional<TranslationIncident> findForUpdateByReviewFindingId(String findingId);

  List<TranslationIncident> findAllByIdInOrderByIdAsc(Set<Long> ids);

  @Query(
      value =
          "select * from translation_incident where id in (:ids) order by id for update skip locked",
      nativeQuery = true)
  List<TranslationIncident> claimAvailableByIds(@Param("ids") Set<Long> ids);

  Page<TranslationIncident> findAllByOrderByCreatedDateDesc(Pageable pageable);

  Page<TranslationIncident> findAllByStatusOrderByCreatedDateDesc(
      TranslationIncidentStatus status, Pageable pageable);
}
