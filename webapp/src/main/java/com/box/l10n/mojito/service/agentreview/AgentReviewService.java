package com.box.l10n.mojito.service.agentreview;

import static com.box.l10n.mojito.service.agentreview.AgentReviewContracts.*;

import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.agentreview.*;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.NormalizationUtils;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.team.TeamRepository;
import com.box.l10n.mojito.service.team.TeamService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * Durable, resumable agent work. This service never writes translations or human approval.
 *
 * <p>Writes use READ_COMMITTED because database-backed artifacts commit in a separate transaction.
 * A repeatable-read snapshot can hide a newly published artifact or a concurrent idempotent create.
 * Explicit row locks, lease generations, and expected versions serialize review state changes.
 */
@Service
public class AgentReviewService {
  private static final Logger logger = LoggerFactory.getLogger(AgentReviewService.class);
  private final AgentReviewRunRepository agentReviewRunRepository;
  private final AgentReviewProposalRepository agentReviewProposalRepository;
  private final AgentReviewFeedbackRepository agentReviewFeedbackRepository;
  private final AgentReviewStateService agentReviewStateService;
  private final RepositoryRepository repositoryRepository;
  private final RepositoryLocaleRepository repositoryLocaleRepository;
  private final TMTextUnitRepository tmTextUnitRepository;
  private final TMTextUnitVariantRepository tmTextUnitVariantRepository;
  private final TeamRepository teamRepository;
  private final TeamService teamService;
  private final UserService userService;
  private final AgentReviewArtifactStore agentReviewArtifactStore;
  private final ObjectMapper objectMapper;
  private final EntityManager entityManager;
  private final TransactionTemplate transactionTemplate;
  private Clock clock = Clock.systemUTC();

