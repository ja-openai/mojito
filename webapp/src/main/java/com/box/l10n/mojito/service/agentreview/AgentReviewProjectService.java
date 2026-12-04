package com.box.l10n.mojito.service.agentreview;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TranslationIncident;
import com.box.l10n.mojito.entity.TranslationIncidentResolution;
import com.box.l10n.mojito.entity.TranslationIncidentStatus;
import com.box.l10n.mojito.entity.agentreview.*;
import com.box.l10n.mojito.entity.review.ReviewProject;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnit;
import com.box.l10n.mojito.service.badtranslation.TranslationIncidentRepository;
import com.box.l10n.mojito.service.review.ReviewProjectRepository;
import com.box.l10n.mojito.service.review.ReviewProjectService;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.utils.UniqueConstraintViolation;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.ZonedDateTime;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Typed incidents route committed review groups into ordinary, immutable-membership projects. */
@Service
public class AgentReviewProjectService {
  private static final Logger logger = LoggerFactory.getLogger(AgentReviewProjectService.class);
  private final AgentReviewService agentReviewService;
  private final AgentReviewRunRepository agentReviewRunRepository;
  private final AgentReviewProposalRepository agentReviewProposalRepository;
  private final AgentReviewStateService agentReviewStateService;
  private final com.box.l10n.mojito.service.badtranslation.TranslationIncidentIntakeService
      translationIncidentIntakeService;
  private final com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository
      tmTextUnitCurrentVariantRepository;
  private final TranslationIncidentRepository translationIncidentRepository;
  private final TMTextUnitRepository tmTextUnitRepository;
  private final ReviewProjectService reviewProjectService;
  private final ReviewProjectRepository reviewProjectRepository;
  private final UserService userService;
  private final TransactionTemplate transactionTemplate;
  private final String automaticReviewType;
  @PersistenceContext private EntityManager entityManager;

