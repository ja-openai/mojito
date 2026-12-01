package com.box.l10n.mojito.service.badtranslation;

import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationIncident;
import com.box.l10n.mojito.service.agentreview.AgentReviewStateFingerprint;
import com.box.l10n.mojito.service.agentreview.AgentReviewStateService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import jakarta.persistence.EntityManager;
import java.util.Objects;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Shared incident identity for REST/MCP reports and routed agent findings. */
@Service
public class TranslationIncidentIntakeService {
  private final TMTextUnitRevisionService revisions;
  private final TranslationIncidentRepository incidents;
  private final AgentReviewStateService reviewedStates;
  private final TMTextUnitCurrentVariantRepository currentVariants;
  private final EntityManager entityManager;

  public TranslationIncidentIntakeService(
      TranslationIncidentRepository incidents,
      AgentReviewStateService reviewedStates,
      TMTextUnitCurrentVariantRepository currentVariants,
      EntityManager entityManager,
      TMTextUnitRevisionService revisions) {
    this.revisions = revisions;
    this.incidents = incidents;
    this.reviewedStates = reviewedStates;
    this.currentVariants = currentVariants;
    this.entityManager = entityManager;
  }

  /**
   * Resolve the report against a revision-guarded current snapshot before it can become an
   * incident.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public TranslationIncident create(TranslationIncident incident, String concernKey) {
    if (incident.getReviewTeamId() != null
        && entityManager.find(com.box.l10n.mojito.entity.Team.class, incident.getReviewTeamId())
            == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid teamId is required");
    }
    if (incident.getSelectedTmTextUnitId() != null) {
      boolean firstWatch =
          revisions.watch(incident.getSelectedTmTextUnitId(), incident.getResolvedLocaleId());
      TMTextUnit unit = entityManager.find(TMTextUnit.class, incident.getSelectedTmTextUnitId());
      if (unit == null)
        throw new ResponseStatusException(HttpStatus.CONFLICT, "Reported string no longer exists");
      if (firstWatch) entityManager.refresh(unit);
      var currentRow =
          currentVariants.findByLocale_IdAndTmTextUnit_Id(
              incident.getResolvedLocaleId(), unit.getId());
      if (firstWatch && currentRow != null) entityManager.refresh(currentRow);
      TMTextUnitVariant current = currentRow == null ? null : currentRow.getTmTextUnitVariant();
      if (firstWatch && current != null) entityManager.refresh(current);
      // The lookup snapshot also contains reject/audit context. Do not silently mix it with a new
      // target.
      if (!Objects.equals(unit.getContent(), incident.getSelectedSource())
          || !Objects.equals(
              current == null ? null : current.getId(), incident.getSelectedTmTextUnitVariantId())
          || (current != null
              && (!Objects.equals(current.getContent(), incident.getSelectedTarget())
                  || !Objects.equals(
                      current.getStatus() == null ? null : current.getStatus().name(),
                      incident.getSelectedTranslationStatus())
                  || !Objects.equals(
                      current.isIncludedInLocalizedFile(),
                      incident.getSelectedIncludedInLocalizedFile())))) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "Translation changed during lookup; retry this report");
      }
      incident.setSelectedSourceComment(unit.getComment());
      if (current == null) {
        incident.setSelectedTarget(null);
        incident.setSelectedTranslationStatus(null);
        incident.setSelectedIncludedInLocalizedFile(null);
      }
      incident.setSelectedTmTextUnitCurrentVariantId(
          currentRow == null ? null : currentRow.getId());
      String state = state(incident);
      if (reviewedStates.isReviewed(incident.getReviewTeamId(), incident.getReviewType(), state)) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT,
            "This exact translation has already been reviewed by this team. Use Review again for an"
                + " explicit new round.");
      }
      incident.setIntakeFingerprint(
          AgentReviewStateFingerprint.finding(
              incident.getReviewTeamId(),
              incident.getReviewType(),
              state,
              concernKey,
              incident.getReason()));
    } else {
      // Unresolved reports share no mutable string snapshot. Their exact active fingerprint is
      // protected by the unique constraint, without reserving unrelated reports in this locale.
      String unresolved =
          AgentReviewStateFingerprint.of(
              null,
              incident.getResolvedLocaleId(),
              incident.getStringId(),
              incident.getRepositoryName(),
              null,
              incident.getLookupCandidatesJson(),
              incident.getLookupResolutionStatus(),
              null);
      incident.setIntakeFingerprint(
          AgentReviewStateFingerprint.finding(
              incident.getReviewTeamId(),
              incident.getReviewType(),
              unresolved,
              concernKey,
              incident.getReason()));
    }
    return saveOrReuse(incident);
  }

  private TranslationIncident findLegacyPending(TranslationIncident incoming) {
    for (TranslationIncident candidate :
        incidents.findRecentOpenForString(
            incoming.getSelectedTmTextUnitId(),
            incoming.getResolvedLocaleId(),
            org.springframework.data.domain.PageRequest.of(0, 100))) {
      if (candidate.getIntakeFingerprint() != null) continue;
      Long teamId = candidate.getReviewTeamId();
      if (teamId == null && candidate.getReviewRunId() != null) {
        var owner =
            entityManager.find(
                com.box.l10n.mojito.entity.agentreview.AgentReviewRun.class,
                candidate.getReviewRunId());
        if (owner != null) teamId = owner.getTeamId();
      }
      String key =
          AgentReviewStateFingerprint.finding(
              teamId, candidate.getReviewType(), state(candidate), null, candidate.getReason());
      if (incoming.getIntakeFingerprint().equals(key)) {
        candidate.setIntakeFingerprint(key);
        incidents.flush();
        return candidate;
      }
    }
    return null;
  }

  /**
   * Matched callers watch the translation revision; the unique active key also covers absent rows.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public TranslationIncident saveOrReuse(TranslationIncident incident) {
    try {
      if (incident.getActiveIntakeFingerprint() != null) {
        TranslationIncident existing =
            incidents
                .findByActiveIntakeFingerprint(incident.getActiveIntakeFingerprint())
                .orElse(null);
        if (existing != null) return existing;
        if (incident.getSelectedTmTextUnitId() != null) {
          TranslationIncident legacy = findLegacyPending(incident);
          if (legacy != null) return legacy;
        }
      }
      return incidents.saveAndFlush(incident);
    } catch (RuntimeException failure) {
      if (!activeIntakeConflict(failure)) throw failure;
      // A constraint failure aborts this transaction. A fresh request can reuse the committed
      // winner; querying again here would use the failed persistence context.
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "A matching incident is already pending. Refresh and reuse that incident.",
          failure);
    }
  }

  private boolean activeIntakeConflict(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof ConstraintViolationException violation) {
        String constraint = violation.getConstraintName();
        if (constraint != null) {
          constraint = constraint.replace("`", "").replace("\"", "").replace("'", "");
          constraint = constraint.substring(constraint.lastIndexOf('.') + 1);
          if (constraint.equalsIgnoreCase("UK__TRANSLATION_INCIDENT__ACTIVE_INTAKE")) return true;
        }
      }
      if (cause.getCause() == cause) break;
    }
    return false;
  }

  public static String state(TranslationIncident incident) {
    return AgentReviewStateFingerprint.of(
        incident.getSelectedTmTextUnitId(),
        incident.getResolvedLocaleId(),
        incident.getSelectedSource(),
        incident.getSelectedSourceComment(),
        incident.getSelectedTmTextUnitVariantId(),
        incident.getSelectedTarget(),
        incident.getSelectedTranslationStatus(),
        incident.getSelectedIncludedInLocalizedFile());
  }
}
