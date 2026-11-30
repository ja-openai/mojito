package com.box.l10n.mojito.service.tm;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Coordinates policy changes and target writes through the same per-locale revision. */
@Service
public class TMTextUnitUpdatePolicyService {
  private final EntityManager entities;
  private final TMTextUnitCurrentVariantRepository currents;
  private final TMTextUnitRevisionService revisions;

  public TMTextUnitUpdatePolicyService(
      EntityManager entities,
      TMTextUnitCurrentVariantRepository currents,
      TMTextUnitRevisionService revisions) {
    this.entities = entities;
    this.currents = currents;
    this.revisions = revisions;
  }

  public record Policy(Long tmTextUnitId, Long localeId, TranslationUpdatePolicy updatePolicy) {}

  @Transactional(readOnly = true)
  public Policy get(Long unitId, Long localeId) {
    validateIdentity(unitId, localeId);
    if (entities.find(TMTextUnit.class, unitId) == null
        || entities.find(Locale.class, localeId) == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Text unit or locale not found");
    }
    var current = currents.findByLocale_IdAndTmTextUnit_Id(localeId, unitId);
    return new Policy(unitId, localeId, policy(current));
  }

  @Transactional
  public Policy update(
      Long unitId,
      Long localeId,
      TranslationUpdatePolicy expected,
      TranslationUpdatePolicy requested) {
    if (expected == null || requested == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Both update policies are required");
    }
    validateIdentity(unitId, localeId);
    if (entities.find(Locale.class, localeId) == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Locale not found");
    }
    var current = readCurrentForWrite(unitId, localeId);
    var unit = entities.getReference(TMTextUnit.class, unitId);
    if (unit.getAsset() != null
        && unit.getAsset().getRepository() != null
        && unit.getAsset().getRepository().getSourceLocale() != null
        && localeId.equals(unit.getAsset().getRepository().getSourceLocale().getId())) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Update policy applies to target locales only");
    }
    if (policy(current) != expected) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "The update policy changed. Refresh it before saving.");
    }
    if (requested == expected) return new Policy(unitId, localeId, requested);
    if (current == null) {
      var locale = entities.find(Locale.class, localeId);
      if (locale == null) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Locale not found");
      }
      current = new TMTextUnitCurrentVariant();
      current.setTm(unit.getTm());
      current.setAsset(unit.getAsset());
      current.setTmTextUnit(unit);
      current.setLocale(locale);
    }
    current.setUpdatePolicy(requested);
    currents.save(current);
    return new Policy(unitId, localeId, requested);
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public TMTextUnitCurrentVariant readCurrentForWrite(Long unitId, Long localeId) {
    validateIdentity(unitId, localeId);
    boolean firstRead = revisions.watch(unitId, localeId);
    var unit = entities.find(TMTextUnit.class, unitId);
    if (unit == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Text unit not found");
    }
    var current = currents.findByLocale_IdAndTmTextUnit_Id(localeId, unitId);
    if (firstRead && current != null) {
      entities.refresh(current);
      if (current.getTmTextUnitVariant() != null) entities.refresh(current.getTmTextUnitVariant());
    }
    return current;
  }

  public static TranslationUpdatePolicy policy(TMTextUnitCurrentVariant current) {
    return current == null ? TranslationUpdatePolicy.NORMAL : current.getUpdatePolicy();
  }

  public static boolean blocksAutomaticWrite(TMTextUnitCurrentVariant current) {
    return policy(current) == TranslationUpdatePolicy.READ_ONLY
        || (policy(current) == TranslationUpdatePolicy.PRESERVE
            && current.getTmTextUnitVariant() != null);
  }

  public static void requireEditable(TMTextUnitCurrentVariant current) {
    if (policy(current) == TranslationUpdatePolicy.READ_ONLY) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "This translation is read-only. Change its update policy first.");
    }
  }

  private static void validateIdentity(Long unitId, Long localeId) {
    if (unitId == null || unitId <= 0 || localeId == null || localeId <= 0) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid text unit or locale");
    }
  }
}
