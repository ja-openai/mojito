package com.box.l10n.mojito.service.badtranslation;

import com.box.l10n.mojito.entity.TranslationIncident;
import com.box.l10n.mojito.service.agentreview.AgentReviewStateFingerprint;
import com.box.l10n.mojito.service.agentreview.AgentReviewStateService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import jakarta.persistence.EntityManager;
import java.time.ZonedDateTime;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Shared incident identity for REST/MCP reports and routed agent findings. */
@Service
public class TranslationIncidentIntakeService {
  private final TranslationIncidentRepository translationIncidentRepository;
  private final AgentReviewStateService agentReviewStateService;
  private final TMTextUnitRepository tmTextUnitRepository;
  private final EntityManager entityManager;

  public TranslationIncidentIntakeService(
      TranslationIncidentRepository translationIncidentRepository,
      AgentReviewStateService agentReviewStateService,
      TMTextUnitRepository tmTextUnitRepository,
      EntityManager entityManager) {
    this.translationIncidentRepository = translationIncidentRepository;
    this.agentReviewStateService = agentReviewStateService;
    this.tmTextUnitRepository = tmTextUnitRepository;
    this.entityManager = entityManager;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public TranslationIncident create(TranslationIncident incident, String concernKey) {
    if (incident.getReviewTeamId() != null
        && entityManager.find(com.box.l10n.mojito.entity.Team.class, incident.getReviewTeamId())
            == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A valid teamId is required");
    }
    if (incident.getSelectedTmTextUnitId() != null) {
      var snapshot =
          tmTextUnitRepository
              .findCurrentTranslationSnapshot(
                  incident.getSelectedTmTextUnitId(), incident.getResolvedLocaleId())
              .orElseThrow(
                  () ->
                      new ResponseStatusException(
                          HttpStatus.CONFLICT, "Reported string no longer exists"));
      // The lookup snapshot also contains reject/audit context. Do not silently mix it with a new
      // target.
      if (!Objects.equals(snapshot.source(), incident.getSelectedSource())
          || !Objects.equals(snapshot.variantId(), incident.getSelectedTmTextUnitVariantId())
          || (snapshot.variantId() != null
              && (!Objects.equals(snapshot.target(), incident.getSelectedTarget())
                  || !Objects.equals(
                      snapshot.status() == null ? null : snapshot.status().name(),
                      incident.getSelectedTranslationStatus())
                  || !Objects.equals(
                      snapshot.includedInLocalizedFile(),
                      incident.getSelectedIncludedInLocalizedFile())))) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "Translation changed during lookup; retry this report");
      }
      incident.setSelectedSourceComment(snapshot.sourceComment());
      if (snapshot.variantId() == null) {
        incident.setSelectedTarget(null);
        incident.setSelectedTranslationStatus(null);
        incident.setSelectedIncludedInLocalizedFile(null);
      }
      incident.setSelectedTmTextUnitCurrentVariantId(snapshot.currentVariantId());
      String state = state(incident);
      incident.setIntakeFingerprint(
          AgentReviewStateFingerprint.finding(
              incident.getReviewTeamId(),
              incident.getReviewType(),
              state,
              concernKey,
              incident.getReason()));
      TranslationIncident saved = saveOrReuse(incident);
      // A concurrent review can close the active incident and release its unique key. Read its
      // receipt after claiming the key so that any replacement insert rolls back with the conflict.
      if (agentReviewStateService.isReviewed(
          incident.getReviewTeamId(), incident.getReviewType(), state)) {
        throw new ResponseStatusException(
            HttpStatus.CONFLICT,
            "This exact translation has already been reviewed by this team. Use Review again for an"
                + " explicit new round.");
      }
      return saved;
    }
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
    return saveOrReuse(incident);
  }

  private TranslationIncident findLegacyPending(TranslationIncident incoming) {
    for (TranslationIncident candidate :
        translationIncidentRepository.findRecentOpenForString(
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
        translationIncidentRepository.keyLegacyOpenIncident(
            candidate.getId(), candidate.getVersion(), key, ZonedDateTime.now());
        entityManager.refresh(candidate);
        if (key.equals(candidate.getActiveIntakeFingerprint())) return candidate;
        throw new ResponseStatusException(
            HttpStatus.CONFLICT, "Incident changed during lookup; retry this report");
      }
    }
    return null;
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public TranslationIncident saveOrReuse(TranslationIncident incident) {
    if (incident.getActiveIntakeFingerprint() != null) {
      TranslationIncident existing =
          translationIncidentRepository
              .findByActiveIntakeFingerprint(incident.getActiveIntakeFingerprint())
              .orElse(null);
      if (existing != null) return existing;
      if (incident.getSelectedTmTextUnitId() != null) {
        TranslationIncident legacy = findLegacyPending(incident);
        if (legacy != null) return legacy;
      }
    }
    return translationIncidentRepository.save(incident);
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