  @Autowired
  public AgentReviewService(
      AgentReviewRunRepository agentReviewRunRepository,
      AgentReviewProposalRepository agentReviewProposalRepository,
      AgentReviewFeedbackRepository agentReviewFeedbackRepository,
      AgentReviewStateService agentReviewStateService,
      RepositoryRepository repositoryRepository,
      RepositoryLocaleRepository repositoryLocaleRepository,
      TMTextUnitRepository tmTextUnitRepository,
      TMTextUnitVariantRepository tmTextUnitVariantRepository,
      TeamRepository teamRepository,
      TeamService teamService,
      UserService userService,
      AgentReviewArtifactStore agentReviewArtifactStore,
      ObjectMapper objectMapper,
      EntityManager entityManager,
      PlatformTransactionManager transactionManager) {
    this.agentReviewRunRepository = agentReviewRunRepository;
    this.agentReviewProposalRepository = agentReviewProposalRepository;
    this.agentReviewFeedbackRepository = agentReviewFeedbackRepository;
    this.agentReviewStateService = agentReviewStateService;
    this.repositoryRepository = repositoryRepository;
    this.repositoryLocaleRepository = repositoryLocaleRepository;
    this.tmTextUnitRepository = tmTextUnitRepository;
    this.tmTextUnitVariantRepository = tmTextUnitVariantRepository;
    this.teamRepository = teamRepository;
    this.teamService = teamService;
    this.userService = userService;
    this.agentReviewArtifactStore = agentReviewArtifactStore;
    this.objectMapper = objectMapper;
    this.entityManager = entityManager;
    this.transactionTemplate = new TransactionTemplate(transactionManager);
    this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public RunView createRun(CreateRunRequest request) {
    requireManager();
    require(request != null, "Run request is required");
    text(request.requestKey(), "requestKey", 128, true);
    text(request.reviewType(), "reviewType", 64, true);
    require(
        request.reviewType().matches("[A-Z][A-Z0-9_]*"),
        "reviewType must be an uppercase identifier");
    text(request.methodVersion(), "methodVersion", 128, true);
    text(request.configurationVersion(), "configurationVersion", 128, true);
    require(
        request.teamId() != null && teamRepository.existsById(request.teamId()),
        "A valid teamId is required");
    teamService.assertCurrentUserCanAccessTeam(request.teamId());
    int dueDays = request.dueDateOffsetDays() == null ? 7 : request.dueDateOffsetDays();
    int maxWords =
        request.maxWordCountPerProject() == null ? 1500 : request.maxWordCountPerProject();
    require(dueDays >= 1 && dueDays <= 365, "dueDateOffsetDays must be between 1 and 365");
    require(
        maxWords >= 1 && maxWords <= 100000, "maxWordCountPerProject must be between 1 and 100000");
    jsonText(request.inputManifestJson(), "inputManifestJson", MAX_ARTIFACT_BYTES, true);
    var createRequestJson = objectMapper.valueToTree(request);
    if (request.routingPolicy() == null || request.routingPolicy() == RoutingPolicy.IMMEDIATE) {
      ((com.fasterxml.jackson.databind.node.ObjectNode) createRequestJson).remove("routingPolicy");
    }
    String fingerprint = fingerprint(createRequestJson);
    Long userId = teamService.getCurrentUserIdOrThrow();
    // Serialize creation for the actor so concurrent retries cannot both publish runs/artifacts.
    entityManager.find(User.class, userId, LockModeType.PESSIMISTIC_WRITE);
    AgentReviewRun existing =
        agentReviewRunRepository
            .findByRequestedByUserIdAndRequestKey(userId, request.requestKey())
            .orElse(null);
    if (existing != null) {
      authorize(existing);
      sameFingerprint(existing.getRequestFingerprint(), fingerprint);
      return view(existing);
    }
    // A persisted run retains its frozen scope even if those live strings are later removed.
    // Only new runs need to establish that their initial scope still exists.
    validateGroups(request.groups());
    AgentReviewRun run = new AgentReviewRun();
    run.setRequestKey(request.requestKey());
    run.setRequestFingerprint(fingerprint);
    run.setInputFingerprint(
        fingerprint(new RunManifest(request.groups(), request.inputManifestJson())));
    run.setRequestedByUserId(userId);
    run.setReviewType(request.reviewType());
    run.setTeamId(request.teamId());
    run.setRepositoryIdsJson(
        json(request.groups().stream().map(Group::repositoryId).distinct().sorted().toList()));
    run.setLocaleIdsJson(
        json(request.groups().stream().map(Group::localeId).distinct().sorted().toList()));
    run.setMethodVersion(request.methodVersion());
    run.setConfigurationVersion(request.configurationVersion());
    run.setStatus(RunStatus.RUNNING);
    run.setPlannedGroupCount(request.groups().size());
    run.setDueDateOffsetDays(dueDays);
    run.setMaxWordCountPerProject(maxWords);
    run.setAssignTranslator(request.assignTranslator() == null || request.assignTranslator());
    run.setRoutingPolicy(
        request.routingPolicy() == null ? RoutingPolicy.IMMEDIATE : request.routingPolicy());
    // Save a non-null temporary hash to allocate the id; rollback leaves no readable half-run.
    run.setManifestSha256("pending");
    agentReviewRunRepository.saveAndFlush(run);
    run.setManifestSha256(
        putJson(run.getId(), new RunManifest(request.groups(), request.inputManifestJson())));
    return view(run);
  }

  @Transactional(readOnly = true)
  public RunView getRun(long runId) {
    return view(readRun(runId));
  }

  @Transactional(readOnly = true)
  public List<RunSummary> listRuns(Long teamId, int limit) {
    return listRunsPage(teamId, limit, null).runs();
  }

  @Transactional(readOnly = true)
  public RunPage listRunsPage(Long teamId, int limit, Long beforeId) {
    requireManager();
    require(teamId != null, "teamId is required");
    teamService.assertCurrentUserCanAccessTeam(teamId);
    page(0, limit);
    require(beforeId == null || beforeId > 0, "beforeId must be positive");
    List<AgentReviewRun> scanned =
        agentReviewRunRepository.findByTeamIdAndIdLessThanOrderByIdDesc(
            teamId, beforeId == null ? Long.MAX_VALUE : beforeId, PageRequest.of(0, limit));
    // Advance over the bounded raw page even when every row is outside the manager's locale scope.
    // The caller can then discover older accessible runs without an unbounded server-side scan.
    Long nextBeforeId = scanned.size() == limit ? scanned.getLast().getId() : null;
    return new RunPage(
        scanned.stream().filter(this::canAccess).map(this::summary).toList(), nextBeforeId);
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public RunView claimRun(long runId, ClaimRequest request) {
    AgentReviewRun run = lockedRun(runId);
    require(
        request != null && request.expectedGeneration() != null, "expectedGeneration is required");
    text(request.owner(), "owner", 128, true);
    require(run.getStatus() == RunStatus.RUNNING, "Only running runs can be claimed");
    if (request.expectedGeneration() != run.getClaimGeneration())
      conflict("Claim generation changed; inspect the run before takeover");
    int seconds = request.leaseSeconds() == null ? 300 : request.leaseSeconds();
    require(seconds >= 30 && seconds <= 1800, "leaseSeconds must be between 30 and 1800");
    Long userId = teamService.getCurrentUserIdOrThrow();
    boolean active = run.getLeaseExpiresAt() != null && run.getLeaseExpiresAt().isAfter(now());
    boolean sameOwner =
        Objects.equals(run.getClaimOwner(), request.owner())
            && Objects.equals(run.getClaimedByUserId(), userId);
    if (active && !sameOwner) conflict("Run has an active coordinator lease");
    if (!active) run.setClaimGeneration(run.getClaimGeneration() + 1);
    run.setClaimOwner(request.owner());
    run.setClaimedByUserId(userId);
    run.setLeaseExpiresAt(now().plusSeconds(seconds));
    return view(run);
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Artifact uploadArtifact(long runId, ArtifactRequest request) {
    AgentReviewRun run = lockedRun(runId);
    require(request != null, "Artifact request is required");
    assertClaim(run, request.claim());
    text(request.contentType(), "contentType", 128, true);
    require(
        request.contentBase64() != null
            && request.contentBase64().length() <= ((MAX_ARTIFACT_BYTES + 2) / 3) * 4,
        "Artifact exceeds the size limit");
    byte[] bytes;
    try {
      bytes = Base64.getDecoder().decode(request.contentBase64());
    } catch (IllegalArgumentException e) {
      throw bad("contentBase64 must be valid base64");
    }
    require(bytes.length <= MAX_ARTIFACT_BYTES, "Artifact exceeds the size limit");
    return agentReviewArtifactStore.put(runId, request.contentType(), bytes);
  }

  @Transactional(readOnly = true)
  public Artifact readArtifact(long runId, String sha256) {
    readRun(runId);
    return agentReviewArtifactStore.read(runId, sha256);
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public RunView checkpoint(long runId, CheckpointRequest request) {
    AgentReviewRun run = lockedRun(runId);
    require(request != null, "Checkpoint request is required");
    assertClaim(run, request.claim());
    String fingerprint = fingerprintWithoutClaim(request);
    if (Objects.equals(run.getCheckpointRequestFingerprint(), fingerprint)) return view(run);
    if (run.getRevision() != request.expectedRevision())
      conflict("Run checkpoint revision changed");
    Group group = group(run, request.groupKey(), agentReviewArtifactStore.reader());
    require(request.status() != null, "Checkpoint status is required");
    require(
        request.reviewedItemCount() >= 0
            && request.reviewedItemCount() <= group.tmTextUnitIds().size(),
        "reviewedItemCount must fit the group scope");
    if (request.status() == GroupStatus.COMPLETED) {
      require(
          request.reviewedItemCount() == group.tmTextUnitIds().size(),
          "Completed groups must account for every scoped string");
    }
    text(request.note(), "note", MAX_EVIDENCE_LENGTH, false);
    if (request.status() == GroupStatus.FAILED || request.status() == GroupStatus.MISSING_INPUT)
      text(request.note(), "failure or missing-input note", MAX_EVIDENCE_LENGTH, true);
    // Read verifies that the immutable artifact has been durably written in this run namespace.
    agentReviewArtifactStore.read(runId, request.artifactSha256());
    Map<String, GroupCheckpoint> groups = new LinkedHashMap<>(checkpointOf(run).groups());
    GroupCheckpoint previous = groups.get(request.groupKey());
    if (previous != null && previous.status() == GroupStatus.COMPLETED)
      conflict("Completed group is immutable; start a new run to review changed inputs");
    groups.put(
        request.groupKey(),
        new GroupCheckpoint(
            request.status(),
            request.reviewedItemCount(),
            request.artifactSha256(),
            request.note()));
    run.setCheckpointSha256(putJson(runId, new Checkpoint(groups)));
    run.setCheckpointRequestFingerprint(fingerprint);
    run.setRevision(run.getRevision() + 1);
    run.setCompletedGroupCount(
        (int) groups.values().stream().filter(g -> g.status() == GroupStatus.COMPLETED).count());
    run.setFailedGroupCount(
        (int)
            groups.values().stream()
                .filter(
                    g ->
                        g.status() == GroupStatus.FAILED || g.status() == GroupStatus.MISSING_INPUT)
                .count());
    run.setReviewedItemCount(
        groups.values().stream().mapToInt(GroupCheckpoint::reviewedItemCount).sum());
    return view(run);
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public RunView finishRun(long runId, FinishRequest request) {
    AgentReviewRun run = lockedRun(runId);
    require(request != null, "Finish request is required");
    // A retried successful completion remains readable after its lease is released.
    if (run.getStatus() != RunStatus.RUNNING) {
      boolean sameFinish =
          run.getRevision() == request.expectedRevision() + 1
              && (request.cancel()
                  ? run.getStatus() == RunStatus.CANCELLED
                  : run.getStatus() != RunStatus.CANCELLED);
      if (!sameFinish) conflict("Run already finished differently");
      return view(run);
    }
    assertClaim(run, request.claim());
    if (run.getRevision() != request.expectedRevision())
      conflict("Run checkpoint revision changed");
    if (!request.cancel()) {
      Checkpoint checkpoint = checkpointOf(run);
      require(
          checkpoint.groups().size() == run.getPlannedGroupCount()
              && checkpoint.groups().values().stream()
                  .noneMatch(g -> g.status() == GroupStatus.IN_PROGRESS),
          "Every group needs a completed, failed, or missing-input checkpoint before finishing");
    }
    if (request.cancel()) {
      List<AgentReviewProposal> drafts =
          agentReviewProposalRepository.findByRunIdOrderByIdAsc(runId).stream()
              .filter(
                  p ->
                      p.getDisposition() == Disposition.OPEN
                          && p.getReviewProjectTextUnitId() == null)
              .toList();
      drafts.stream()
          .map(AgentReviewProposal::getTmTextUnitId)
          .distinct()
          .sorted()
          .forEach(
              id ->
                  tmTextUnitRepository
                      .findById(id)
                      .ifPresent(
                          unit -> entityManager.refresh(unit, LockModeType.PESSIMISTIC_WRITE)));
      drafts.forEach(AgentReviewProposal::releaseActiveIntakeFingerprint);
    }
    run.setStatus(
        request.cancel()
            ? RunStatus.CANCELLED
            : run.getFailedGroupCount() > 0
                ? RunStatus.COMPLETED_WITH_ERRORS
                : RunStatus.COMPLETED);
    run.setCompletedAt(now());
    run.setLeaseExpiresAt(null);
    run.setRevision(run.getRevision() + 1);
    return view(run);
  }

  /**
   * Each item commits independently; a rejected item cannot roll back earlier successful findings.
   */
  public List<SubmissionResult> submitProposals(long runId, List<SubmitProposalRequest> requests) {
    readRun(runId);
    require(
        requests != null && !requests.isEmpty() && requests.size() <= MAX_BATCH_SIZE,
        "Submit between 1 and " + MAX_BATCH_SIZE + " proposals");
    AgentReviewArtifactStore.Reader reader = agentReviewArtifactStore.reader();
    List<SubmissionResult> result = new ArrayList<>();
    for (int i = 0; i < requests.size(); i++) {
      int index = i;
      SubmitProposalRequest request = requests.get(i);
      try {
        AgentReviewProposal proposal =
            transactionTemplate.execute(status -> persistProposal(runId, request, reader));
        result.add(
            new SubmissionResult(
                index,
                request.submissionKey(),
                proposal.getId(),
                proposal.getFindingId(),
                proposal.getProposalRevision(),
                null,
                null));
      } catch (AccessDeniedException e) {
        throw e;
      } catch (ResponseStatusException e) {
        result.add(
            new SubmissionResult(
                index,
                request == null ? null : request.submissionKey(),
                null,
                null,
                null,
                e.getStatusCode().toString(),
                e.getReason()));
      } catch (RuntimeException e) {
        logger.error("Agent review submission failed for run {} item {}", runId, index, e);
        result.add(
            new SubmissionResult(
                index,
                request == null ? null : request.submissionKey(),
                null,
                null,
                null,
                "INTERNAL_ERROR",
                "Submission failed; retry this item with the same submissionKey"));
      }
    }
    return result;
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public AgentReviewProposal submitProposal(long runId, SubmitProposalRequest request) {
    return persistProposal(runId, request, agentReviewArtifactStore.reader());
  }

  private AgentReviewProposal persistProposal(
      long runId, SubmitProposalRequest request, AgentReviewArtifactStore.Reader reader) {
    AgentReviewRun run = lockedRun(runId);
    require(request != null, "Proposal request is required");
    assertClaim(run, request.claim());
    text(request.submissionKey(), "submissionKey", 128, true);
    String fingerprint = fingerprintWithoutClaim(request);
    AgentReviewProposal existing =
        agentReviewProposalRepository
            .findByRunIdAndSubmissionKey(runId, request.submissionKey())
            .orElse(null);
    if (existing != null) {
      sameFingerprint(existing.getRequestFingerprint(), fingerprint);
      return existing;
    }
    String submissionId = sha256(runId + ":" + request.submissionKey());
    AgentReviewSubmission alias = entityManager.find(AgentReviewSubmission.class, submissionId);
    if (alias != null) {
      sameFingerprint(alias.getRequestFingerprint(), fingerprint);
      return agentReviewProposalRepository
          .findById(alias.getProposalId())
          .orElseThrow(() -> missing("Previously submitted proposal"));
    }
    Group group = group(run, request.groupKey(), reader);
    require(
        group.tmTextUnitIds().contains(request.tmTextUnitId()),
        "String is not in the frozen group scope");
    assertGroupAcceptsNewWork(run, group, reader);
    validateProposal(request, group);
    AgentReviewProposal previous = null;
    AgentReviewFeedback responded = null;
    if (request.previousProposalId() != null) {
      previous =
          agentReviewProposalRepository
              .findForUpdateById(request.previousProposalId())
              .orElseThrow(() -> missing("Previous proposal"));
      int previousRevision = previous.getProposalRevision();
      if (agentReviewProposalRepository
          .findByFindingIdOrderByProposalRevisionAsc(previous.getFindingId())
          .stream()
          .anyMatch(candidate -> candidate.getProposalRevision() > previousRevision)) {
        conflict("A newer review round already exists for this finding");
      }
      AgentReviewRun previousRun = readRun(previous.getRunId());
      assertSameWorkflow(run, previousRun);
      require(
          Objects.equals(previous.getRepositoryId(), group.repositoryId())
              && Objects.equals(previous.getLocaleId(), group.localeId())
              && Objects.equals(previous.getTmTextUnitId(), request.tmTextUnitId()),
          "Proposal revision must retain finding identity");
      boolean unroutedDraft =
          previous.getDisposition() == Disposition.OPEN
              && previous.getReviewProjectTextUnitId() == null
              && request.respondsToFeedbackId() == null;
      if (!unroutedDraft) {
        if (previous.getDisposition() != Disposition.FOLLOW_UP)
          conflict("A reviewed finding requires pending human feedback before revision");
        responded = pendingResponse(request.respondsToFeedbackId(), previous);
      }
    } else {
      require(
          request.respondsToFeedbackId() == null, "Feedback response requires previousProposalId");
      assertNotAlreadyHumanReviewed(run, request, group);
      String intake = intakeFingerprint(run, request, group);
      AgentReviewProposal duplicate =
          agentReviewProposalRepository.findByActiveIntakeFingerprint(intake).orElse(null);
      if (duplicate == null && (request.concernKey() == null || request.concernKey().isBlank())) {
        duplicate = findLegacyPending(run, request, group, intake);
      }
      if (duplicate != null) {
        entityManager.persist(
            new AgentReviewSubmission(submissionId, fingerprint, duplicate.getId()));
        return duplicate;
      }
    }
    AgentReviewProposal proposal = new AgentReviewProposal();
    proposal.setRunId(runId);
    proposal.setSubmissionKey(request.submissionKey());
    proposal.setRequestFingerprint(fingerprint);
    proposal.setFindingId(
        previous == null ? UUID.randomUUID().toString() : previous.getFindingId());
    proposal.setProposalRevision(previous == null ? 1 : previous.getProposalRevision() + 1);
    proposal.setPreviousProposalId(request.previousProposalId());
    proposal.setRespondsToFeedbackId(request.respondsToFeedbackId());
    proposal.setGroupKey(group.key());
    proposal.setRepositoryId(group.repositoryId());
    proposal.setLocaleId(group.localeId());
    proposal.setTmTextUnitId(request.tmTextUnitId());
    proposal.setSource(request.source());
    proposal.setSourceComment(request.sourceComment());
    proposal.setBaselineVariantId(request.baselineVariantId());
    proposal.setBaselineTarget(request.baselineTarget());
    proposal.setBaselineStatus(request.baselineStatus());
    proposal.setBaselineIncludedInLocalizedFile(request.baselineIncludedInLocalizedFile());
    proposal.setProposedTarget(request.proposedTarget());
    proposal.setCategory(request.category());
    proposal.setReadiness(request.readiness());
    proposal.setDisposition(Disposition.OPEN);
    proposal.setIntakeFingerprint(intakeFingerprint(run, request, group));
    proposal.setRationale(request.rationale());
    proposal.setEvidenceJson(request.evidenceJson());
    proposal.setProducerIdentity(request.producerIdentity());
    proposal.setVerifierIdentity(request.verifierIdentity());
    proposal.setVerificationRationale(request.verificationRationale());
    proposal.setIntegrityDiagnostics(request.integrityDiagnostics());
    if (previous != null) {
      advanceFeedbackVersion(previous);
      previous.setDisposition(Disposition.SUPERSEDED);
      // Release the unique active identity before inserting its successor.
      agentReviewProposalRepository.flush();
      proposal.setIncidentId(previous.getIncidentId());
    }
    agentReviewProposalRepository.saveAndFlush(proposal);
    if (previous != null) {
      AgentReviewFeedback response =
          agentFeedback(
              previous,
              "revision:" + proposal.getId(),
              fingerprint,
              FeedbackAction.REVISED_PROPOSAL,
              request.producerIdentity(),
              request.rationale(),
              request.evidenceJson(),
              responded == null ? null : responded.getId());
      response.setResponseProposalId(proposal.getId());
      response.setResponseRunId(runId);
      agentReviewFeedbackRepository.save(response);
    }
    return proposal;
  }

  @Transactional(readOnly = true)
  public List<AgentReviewProposal> listProposals(long runId, long afterId, int limit) {
    readRun(runId);
    page(afterId, limit);
    return agentReviewProposalRepository.findByRunIdAndIdGreaterThanOrderByIdAsc(
        runId, afterId, PageRequest.of(0, limit));
  }

  @Transactional(readOnly = true)
  public List<AgentReviewProposal> proposalHistory(long proposalId, long afterId, int limit) {
    requireManager();
    page(afterId, limit);
    AgentReviewProposal proposal =
        agentReviewProposalRepository.findById(proposalId).orElseThrow(() -> missing("Proposal"));
    readRun(proposal.getRunId());
    List<AgentReviewProposal> history =
        agentReviewProposalRepository.findByFindingIdAndIdGreaterThanOrderByProposalRevisionAsc(
            proposal.getFindingId(), afterId, PageRequest.of(0, limit));
    history.forEach(p -> readRun(p.getRunId()));
    return history;
  }

  @Transactional(readOnly = true)
  public List<AgentReviewFeedback> pendingFeedback(long runId, long afterId, int limit) {
    readRun(runId);
    page(afterId, limit);
    return agentReviewFeedbackRepository.findPendingByRunId(
        runId, afterId, PageRequest.of(0, limit));
  }

  @Transactional(readOnly = true)
  public List<AgentReviewFeedback> feedbackHistory(long proposalId, long afterId, int limit) {
    requireManager();
    page(afterId, limit);
    AgentReviewProposal proposal =
        agentReviewProposalRepository.findById(proposalId).orElseThrow(() -> missing("Proposal"));
    readRun(proposal.getRunId());
    return agentReviewFeedbackRepository.findByProposalIdAndIdGreaterThanOrderByIdAsc(
        proposalId, afterId, PageRequest.of(0, limit));
  }

  @Transactional(isolation = Isolation.READ_COMMITTED)
  public AgentReviewFeedback respondToFeedback(long runId, ResponseRequest request) {
    AgentReviewRun run = lockedRun(runId);
    require(request != null, "Response request is required");
    assertClaim(run, request.claim());
    text(request.requestKey(), "requestKey", 128, true);
    require(request.feedbackId() != null, "feedbackId is required");
    require(
        request.action() == FeedbackAction.CHALLENGE
            || request.action() == FeedbackAction.CONTEXT_REQUEST,
        "Use proposal submission for a revision, or respond with CHALLENGE or CONTEXT_REQUEST");
    text(request.actorIdentity(), "actorIdentity", 255, true);
    text(request.explanation(), "explanation", MAX_EVIDENCE_LENGTH, true);
    jsonText(request.evidenceJson(), "evidenceJson", MAX_EVIDENCE_LENGTH, false);
    AgentReviewFeedback original =
        agentReviewFeedbackRepository
            .findById(request.feedbackId())
            .orElseThrow(() -> missing("Feedback"));
    AgentReviewProposal proposal =
        agentReviewProposalRepository
            .findForUpdateById(original.getProposalId())
            .orElseThrow(() -> missing("Proposal"));
    AgentReviewRun originalRun = readRun(proposal.getRunId());
    assertSameWorkflow(run, originalRun);
    Group responseGroup =
        manifest(run).groups().stream()
            .filter(
                g ->
                    Objects.equals(g.repositoryId(), proposal.getRepositoryId())
                        && Objects.equals(g.localeId(), proposal.getLocaleId())
                        && g.tmTextUnitIds().contains(proposal.getTmTextUnitId()))
            .findFirst()
            .orElseThrow(() -> bad("Feedback is outside this run scope"));
    String fingerprint = fingerprintWithoutClaim(request);
    AgentReviewFeedback existing =
        agentReviewFeedbackRepository
            .findByProposalIdAndActorTypeAndRequestKey(
                proposal.getId(), ActorType.AGENT, request.requestKey())
            .orElse(null);
    if (existing != null) {
      sameFingerprint(existing.getRequestFingerprint(), fingerprint);
      sameActor(existing);
      return existing;
    }
    assertGroupAcceptsNewWork(run, responseGroup, agentReviewArtifactStore.reader());
    pendingResponse(original.getId(), proposal);
    advanceFeedbackVersion(proposal);
    AgentReviewFeedback response =
        agentFeedback(
            proposal,
            request.requestKey(),
            fingerprint,
            request.action(),
            request.actorIdentity(),
            request.explanation(),
            request.evidenceJson(),
            original.getId());
    response.setResponseRunId(runId);
    // A challenge is an auditable reply, never a changed human judgment or a reopened translation.
    return agentReviewFeedbackRepository.save(response);
  }

  /**
   * Called by the project bridge only after its project/assignment access and guarded-save checks.
   */
  @Transactional(propagation = Propagation.MANDATORY, isolation = Isolation.READ_COMMITTED)
  public AgentReviewFeedback appendHumanFeedback(HumanFeedbackRequest request) {
    require(userService.isCurrentUserTranslationRole(), "A translation role is required");
    require(request != null && request.proposalId() != null, "proposalId is required");
    AgentReviewProposal proposal =
        agentReviewProposalRepository
            .findForUpdateById(request.proposalId())
            .orElseThrow(() -> missing("Proposal"));
    if (!userService.isCurrentUserAdmin())
      userService.checkUserCanEditLocale(proposal.getLocaleId());
    text(request.requestKey(), "requestKey", 128, true);
    text(request.explanation(), "explanation", MAX_EVIDENCE_LENGTH, false);
    text(request.finalTarget(), "finalTarget", MAX_TEXT_LENGTH, false);
    text(request.contextFingerprint(), "contextFingerprint", 64, true);
    require(
        request.contextFingerprint().matches("[a-f0-9]{64}"),
        "contextFingerprint must be a SHA-256 hash");
    var requestJson = objectMapper.valueToTree(request);
    ((com.fasterxml.jackson.databind.node.ObjectNode) requestJson)
        .remove("reviewedStateFingerprint");
    String fingerprint = fingerprint(requestJson);
    AgentReviewFeedback existing =
        agentReviewFeedbackRepository
            .findByProposalIdAndActorTypeAndRequestKey(
                proposal.getId(), ActorType.HUMAN, request.requestKey())
            .orElse(null);
    if (existing != null) {
      sameFingerprint(existing.getRequestFingerprint(), fingerprint);
      sameActor(existing);
      return existing;
    }
    if (proposal.getVersion() != request.expectedVersion())
      conflict("Proposal changed; reload before deciding");
    if (proposal.getDisposition() == Disposition.SUPERSEDED
        || proposal.getDisposition() == Disposition.RESOLVED)
      conflict("Proposal is already resolved or superseded");
    require(
        request.action() == FeedbackAction.ACCEPT
            || request.action() == FeedbackAction.EDIT_ACCEPT
            || request.action() == FeedbackAction.KEEP_CURRENT
            || request.action() == FeedbackAction.DEFER
            || request.action() == FeedbackAction.REQUEST_REVISION,
        "A human review action is required");
    boolean applies =
        request.action() == FeedbackAction.ACCEPT || request.action() == FeedbackAction.EDIT_ACCEPT;
    boolean keptWithSavedVariant =
        request.action() == FeedbackAction.KEEP_CURRENT && request.appliedVariantId() != null;
    require(
        request.action() != FeedbackAction.KEEP_CURRENT
            || request.originalAssessment() != OriginalAssessment.BAD,
        "Request another fix when the original translation is wrong");
    // A guarded metadata save retains the translation but may write a new variant. Keep its
    // exact receipt for retries without describing that metadata change as a translation fix.
    require(
        !keptWithSavedVariant
            || (request.finalTarget() != null
                && Objects.equals(
                    NormalizationUtils.normalize(proposal.getBaselineTarget()),
                    request.finalTarget())
                && request.reviewedStateFingerprint() != null
                && request.reviewedStateFingerprint().matches("[a-f0-9]{64}")),
        "A saved keep-current receipt requires the unchanged target and reviewed state");
    require(
        !applies || (request.finalTarget() != null && request.appliedVariantId() != null),
        "Accepted feedback requires the exact applied target and variant");
    require(
        applies || keptWithSavedVariant || request.appliedVariantId() == null,
        "Non-applying decisions must not claim an applied variant");
    boolean followUp =
        request.followUpRequested() || request.action() == FeedbackAction.REQUEST_REVISION;
    require(
        (!applies && !keptWithSavedVariant) || !followUp,
        "Acceptance resolves this proposal; follow-up requires a separate finding");
    advanceFeedbackVersion(proposal);
    AgentReviewFeedback entry = new AgentReviewFeedback();
    entry.setProposalId(proposal.getId());
    entry.setRequestKey(request.requestKey());
    entry.setRequestFingerprint(fingerprint);
    entry.setActorType(ActorType.HUMAN);
    entry.setActorUserId(teamService.getCurrentUserIdOrThrow());
    entry.setActorIdentity(currentUsername());
    entry.setAction(request.action());
    entry.setOriginalAssessment(request.originalAssessment());
    entry.setSuggestionAssessment(request.suggestionAssessment());
    entry.setExplanation(request.explanation());
    entry.setFollowUpRequested(followUp);
    entry.setFinalTarget(request.finalTarget());
    entry.setAppliedVariantId(request.appliedVariantId());
    entry.setReviewedStateFingerprint(request.reviewedStateFingerprint());
    proposal.setDisposition(
        followUp
            ? Disposition.FOLLOW_UP
            : request.action() == FeedbackAction.DEFER ? Disposition.ROUTED : Disposition.RESOLVED);
    return agentReviewFeedbackRepository.save(entry);
  }

  @Transactional(propagation = Propagation.MANDATORY, isolation = Isolation.READ_COMMITTED)
  public void linkProposal(long proposalId, Long incidentId, Long projectId, Long rowId) {
    requireManager();
    AgentReviewProposal proposal =
        agentReviewProposalRepository
            .findForUpdateById(proposalId)
            .orElseThrow(() -> missing("Proposal"));
    readRun(proposal.getRunId());
    require(
        incidentId != null && projectId != null && rowId != null,
        "Routing requires incident, project, and project-row identities");
    if (proposal.getDisposition() == Disposition.ROUTED) {
      if (!Objects.equals(proposal.getIncidentId(), incidentId)
          || !Objects.equals(proposal.getReviewProjectId(), projectId)
          || !Objects.equals(proposal.getReviewProjectTextUnitId(), rowId))
        conflict("Proposal is already routed elsewhere");
      return;
    }
    if (proposal.getDisposition() != Disposition.OPEN
        || (proposal.getReadiness() != Readiness.READY
            && proposal.getReadiness() != Readiness.SUSPECTED)
        || proposal.getCategory() == Category.OPTIONAL_IMPROVEMENT)
      conflict("Only open findings ready for human review can be routed");
    if (proposal.getIncidentId() != null && !Objects.equals(proposal.getIncidentId(), incidentId))
      conflict("Finding must retain its existing incident identity");
    proposal.setIncidentId(incidentId);
    proposal.setReviewProjectId(projectId);
    proposal.setReviewProjectTextUnitId(rowId);
    proposal.setDisposition(Disposition.ROUTED);
  }

  private void validateGroups(List<Group> groups) {
    require(
        groups != null && !groups.isEmpty() && groups.size() <= MAX_GROUPS,
        "Run requires 1 to " + MAX_GROUPS + " groups");
    Set<String> keys = new LinkedHashSet<>();
    Set<String> identities = new LinkedHashSet<>();
    Map<Long, Repository> repositoryCache = new LinkedHashMap<>();
    Set<String> localePairs = new LinkedHashSet<>();
    for (Group group : groups) {
      require(group != null, "Group cannot be null");
      text(group.key(), "group key", 128, true);
      text(group.featureGroup(), "featureGroup", 255, true);
      text(group.inputFingerprint(), "inputFingerprint", 128, true);
      require(keys.add(group.key()), "Group keys must be unique");
      require(
          group.repositoryId() != null && group.localeId() != null,
          "Group repositoryId and localeId are required");
      Repository repository =
          repositoryCache.computeIfAbsent(
              group.repositoryId(),
              id ->
                  repositoryRepository
                      .findById(id)
                      .orElseThrow(() -> bad("Repository does not exist")));
      require(
          !Boolean.TRUE.equals(repository.getDeleted()),
          "Deleted repository is outside review scope");
      if (localePairs.add(group.repositoryId() + ":" + group.localeId())) {
        require(
            repositoryLocaleRepository.findByRepositoryIdAndLocaleId(
                    group.repositoryId(), group.localeId())
                != null,
            "Locale is not configured for the repository");
        if (!userService.isCurrentUserAdmin()) userService.checkUserCanEditLocale(group.localeId());
      }
      require(
          group.tmTextUnitIds() != null
              && !group.tmTextUnitIds().isEmpty()
              && group.tmTextUnitIds().size() <= MAX_SCOPE_ITEMS,
          "Each group requires a bounded nonempty list of strings");
      for (Long id : group.tmTextUnitIds()) {
        require(
            id != null
                && id > 0
                && identities.add(group.repositoryId() + ":" + group.localeId() + ":" + id),
            "Strings must occur only once per repository/locale scope");
      }
      require(
          identities.size() <= MAX_SCOPE_ITEMS,
          "Run scope exceeds " + MAX_SCOPE_ITEMS + " string/locale pairs");
      List<TMTextUnit> units = tmTextUnitRepository.findAllById(group.tmTextUnitIds());
      require(
          units.size() == group.tmTextUnitIds().size()
              && units.stream()
                  .allMatch(
                      u ->
                          Objects.equals(
                              u.getAsset().getRepository().getId(), group.repositoryId())),
          "Every scoped string must belong to its declared repository");
    }
  }

  private void validateProposal(SubmitProposalRequest request, Group group) {
    text(request.source(), "source", MAX_TEXT_LENGTH, true);
    text(request.sourceComment(), "sourceComment", MAX_TEXT_LENGTH, false);
    text(request.baselineTarget(), "baselineTarget", MAX_TEXT_LENGTH, false);
    text(request.baselineStatus(), "baselineStatus", 32, false);
    text(request.proposedTarget(), "proposedTarget", MAX_TEXT_LENGTH, false);
    text(request.rationale(), "rationale", MAX_EVIDENCE_LENGTH, true);
    text(request.concernKey(), "concernKey", 255, false);
    text(request.producerIdentity(), "producerIdentity", 255, true);
    text(request.verifierIdentity(), "verifierIdentity", 255, false);
    text(request.verificationRationale(), "verificationRationale", MAX_EVIDENCE_LENGTH, false);
    text(request.integrityDiagnostics(), "integrityDiagnostics", MAX_EVIDENCE_LENGTH, false);
    jsonText(request.evidenceJson(), "evidenceJson", MAX_EVIDENCE_LENGTH, false);
    require(
        request.category() != null && request.readiness() != null,
        "category and readiness are required");
    require(
        request.readiness() != Readiness.HUMAN_REVIEW
            && request.category() != Category.HUMAN_REVIEW,
        "Human review is reserved for explicit incident intake and Review again");
    if (request.readiness() == Readiness.READY || request.readiness() == Readiness.SUSPECTED) {
      require(
          request.category() != Category.OPTIONAL_IMPROVEMENT,
          "Optional improvements remain outside automatic routing");
    }
    if (request.readiness() == Readiness.READY) {
      text(request.verifierIdentity(), "verifierIdentity", 255, true);
      text(request.verificationRationale(), "verificationRationale", MAX_EVIDENCE_LENGTH, true);
      require(
          !request.producerIdentity().equals(request.verifierIdentity()),
          "A separate verifier identity is required");
    }
    TMTextUnit unit =
        tmTextUnitRepository
            .findById(request.tmTextUnitId())
            .orElseThrow(() -> bad("String does not exist"));
    entityManager.refresh(unit, LockModeType.PESSIMISTIC_WRITE);
    require(
        Objects.equals(unit.getAsset().getRepository().getId(), group.repositoryId()),
        "String repository changed");
    require(
        Objects.equals(unit.getContent(), request.source())
            && Objects.equals(unit.getComment(), request.sourceComment()),
        "Reviewed source and comment must match the exact string identity");
    if (request.baselineVariantId() == null) {
      require(
          request.baselineTarget() == null
              && request.baselineStatus() == null
              && request.baselineIncludedInLocalizedFile() == null,
          "Missing baseline variant must have no baseline target/status/inclusion");
    } else {
      TMTextUnitVariant variant =
          tmTextUnitVariantRepository
              .findById(request.baselineVariantId())
              .orElseThrow(() -> bad("Baseline variant does not exist"));
      require(
          Objects.equals(variant.getTmTextUnit().getId(), request.tmTextUnitId())
              && Objects.equals(variant.getLocale().getId(), group.localeId()),
          "Baseline variant belongs to a different string or locale");
      require(
          Objects.equals(variant.getContent(), request.baselineTarget())
              && Objects.equals(
                  variant.getStatus() == null ? null : variant.getStatus().name(),
                  request.baselineStatus())
              && Objects.equals(
                  variant.isIncludedInLocalizedFile(), request.baselineIncludedInLocalizedFile()),
          "Baseline target/status/inclusion must match the exact reviewed variant");
    }
    // Deliberately do not run integrity validation here: invalid suggestions are retained as
    // evidence.
    // Human application uses Mojito's guarded correction path and its mandatory integrity
    // validation.
  }

  /** Human decisions suppress fresh reports of the exact reviewed state across runs. */
  private void assertNotAlreadyHumanReviewed(
      AgentReviewRun run, SubmitProposalRequest request, Group group) {
    String state =
        AgentReviewStateFingerprint.of(
            request.tmTextUnitId(),
            group.localeId(),
            request.source(),
            request.sourceComment(),
            request.baselineVariantId(),
            request.baselineTarget(),
            request.baselineStatus(),
            request.baselineIncludedInLocalizedFile());
    if (agentReviewStateService.isReviewed(run.getTeamId(), run.getReviewType(), state)) {
      conflict(
          "This exact translation has already been reviewed by a human. Use Review again for an"
              + " explicit new round.");
    }
  }

  private String intakeFingerprint(AgentReviewRun run, SubmitProposalRequest request, Group group) {
    return AgentReviewStateFingerprint.finding(
        run.getTeamId(),
        run.getReviewType(),
        AgentReviewStateFingerprint.of(
            request.tmTextUnitId(),
            group.localeId(),
            request.source(),
            request.sourceComment(),
            request.baselineVariantId(),
            request.baselineTarget(),
            request.baselineStatus(),
            request.baselineIncludedInLocalizedFile()),
        request.concernKey(),
        request.rationale());
  }

  private AgentReviewProposal findLegacyPending(
      AgentReviewRun run, SubmitProposalRequest request, Group group, String intake) {
    for (Disposition disposition :
        List.of(Disposition.OPEN, Disposition.ROUTED, Disposition.FOLLOW_UP)) {
      for (AgentReviewProposal candidate :
          agentReviewProposalRepository.findRecentPendingForString(
              request.tmTextUnitId(), group.localeId(), disposition, PageRequest.of(0, 100))) {
        if (candidate.getIntakeFingerprint() != null) continue;
        AgentReviewRun owner = agentReviewRunRepository.findById(candidate.getRunId()).orElse(null);
        if (owner == null
            || !Objects.equals(owner.getTeamId(), run.getTeamId())
            || !Objects.equals(owner.getReviewType(), run.getReviewType())) continue;
        String candidateState =
            AgentReviewStateFingerprint.of(
                candidate.getTmTextUnitId(),
                candidate.getLocaleId(),
                candidate.getSource(),
                candidate.getSourceComment(),
                candidate.getBaselineVariantId(),
                candidate.getBaselineTarget(),
                candidate.getBaselineStatus(),
                candidate.getBaselineIncludedInLocalizedFile());
        if (intake.equals(
            AgentReviewStateFingerprint.finding(
                owner.getTeamId(),
                owner.getReviewType(),
                candidateState,
                null,
                candidate.getRationale()))) {
          candidate.setIntakeFingerprint(intake);
          agentReviewProposalRepository.flush();
          return candidate;
        }
      }
    }
    return null;
  }

  private AgentReviewFeedback pendingResponse(Long feedbackId, AgentReviewProposal proposal) {
    require(feedbackId != null, "respondsToFeedbackId is required");
    AgentReviewFeedback original =
        agentReviewFeedbackRepository.findById(feedbackId).orElseThrow(() -> missing("Feedback"));
    require(
        Objects.equals(original.getProposalId(), proposal.getId())
            && original.getActorType() == ActorType.HUMAN
            && original.getFollowUpRequested(),
        "Response requires pending human feedback on this proposal revision");
    if (proposal.getDisposition() != Disposition.FOLLOW_UP)
      conflict("Finding is no longer awaiting agent follow-up");
    AgentReviewFeedback latest =
        agentReviewFeedbackRepository
            .findFirstByProposalIdOrderByIdDesc(proposal.getId())
            .orElse(original);
    if (!Objects.equals(latest.getId(), original.getId()))
      conflict("Human feedback changed; read the latest feedback before responding");
    if (agentReviewFeedbackRepository.findByRespondsToFeedbackId(feedbackId).isPresent())
      conflict("This feedback round already has an agent response");
    return original;
  }

  /** Every new judgment/reply changes the concurrency token, even if disposition stays the same. */
  private void advanceFeedbackVersion(AgentReviewProposal proposal) {
    entityManager.lock(proposal, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
  }

  private AgentReviewFeedback agentFeedback(
      AgentReviewProposal proposal,
      String key,
      String fingerprint,
      FeedbackAction action,
      String identity,
      String explanation,
      String evidence,
      Long respondsTo) {
    AgentReviewFeedback result = new AgentReviewFeedback();
    result.setProposalId(proposal.getId());
    result.setRequestKey(key);
    result.setRequestFingerprint(fingerprint);
    result.setActorType(ActorType.AGENT);
    result.setActorUserId(teamService.getCurrentUserIdOrThrow());
    result.setActorIdentity(identity);
    result.setAction(action);
    result.setExplanation(explanation);
    result.setEvidenceJson(evidence);
    result.setRespondsToFeedbackId(respondsTo);
    return result;
  }

  private AgentReviewRun readRun(long id) {
    requireManager();
    AgentReviewRun run = agentReviewRunRepository.findById(id).orElseThrow(() -> missing("Run"));
    authorize(run);
    return run;
  }

  private AgentReviewRun lockedRun(long id) {
    requireManager();
    AgentReviewRun run =
        agentReviewRunRepository.findForUpdateById(id).orElseThrow(() -> missing("Run"));
    authorize(run);
    return run;
  }

  private void authorize(AgentReviewRun run) {
    requireManager();
    teamService.assertCurrentUserCanAccessTeam(run.getTeamId());
    if (!userService.isCurrentUserAdmin())
      ids(run.getLocaleIdsJson()).forEach(userService::checkUserCanEditLocale);
  }

  private boolean canAccess(AgentReviewRun run) {
    try {
      authorize(run);
      return true;
    } catch (AccessDeniedException e) {
      return false;
    }
  }

  private void assertSameWorkflow(AgentReviewRun response, AgentReviewRun original) {
    require(
        Objects.equals(response.getTeamId(), original.getTeamId())
            && Objects.equals(response.getReviewType(), original.getReviewType()),
        "Follow-up runs must retain the original finding team and reviewType");
  }

  private void requireManager() {
    if (!userService.isCurrentUserAdminOrPm())
      throw new AccessDeniedException("Agent review execution requires a PM or administrator");
    teamService.getCurrentUserIdOrThrow();
  }

  private void assertClaim(AgentReviewRun run, Claim claim) {
    require(claim != null, "Coordinator claim is required");
    if (run.getStatus() != RunStatus.RUNNING
        || !Objects.equals(run.getClaimOwner(), claim.owner())
        || run.getClaimGeneration() != claim.generation()
        || !Objects.equals(run.getClaimedByUserId(), teamService.getCurrentUserIdOrThrow())
        || run.getLeaseExpiresAt() == null
        || !run.getLeaseExpiresAt().isAfter(now())) {
      conflict("Coordinator lease expired or changed; claim the run before writing");
    }
  }

  private Group group(AgentReviewRun run, String key, AgentReviewArtifactStore.Reader reader) {
    return reader
        .readJson(run.getId(), run.getManifestSha256(), RunManifest.class)
        .groups()
        .stream()
        .filter(g -> Objects.equals(g.key(), key))
        .findFirst()
        .orElseThrow(() -> bad("Group is not in the immutable run manifest"));
  }

  private RunManifest manifest(AgentReviewRun run) {
    return agentReviewArtifactStore.readJson(
        run.getId(), run.getManifestSha256(), RunManifest.class);
  }

  private void assertGroupAcceptsNewWork(
      AgentReviewRun run, Group group, AgentReviewArtifactStore.Reader reader) {
    GroupCheckpoint checkpoint =
        run.getCheckpointSha256() == null
            ? null
            : reader
                .readJson(run.getId(), run.getCheckpointSha256(), Checkpoint.class)
                .groups()
                .get(group.key());
    if (checkpoint != null && checkpoint.status() == GroupStatus.COMPLETED) {
      conflict("Completed group is immutable; use an unfinished group in a new run for new work");
    }
  }

  private Checkpoint checkpointOf(AgentReviewRun run) {
    return run.getCheckpointSha256() == null
        ? new Checkpoint(Map.of())
        : agentReviewArtifactStore.readJson(
            run.getId(), run.getCheckpointSha256(), Checkpoint.class);
  }

  private RunSummary summary(AgentReviewRun run) {
    return new RunSummary(
        run.getId(),
        run.getReviewType(),
        run.getTeamId(),
        ids(run.getRepositoryIdsJson()),
        ids(run.getLocaleIdsJson()),
        run.getMethodVersion(),
        run.getConfigurationVersion(),
        run.getInputFingerprint(),
        run.getManifestSha256(),
        run.getStatus(),
        run.getRevision(),
        run.getClaimOwner(),
        run.getClaimGeneration(),
        run.getLeaseExpiresAt(),
        run.getPlannedGroupCount(),
        run.getCompletedGroupCount(),
        run.getFailedGroupCount(),
        run.getReviewedItemCount(),
        run.getCheckpointSha256(),
        run.getDueDateOffsetDays(),
        run.getMaxWordCountPerProject(),
        run.getAssignTranslator(),
        run.getCreatedDate(),
        run.getCompletedAt(),
        run.getRoutingPolicy());
  }

  private RunView view(AgentReviewRun run) {
    return new RunView(
        run.getId(),
        run.getReviewType(),
        run.getTeamId(),
        ids(run.getRepositoryIdsJson()),
        ids(run.getLocaleIdsJson()),
        run.getMethodVersion(),
        run.getConfigurationVersion(),
        run.getInputFingerprint(),
        run.getManifestSha256(),
        run.getStatus(),
        run.getRevision(),
        run.getClaimOwner(),
        run.getClaimGeneration(),
        run.getLeaseExpiresAt(),
        run.getPlannedGroupCount(),
        run.getCompletedGroupCount(),
        run.getFailedGroupCount(),
        run.getReviewedItemCount(),
        run.getCheckpointSha256(),
        checkpointOf(run),
        run.getDueDateOffsetDays(),
        run.getMaxWordCountPerProject(),
        run.getAssignTranslator(),
        run.getCreatedDate(),
        run.getCompletedAt(),
        run.getRoutingPolicy());
  }

  private String putJson(long runId, Object value) {
    byte[] bytes = json(value).getBytes(StandardCharsets.UTF_8);
    require(bytes.length <= MAX_ARTIFACT_BYTES, "Structured artifact exceeds the size limit");
    return agentReviewArtifactStore.put(runId, "application/json", bytes).sha256();
  }

  /**
   * Trusted project bridge only: the caller must authorize the exact proposal and artifact link.
   */
  Artifact readStoredArtifact(long runId, String sha256) {
    return agentReviewArtifactStore.read(runId, sha256);
  }

  private String fingerprint(Object value) {
    return sha256(json(value));
  }

  private String fingerprintWithoutClaim(Object value) {
    var tree = objectMapper.valueToTree(value);
    ((com.fasterxml.jackson.databind.node.ObjectNode) tree).remove("claim");
    if (value instanceof SubmitProposalRequest request && request.concernKey() == null) {
      ((com.fasterxml.jackson.databind.node.ObjectNode) tree).remove("concernKey");
    }
    return sha256(json(tree));
  }

  private String sha256(String value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private String json(Object value) {
    try {
      return objectMapper.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalArgumentException("Cannot serialize review data", e);
    }
  }

  private List<Long> ids(String value) {
    try {
      return objectMapper.readValue(value, new TypeReference<List<Long>>() {});
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("Invalid stored run scope", e);
    }
  }

  private void jsonText(String value, String name, int maxLength, boolean required) {
    text(value, name, maxLength, required);
    if (value != null) {
      try {
        require(objectMapper.readTree(value) != null, name + " must contain JSON");
      } catch (JsonProcessingException e) {
        throw bad(name + " must be valid JSON");
      }
    }
  }

  private void text(String value, String name, int maxLength, boolean required) {
    require(!required || value != null && !value.isBlank(), name + " is required");
    require(
        value == null || value.length() <= maxLength,
        name + " exceeds " + maxLength + " characters");
  }

  private void sameFingerprint(String expected, String actual) {
    if (!Objects.equals(expected, actual))
      conflict("Idempotency key was already used with different content");
  }

  private void sameActor(AgentReviewFeedback value) {
    if (!Objects.equals(value.getActorUserId(), teamService.getCurrentUserIdOrThrow()))
      throw new AccessDeniedException("Feedback retry belongs to another actor");
  }

  private String currentUsername() {
    return userService
        .getCurrentUser()
        .map(User::getUsername)
        .orElseThrow(() -> new AccessDeniedException("Authenticated user is required"));
  }

  private ZonedDateTime now() {
    return ZonedDateTime.now(clock);
  }

  private void page(long afterId, int limit) {
    require(
        afterId >= 0 && limit >= 1 && limit <= 200,
        "afterId must be nonnegative and limit between 1 and 200");
  }

  private void require(boolean condition, String message) {
    if (!condition) throw bad(message);
  }

  private ResponseStatusException bad(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  private ResponseStatusException missing(String name) {
    return new ResponseStatusException(HttpStatus.NOT_FOUND, name + " not found");
  }

  private void conflict(String message) {
    throw new ResponseStatusException(HttpStatus.CONFLICT, message);
  }
}
