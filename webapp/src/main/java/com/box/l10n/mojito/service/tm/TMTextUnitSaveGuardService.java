package com.box.l10n.mojito.service.tm;

import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import jakarta.persistence.EntityManager;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Keeps an editor's exact current-target comparison and write under one optimistic revision. */
@Service
public class TMTextUnitSaveGuardService {
  private final UserService users;
  private final EntityManager entityManager;
  private final TMTextUnitCurrentVariantRepository currents;
  private final TMTextUnitRevisionService revisions;

  public TMTextUnitSaveGuardService(
      UserService users,
      EntityManager entityManager,
      TMTextUnitCurrentVariantRepository currents,
      TMTextUnitRevisionService revisions) {
    this.users = users;
    this.entityManager = entityManager;
    this.currents = currents;
    this.revisions = revisions;
  }

  // TextUnitWS supplies READ_COMMITTED; the final revision fence rejects concurrent changes.
  @Transactional(propagation = Propagation.MANDATORY)
  public TextUnitDTO save(
      Long unitId, Long localeId, Long expectedVariantId, Supplier<TextUnitDTO> write) {
    if (unitId == null
        || unitId <= 0
        || localeId == null
        || localeId <= 0
        || (expectedVariantId != null && expectedVariantId <= 0)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid translation baseline");
    }
    users.checkUserCanEditLocale(localeId);
    boolean firstRead = revisions.watch(unitId, localeId);
    var unit = entityManager.find(TMTextUnit.class, unitId);
    if (unit == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Text unit not found");
    }
    var current = currents.findByLocale_IdAndTmTextUnit_Id(localeId, unitId);
    if (firstRead && current != null) {
      entityManager.refresh(current);
      if (current.getTmTextUnitVariant() != null)
        entityManager.refresh(current.getTmTextUnitVariant());
    }
    Long currentVariantId =
        current == null || current.getTmTextUnitVariant() == null
            ? null
            : current.getTmTextUnitVariant().getId();
    // Ordinary editors can intentionally recreate a deleted translation. Deletion retains a
    // current row with a null variant, which is the same absent-target baseline shown in the UI.
    if (!Objects.equals(currentVariantId, expectedVariantId)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "The translation changed. Refresh it before saving your edit.");
    }
    return write.get();
  }
}