  public AgentReviewProjectService(
      AgentReviewService agentReviewService,
      AgentReviewRunRepository agentReviewRunRepository,
      AgentReviewProposalRepository agentReviewProposalRepository,
      AgentReviewStateService agentReviewStateService,
      com.box.l10n.mojito.service.badtranslation.TranslationIncidentIntakeService
          translationIncidentIntakeService,
      com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository
          tmTextUnitCurrentVariantRepository,
      TranslationIncidentRepository translationIncidentRepository,
      TMTextUnitRepository tmTextUnitRepository,
      ReviewProjectService reviewProjectService,
      ReviewProjectRepository reviewProjectRepository,
      UserService userService,
      PlatformTransactionManager transactionManager,
      @Value("${l10n.agent-review.automatic-review-type:TRANSLATION_QUALITY}")
          String automaticReviewType) {
    this.agentReviewService = agentReviewService;
    this.agentReviewRunRepository = agentReviewRunRepository;
    this.agentReviewProposalRepository = agentReviewProposalRepository;
    this.agentReviewStateService = agentReviewStateService;
    this.translationIncidentIntakeService = translationIncidentIntakeService;
    this.tmTextUnitCurrentVariantRepository = tmTextUnitCurrentVariantRepository;
    this.translationIncidentRepository = translationIncidentRepository;
    this.tmTextUnitRepository = tmTextUnitRepository;
    this.reviewProjectService = reviewProjectService;
    this.reviewProjectRepository = reviewProjectRepository;
    this.userService = userService;
    this.automaticReviewType = automaticReviewType;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
    transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  public record RouteResult(
      long runId,
      List<Long> projectIds,
      int proposalCount,
      int skippedCount,
      List<String> errors) {}

  private record RoutingGroup(Long repositoryId, Long localeId, String groupKey) {}

  /** Kept outside the checkpoint transaction: routing failure must not erase durable progress. */
  public RouteResult routeRun(long runId) {
    agentReviewService.getRun(
        runId); // Authorize before any recovery handler; denial is never a routing result.
    try {
      return routeWithIncidentRetry(runId);
    } catch (AccessDeniedException | IllegalArgumentException exception) {
      throw exception;
    } catch (ResponseStatusException exception) {
      if (exception.getStatusCode().is4xxClientError()) throw exception;
      return routingFailure(runId, exception);
    } catch (RuntimeException exception) {
      return routingFailure(runId, exception);
    }
  }

  private RouteResult routeWithIncidentRetry(long runId) {
    try {
      return transactionTemplate.execute(status -> routeLockedRun(runId));
    } catch (RuntimeException failure) {
      if (!UniqueConstraintViolation.matches(
          failure, TranslationIncident.ACTIVE_INTAKE_CONSTRAINT)) {
        throw failure;
      }
      return transactionTemplate.execute(status -> routeLockedRun(runId));
    }
  }

  private RouteResult routingFailure(long runId, RuntimeException exception) {
    logger.error("Automatic agent review project routing failed for run {}", runId, exception);
    return new RouteResult(
        runId,
        List.of(),
        0,
        0,
        List.of("Project creation failed. Review progress is saved; retry routing."));
  }

  private RouteResult routeLockedRun(long runId) {
    AgentReviewRun run =
        agentReviewRunRepository
            .findForUpdateById(runId)
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Review run not found"));
    AgentReviewContracts.RunView view = agentReviewService.getRun(runId);
    if ((!Objects.equals(automaticReviewType, run.getReviewType())
            && run.getRoutingPolicy() != RoutingPolicy.QUEUED)
        || run.getStatus() == RunStatus.CANCELLED) {
      return new RouteResult(runId, projectIds(runId), 0, 0, List.of());
    }
    List<String> completedGroups =
        view.checkpoint().groups().entrySet().stream()
            .filter(
                entry -> entry.getValue().status() == AgentReviewContracts.GroupStatus.COMPLETED)
            .map(Map.Entry::getKey)
            .toList();
    if (completedGroups.isEmpty())
      return new RouteResult(runId, projectIds(runId), 0, 0, List.of());
    boolean queued = run.getRoutingPolicy() == RoutingPolicy.QUEUED;
    // Hold the run before selecting candidates, then parent strings before proposals. Delivered
    // queued findings remain OPEN for batching but need no repeat delivery on lease renewal.
    List<Long> textUnitIds =
        agentReviewProposalRepository.findRoutingTextUnitIds(runId, completedGroups, queued);
    if (textUnitIds.isEmpty()) return new RouteResult(runId, projectIds(runId), 0, 0, List.of());
    textUnitIds.forEach(
        id ->
            entityManager.find(
                TMTextUnit.class, id, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE));
    List<AgentReviewProposal> ready =
        agentReviewProposalRepository.findRoutingForUpdate(
            runId, completedGroups, queued, textUnitIds);
    Map<RoutingGroup, List<AgentReviewProposal>> groups = new LinkedHashMap<>();
    List<String> errors = new ArrayList<>();
    int skipped = 0;
    for (AgentReviewProposal proposal : ready) {
      // SQL collations can equate distinct manifest keys, including trailing spaces. The exact
      // checkpoint remains authoritative; the query above is only a candidate prefilter.
      var checkpoint = view.checkpoint().groups().get(proposal.getGroupKey());
      if (checkpoint == null || checkpoint.status() != AgentReviewContracts.GroupStatus.COMPLETED)
        continue;
      TMTextUnit unit = entityManager.find(TMTextUnit.class, proposal.getTmTextUnitId());
      entityManager.refresh(unit, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
      var currentRow =
          tmTextUnitCurrentVariantRepository.findForUpdateByLocaleIdAndTmTextUnitId(
              proposal.getLocaleId(), proposal.getTmTextUnitId());
      if (currentRow != null)
        entityManager.refresh(currentRow, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
      var current = currentRow == null ? null : currentRow.getTmTextUnitVariant();
      if (current != null)
        entityManager.refresh(current, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
      String currentState =
          AgentReviewStateFingerprint.of(
              unit.getId(),
              proposal.getLocaleId(),
              unit.getContent(),
              unit.getComment(),
              current == null ? null : current.getId(),
              current == null ? null : current.getContent(),
              current == null || current.getStatus() == null ? null : current.getStatus().name(),
              current == null ? null : current.isIncludedInLocalizedFile());
      // Check the locked current snapshot before creating or reusing any incident. A stale
      // proposal remains durable for reassessment without creating new review work.
      String reportedState =
          AgentReviewStateFingerprint.of(
              proposal.getTmTextUnitId(),
              proposal.getLocaleId(),
              proposal.getSource(),
              proposal.getSourceComment(),
              proposal.getBaselineVariantId(),
              proposal.getBaselineTarget(),
              proposal.getBaselineStatus(),
              proposal.getBaselineIncludedInLocalizedFile());
      if (!Objects.equals(reportedState, currentState)) {
        skipped++;
        errors.add(
            "Finding " + proposal.getFindingId() + ": current string changed since the finding.");
        continue;
      }
      if (proposal.getRespondsToFeedbackId() == null
          && agentReviewStateService.isReviewed(
              run.getTeamId(), run.getReviewType(), currentState)) {
        skipped++;
        errors.add(
            "Finding "
                + proposal.getFindingId()
                + ": current translation was already reviewed; use Review again.");
        continue;
      }
      Optional<TranslationIncident> existingIncident =
          translationIncidentRepository.findForUpdateByReviewFindingId(proposal.getFindingId());
      if (existingIncident.isPresent()
          && existingIncident.get().getStatus() == TranslationIncidentStatus.CLOSED) {
        skipped++;
        errors.add(
            "Finding "
                + proposal.getFindingId()
                + ": its incident is closed. Reopen the incident explicitly before routing.");
        continue;
      }
      TranslationIncident incident =
          existingIncident.orElseGet(() -> createIncident(run, proposal));
      proposal.setIncidentId(incident.getId());
      if (run.getRoutingPolicy() == RoutingPolicy.QUEUED) {
        // Findings become visible in the incident queue without preempting manual/cron batching.
        continue;
      }
      groups
          .computeIfAbsent(
              new RoutingGroup(
                  proposal.getRepositoryId(), proposal.getLocaleId(), proposal.getGroupKey()),
              key -> new ArrayList<>())
          .add(proposal);
    }
    int routed = 0;
    for (Map.Entry<RoutingGroup, List<AgentReviewProposal>> group : groups.entrySet()) {
      // Multiple issue reports for one string remain independent, but a project row has one target.
      // Route one proposal per string in each wave rather than overwrite an alternative proposal.
      List<AgentReviewProposal> remaining = new ArrayList<>(group.getValue());
      while (!remaining.isEmpty()) {
        Set<Long> seen = new HashSet<>();
        List<AgentReviewProposal> wave = new ArrayList<>();
        for (Iterator<AgentReviewProposal> iterator = remaining.iterator(); iterator.hasNext(); ) {
          AgentReviewProposal proposal = iterator.next();
          if (seen.add(proposal.getTmTextUnitId())) {
            wave.add(proposal);
            iterator.remove();
          }
        }
        List<Long> created =
            reviewProjectService.createAgentReviewProjects(
                runId,
                group.getKey().localeId(),
                "Translation review · Run " + runId + " · " + group.getKey().groupKey(),
                run.getTeamId(),
                ZonedDateTime.now().plusDays(run.getDueDateOffsetDays()),
                run.getMaxWordCountPerProject(),
                run.getAssignTranslator(),
                wave.stream()
                    .map(
                        proposal ->
                            new ReviewProjectService.AgentReviewCandidate(
                                proposal.getTmTextUnitId(),
                                proposal.getBaselineVariantId(),
                                proposal.getSource()))
                    .toList());
        List<ReviewProjectTextUnit> rows =
            entityManager
                .createQuery(
                    "select r from ReviewProjectTextUnit r join fetch r.reviewProject where"
                        + " r.reviewProject.id in :ids",
                    ReviewProjectTextUnit.class)
                .setParameter("ids", created)
                .getResultList();
        Map<Long, ReviewProjectTextUnit> rowsByString = new HashMap<>();
        for (ReviewProjectTextUnit row : rows) rowsByString.put(row.getTmTextUnit().getId(), row);
        for (AgentReviewProposal proposal : wave) {
          ReviewProjectTextUnit row = rowsByString.get(proposal.getTmTextUnitId());
          if (row == null)
            throw new IllegalStateException("Created project omitted a reviewed string");
          TranslationIncident incident =
              translationIncidentRepository
                  .findByReviewFindingId(proposal.getFindingId())
                  .orElseGet(() -> createIncident(run, proposal));
          incident.setResolutionReviewProjectId(row.getReviewProject().getId());
          agentReviewService.linkProposal(
              proposal.getId(), incident.getId(), row.getReviewProject().getId(), row.getId());
          routed++;
        }
      }
    }
    return new RouteResult(runId, projectIds(runId), routed, skipped, errors);
  }

  private TranslationIncident createIncident(AgentReviewRun run, AgentReviewProposal proposal) {
    TMTextUnit unit =
        tmTextUnitRepository
            .findById(proposal.getTmTextUnitId())
            .orElseThrow(() -> new IllegalStateException("Reviewed string no longer exists"));
    Locale locale = entityManager.find(Locale.class, proposal.getLocaleId());
    TranslationIncident incident = new TranslationIncident();
    incident.setStatus(TranslationIncidentStatus.OPEN);
    incident.setResolution(TranslationIncidentResolution.PENDING_REVIEW);
    incident.setReviewType(run.getReviewType());
    incident.setReviewTeamId(run.getTeamId());
    incident.setIntakeFingerprint(proposal.getIntakeFingerprint());
    incident.setReviewRunId(run.getId());
    incident.setReviewFindingId(proposal.getFindingId());
    incident.setLookupResolutionStatus("UNIQUE_MATCH");
    incident.setLocaleResolutionStrategy("EXACT");
    incident.setLocaleUsedFallback(false);
    incident.setRepositoryName(unit.getAsset().getRepository().getName());
    incident.setStringId(unit.getName());
    incident.setObservedLocale(locale.getBcp47Tag());
    incident.setResolvedLocale(locale.getBcp47Tag());
    incident.setResolvedLocaleId(locale.getId());
    incident.setReason(proposal.getRationale());
    incident.setSourceReference("agent-review:" + run.getId() + "/" + proposal.getFindingId());
    incident.setLookupCandidateCount(1);
    incident.setSelectedTmTextUnitId(unit.getId());
    incident.setSelectedTmTextUnitVariantId(proposal.getBaselineVariantId());
    incident.setSelectedSource(proposal.getSource());
    incident.setSelectedSourceComment(proposal.getSourceComment());
    incident.setSelectedTarget(proposal.getBaselineTarget());
    incident.setSelectedTranslationStatus(proposal.getBaselineStatus());
    incident.setSelectedIncludedInLocalizedFile(proposal.getBaselineIncludedInLocalizedFile());
    incident.setSelectedAssetPath(unit.getAsset().getPath());
    incident.setSelectedCanReject(false);
    TranslationIncident saved = translationIncidentIntakeService.saveOrReuse(incident);
    if (saved.getReviewFindingId() == null) {
      saved.setReviewRunId(run.getId());
      saved.setReviewFindingId(proposal.getFindingId());
    } else if (!Objects.equals(saved.getReviewFindingId(), proposal.getFindingId())) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "This concern already belongs to a pending finding; reuse that finding");
    }
    return saved;
  }

  private List<Long> projectIds(long runId) {
    return entityManager
        .createQuery(
            "select p.id from ReviewProject p where p.agentReviewRunId = :runId order by p.id",
            Long.class)
        .setParameter("runId", runId)
        .getResultList();
  }

  public record FeedbackView(
      Long id,
      Long proposalId,
      int proposalRevision,
      String actorType,
      String actorIdentity,
      String action,
      String originalAssessment,
      String suggestionAssessment,
      String explanation,
      String evidenceJson,
      String finalTarget,
      ZonedDateTime createdDate,
      Long respondsToFeedbackId,
      Long responseProposalId) {}

  @Transactional(readOnly = true)
  public List<FeedbackView> history(long projectId, long proposalId) {
    return history(projectId, proposalId, 0, 200);
  }

  @Transactional(readOnly = true)
  public List<FeedbackView> history(long projectId, long proposalId, long afterId, int limit) {
    if (afterId < 0 || limit < 1 || limit > 200) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "afterId must be nonnegative and limit between 1 and 200");
    }
    ReviewProject project =
        reviewProjectRepository
            .findById(projectId)
            .orElseThrow(
                () ->
                    new ResponseStatusException(HttpStatus.NOT_FOUND, "Review project not found"));
    reviewProjectService.assertCurrentUserCanReadProject(project);
    AgentReviewProposal proposal =
        agentReviewProposalRepository
            .findById(proposalId)
            .filter(p -> Objects.equals(p.getReviewProjectId(), projectId))
            .orElseThrow(
                () ->
                    new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Proposal not found in project"));
    boolean canViewEvidence = userService.isCurrentUserAdmin();
    List<Object[]> rows =
        entityManager
            .createQuery(
                "select f, p.proposalRevision from AgentReviewFeedback f, AgentReviewProposal p"
                    + " where f.proposalId = p.id and p.findingId = :findingId and f.id > :afterId"
                    + " order by f.id",
                Object[].class)
            .setParameter("findingId", proposal.getFindingId())
            .setParameter("afterId", afterId)
            .setMaxResults(limit)
            .getResultList();
    return rows.stream()
        .map(
            row -> {
              AgentReviewFeedback f = (AgentReviewFeedback) row[0];
              return new FeedbackView(
                  f.getId(),
                  f.getProposalId(),
                  (Integer) row[1],
                  f.getActorType().name(),
                  f.getActorIdentity(),
                  f.getAction().name(),
                  f.getOriginalAssessment() == null ? null : f.getOriginalAssessment().name(),
                  f.getSuggestionAssessment() == null ? null : f.getSuggestionAssessment().name(),
                  f.getExplanation(),
                  canViewEvidence ? f.getEvidenceJson() : null,
                  f.getFinalTarget(),
                  f.getCreatedDate(),
                  f.getRespondsToFeedbackId(),
                  f.getResponseProposalId());
            })
        .toList();
  }
}
