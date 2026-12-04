package com.box.l10n.mojito.service.agentreview;

import static com.box.l10n.mojito.service.agentreview.AgentReviewContracts.*;
import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.agentreview.*;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.blobstorage.Retention;
import com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.team.TeamRepository;
import com.box.l10n.mojito.service.team.TeamService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

public class AgentReviewServiceTest {
  private final AgentReviewRunRepository agentReviewRunRepository =
      mock(AgentReviewRunRepository.class);
  private final AgentReviewProposalRepository agentReviewProposalRepository =
      mock(AgentReviewProposalRepository.class);
  private final AgentReviewFeedbackRepository agentReviewFeedbackRepository =
      mock(AgentReviewFeedbackRepository.class);
  private final RepositoryRepository repositoryRepository = mock(RepositoryRepository.class);
  private final RepositoryLocaleRepository repositoryLocaleRepository =
      mock(RepositoryLocaleRepository.class);
  private final TMTextUnitRepository tmTextUnitRepository = mock(TMTextUnitRepository.class);
  private final TMTextUnitVariantRepository tmTextUnitVariantRepository =
      mock(TMTextUnitVariantRepository.class);
  private final TeamRepository teamRepository = mock(TeamRepository.class);
  private final TeamService teamService = mock(TeamService.class);
  private final UserService userService = mock(UserService.class);
  private final StructuredBlobStorage blobs = mock(StructuredBlobStorage.class);
  private final EntityManager entityManager = mock(EntityManager.class);
  private final Map<String, String> storedBlobs = new HashMap<>();
  private final Map<Long, AgentReviewRun> storedRuns = new HashMap<>();
  private final Map<Long, AgentReviewProposal> storedProposals = new HashMap<>();
  private final Map<Long, AgentReviewFeedback> storedFeedback = new HashMap<>();
  private final AtomicLong proposalIds = new AtomicLong(100);
  private final AtomicLong feedbackIds = new AtomicLong(200);
  private ThreadBoundTransactionAdvice transactionAdvice;
  private AgentReviewService agentReviewService;
  private RunView run;
  private Claim claim;
  private Clock clock = Clock.fixed(Instant.parse("2026-09-10T00:00:00Z"), ZoneOffset.UTC);

  @Before
  public void setup() {
    // This mock-only fixture must not inherit a database manager from an earlier Spring test.
    // Transaction and version semantics are exercised by AgentReviewTransactionTest.
    PlatformTransactionManager adviceTransactions = mock(PlatformTransactionManager.class);
    when(adviceTransactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    transactionAdvice = new ThreadBoundTransactionAdvice(adviceTransactions);

    when(userService.isCurrentUserAdminOrPm()).thenReturn(true);
    when(userService.isCurrentUserTranslationRole()).thenReturn(true);
    when(teamService.getCurrentUserIdOrThrow()).thenReturn(4L);
    User user = new User();
    user.setId(4L);
    user.setUsername("review-manager");
    when(userService.getCurrentUser()).thenReturn(Optional.of(user));
    when(teamRepository.existsById(5L)).thenReturn(true);
    Repository repository = new Repository();
    repository.setId(2L);
    repository.setDeleted(false);
    when(repositoryRepository.findById(2L)).thenReturn(Optional.of(repository));
    when(repositoryLocaleRepository.findByRepositoryIdAndLocaleId(2L, 3L))
        .thenReturn(new RepositoryLocale());
    Asset asset = new Asset();
    asset.setRepository(repository);
    TMTextUnit unit = new TMTextUnit();
    unit.setId(6L);
    unit.setAsset(asset);
    unit.setContent("Save");
    unit.setComment("Button");
    when(tmTextUnitRepository.findById(6L)).thenReturn(Optional.of(unit));
    when(tmTextUnitRepository.findAllById(List.of(6L))).thenReturn(List.of(unit));
    Locale locale = new Locale();
    locale.setId(3L);
    TMTextUnitVariant variant = new TMTextUnitVariant();
    variant.setId(7L);
    variant.setTmTextUnit(unit);
    variant.setLocale(locale);
    variant.setContent("Ancien");
    variant.setStatus(TMTextUnitVariant.Status.APPROVED);
    variant.setIncludedInLocalizedFile(true);
    when(tmTextUnitVariantRepository.findById(7L)).thenReturn(Optional.of(variant));
    when(agentReviewRunRepository.findByRequestedByUserIdAndRequestKey(anyLong(), anyString()))
        .thenAnswer(
            i ->
                storedRuns.values().stream()
                    .filter(
                        r ->
                            r.getRequestedByUserId().equals(i.getArgument(0))
                                && r.getRequestKey().equals(i.getArgument(1)))
                    .findFirst());
    when(agentReviewRunRepository.saveAndFlush(any()))
        .thenAnswer(
            i -> {
              AgentReviewRun r = i.getArgument(0);
              r.setId((long) storedRuns.size() + 1);
              storedRuns.put(r.getId(), r);
              return r;
            });
    when(agentReviewRunRepository.findById(anyLong()))
        .thenAnswer(i -> Optional.ofNullable(storedRuns.get(i.getArgument(0))));
    when(agentReviewRunRepository.findForUpdateById(anyLong()))
        .thenAnswer(i -> Optional.ofNullable(storedRuns.get(i.getArgument(0))));
    doAnswer(
            i -> {
              storedBlobs.put(i.getArgument(1), i.getArgument(2));
              return null;
            })
        .when(blobs)
        .put(
            eq(StructuredBlobStorage.Prefix.AGENT_REVIEW),
            anyString(),
            anyString(),
            eq(Retention.PERMANENT));
    when(blobs.getString(eq(StructuredBlobStorage.Prefix.AGENT_REVIEW), anyString()))
        .thenAnswer(i -> Optional.ofNullable(storedBlobs.get(i.getArgument(1))));
    when(agentReviewProposalRepository.findByRunIdAndSubmissionKey(anyLong(), anyString()))
        .thenAnswer(
            i ->
                storedProposals.values().stream()
                    .filter(
                        p ->
                            p.getRunId().equals(i.getArgument(0))
                                && p.getSubmissionKey().equals(i.getArgument(1)))
                    .findFirst());
    when(agentReviewProposalRepository.saveAndFlush(any()))
        .thenAnswer(
            i -> {
              AgentReviewProposal p = i.getArgument(0);
              p.setId(proposalIds.incrementAndGet());
              storedProposals.put(p.getId(), p);
              return p;
            });
    when(agentReviewProposalRepository.findById(anyLong()))
        .thenAnswer(i -> Optional.ofNullable(storedProposals.get(i.getArgument(0))));
    when(agentReviewProposalRepository.findForUpdateById(anyLong()))
        .thenAnswer(i -> Optional.ofNullable(storedProposals.get(i.getArgument(0))));
    when(agentReviewFeedbackRepository.save(any()))
        .thenAnswer(
            i -> {
              AgentReviewFeedback f = i.getArgument(0);
              f.setId(feedbackIds.incrementAndGet());
              storedFeedback.put(f.getId(), f);
              return f;
            });
    when(agentReviewFeedbackRepository.findFirstByProposalIdOrderByIdDesc(anyLong()))
        .thenAnswer(
            i ->
                storedFeedback.values().stream()
                    .filter(f -> f.getProposalId().equals(i.getArgument(0)))
                    .max(Comparator.comparing(AgentReviewFeedback::getId)));
    when(agentReviewFeedbackRepository.findById(anyLong()))
        .thenAnswer(i -> Optional.ofNullable(storedFeedback.get(i.getArgument(0))));
    when(agentReviewFeedbackRepository.findByProposalIdAndActorTypeAndRequestKey(
            anyLong(), any(), anyString()))
        .thenAnswer(
            i ->
                storedFeedback.values().stream()
                    .filter(
                        f ->
                            f.getProposalId().equals(i.getArgument(0))
                                && f.getActorType().equals(i.getArgument(1))
                                && f.getRequestKey().equals(i.getArgument(2)))
                    .findFirst());
    when(agentReviewFeedbackRepository.findByRespondsToFeedbackId(anyLong()))
        .thenAnswer(
            i ->
                storedFeedback.values().stream()
                    .filter(f -> Objects.equals(f.getRespondsToFeedbackId(), i.getArgument(0)))
                    .findFirst());
    agentReviewService =
        new AgentReviewService(
            agentReviewRunRepository,
            agentReviewProposalRepository,
            agentReviewFeedbackRepository,
            new AgentReviewStateService(agentReviewFeedbackRepository),
            repositoryRepository,
            repositoryLocaleRepository,
            tmTextUnitRepository,
            tmTextUnitVariantRepository,
            teamRepository,
            teamService,
            userService,
            new AgentReviewArtifactStore(blobs, new ObjectMapper().findAndRegisterModules()),
            new ObjectMapper().findAndRegisterModules(),
            entityManager,
            adviceTransactions);
    ReflectionTestUtils.setField(agentReviewService, "clock", clock);
    run = agentReviewService.createRun(create("run-1", "v1"));
    RunView claimed =
        agentReviewService.claimRun(run.id(), new ClaimRequest("laptop-session", 0L, 300));
    claim = new Claim(claimed.claimOwner(), claimed.claimGeneration());
  }

  @After
  public void restoreTransactionAspect() {
    if (transactionAdvice != null) {
      transactionAdvice.close();
    }
  }

  @Test
  public void createRetryReturnsSameFrozenRunAndRejectsDifferentScope() {
    assertEquals(run.id(), agentReviewService.createRun(create("run-1", "v1")).id());
    assertEquals(1, storedRuns.size());
    assertConflict(() -> agentReviewService.createRun(create("run-1", "v2")));
    verify(entityManager, times(3))
        .find(eq(User.class), eq(4L), eq(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE));
  }

  @Test
  public void createRetryRetainsFrozenRunAfterLiveScopeRemoval() {
    when(tmTextUnitRepository.findAllById(List.of(6L))).thenReturn(List.of());
    clearInvocations(tmTextUnitRepository, repositoryRepository, repositoryLocaleRepository);

    assertEquals(run.id(), agentReviewService.createRun(create("run-1", "v1")).id());
    verifyNoInteractions(tmTextUnitRepository, repositoryRepository, repositoryLocaleRepository);
    assertConflict(() -> agentReviewService.createRun(create("run-1", "v2")));
    assertBad(() -> agentReviewService.createRun(create("new", "v1")));
    assertEquals(1, storedRuns.size());

    doThrow(new AccessDeniedException("locale")).when(userService).checkUserCanEditLocale(3L);
    assertThrows(
        AccessDeniedException.class, () -> agentReviewService.createRun(create("run-1", "v1")));
  }

  @Test
  public void createRejectsUnknownRepositoryLocaleAndRepeatedScope() {
    Group group = group();
    CreateRunRequest repeated =
        new CreateRunRequest(
            "duplicate",
            "TRANSLATION_QUALITY",
            5L,
            "v1",
            "v1",
            List.of(group, new Group("other", 2L, 3L, "other", List.of(6L), "input")),
            "{}",
            null,
            null,
            null);
    assertBad(() -> agentReviewService.createRun(repeated));
    when(repositoryLocaleRepository.findByRepositoryIdAndLocaleId(2L, 3L)).thenReturn(null);
    assertBad(() -> agentReviewService.createRun(create("new", "v1")));
  }

  @Test
  public void allExecutionReadsAndWritesEnforceRoleAndTeamAndLocale() {
    when(userService.isCurrentUserAdminOrPm()).thenReturn(false);
    assertThrows(AccessDeniedException.class, () -> agentReviewService.getRun(run.id()));
    assertThrows(
        AccessDeniedException.class,
        () -> agentReviewService.submitProposal(run.id(), proposal("a")));
    when(userService.isCurrentUserAdminOrPm()).thenReturn(true);
    doThrow(new AccessDeniedException("team")).when(teamService).assertCurrentUserCanAccessTeam(5L);
    assertThrows(AccessDeniedException.class, () -> agentReviewService.getRun(run.id()));
    doNothing().when(teamService).assertCurrentUserCanAccessTeam(5L);
    doThrow(new AccessDeniedException("locale")).when(userService).checkUserCanEditLocale(3L);
    assertThrows(
        AccessDeniedException.class,
        () -> agentReviewService.readArtifact(run.id(), run.manifestSha256()));
  }

  @Test
  public void runDiscoveryCursorAdvancesPastInaccessibleLocales() {
    AgentReviewRun hidden100 = new AgentReviewRun();
    hidden100.setId(100L);
    hidden100.setTeamId(5L);
    hidden100.setLocaleIdsJson("[99]");
    AgentReviewRun hidden99 = new AgentReviewRun();
    hidden99.setId(99L);
    hidden99.setTeamId(5L);
    hidden99.setLocaleIdsJson("[99]");
    doThrow(new AccessDeniedException("locale")).when(userService).checkUserCanEditLocale(99L);
    when(agentReviewRunRepository.findByTeamIdAndIdLessThanOrderByIdDesc(
            eq(5L), eq(Long.MAX_VALUE), any()))
        .thenReturn(List.of(hidden100, hidden99));
    when(agentReviewRunRepository.findByTeamIdAndIdLessThanOrderByIdDesc(eq(5L), eq(99L), any()))
        .thenReturn(List.of(storedRuns.get(run.id())));
    RunPage first = agentReviewService.listRunsPage(5L, 2, null);
    assertTrue(first.runs().isEmpty());
    assertEquals(Long.valueOf(99), first.nextBeforeId());
    RunPage second = agentReviewService.listRunsPage(5L, 2, first.nextBeforeId());
    assertEquals(List.of(run.id()), second.runs().stream().map(RunSummary::id).toList());
    assertNull(second.nextBeforeId());
  }

  @Test
  public void runDiscoveryDoesNotReadHistoricalCheckpointBlobs() {
    AgentReviewRun stored = storedRuns.get(run.id());
    String checkpointHash = "a".repeat(64);
    stored.setCheckpointSha256(checkpointHash);
    stored.setCompletedGroupCount(1);
    stored.setReviewedItemCount(1);
    when(agentReviewRunRepository.findByTeamIdAndIdLessThanOrderByIdDesc(
            eq(5L), eq(Long.MAX_VALUE), any()))
        .thenReturn(List.of(stored));
    clearInvocations(blobs);

    RunSummary summary = agentReviewService.listRunsPage(5L, 50, null).runs().getFirst();

    assertEquals(run.id(), summary.id());
    assertEquals(checkpointHash, summary.checkpointSha256());
    assertEquals(1, summary.completedGroupCount());
    assertEquals(1, summary.reviewedItemCount());
    verifyNoInteractions(blobs);
  }

  @Test
  public void claimRenewalRequiresSameActorAndGeneration() {
    assertEquals(
        1,
        agentReviewService
            .claimRun(run.id(), new ClaimRequest("laptop-session", 1L, 600))
            .claimGeneration());
    assertConflict(
        () -> agentReviewService.claimRun(run.id(), new ClaimRequest("laptop-session", 0L, 600)));
    when(teamService.getCurrentUserIdOrThrow()).thenReturn(99L);
    assertConflict(
        () -> agentReviewService.claimRun(run.id(), new ClaimRequest("laptop-session", 1L, 600)));
    assertConflict(() -> agentReviewService.submitProposal(run.id(), proposal("a")));
  }

  @Test
  public void noFindingsCoverageSurvivesCheckpointAndCompletion() {
    String artifact = upload("{\"reviewed\":[6],\"findings\":[]}");
    CheckpointRequest checkpoint =
        new CheckpointRequest(
            claim, 0, "fr/settings", GroupStatus.COMPLETED, 1, artifact, "No issues found");
    RunView saved = agentReviewService.checkpoint(run.id(), checkpoint);
    assertEquals(1, saved.completedGroupCount());
    assertEquals(1, saved.reviewedItemCount());
    assertEquals(
        saved.checkpointSha256(),
        agentReviewService.checkpoint(run.id(), checkpoint).checkpointSha256());
    assertEquals(1, agentReviewService.checkpoint(run.id(), checkpoint).revision());
    assertEquals(
        RunStatus.COMPLETED,
        agentReviewService.finishRun(run.id(), new FinishRequest(claim, 1, false)).status());
    assertEquals(
        RunStatus.COMPLETED,
        agentReviewService.finishRun(run.id(), new FinishRequest(claim, 1, false)).status());
    assertTrue(storedProposals.isEmpty());
    verify(blobs, atLeastOnce())
        .put(
            eq(StructuredBlobStorage.Prefix.AGENT_REVIEW),
            anyString(),
            anyString(),
            eq(Retention.PERMANENT));
    verifyNoInteractions(tmTextUnitVariantRepository);
  }

  @Test
  public void checkpointCannotClaimMissingOrFailedInputsPassed() {
    String artifact = upload("{}");
    assertBad(
        () ->
            agentReviewService.checkpoint(
                run.id(),
                new CheckpointRequest(
                    claim, 0, "fr/settings", GroupStatus.COMPLETED, 0, artifact, null)));
    assertBad(() -> agentReviewService.finishRun(run.id(), new FinishRequest(claim, 0, false)));
    RunView saved =
        agentReviewService.checkpoint(
            run.id(),
            new CheckpointRequest(
                claim,
                0,
                "fr/settings",
                GroupStatus.MISSING_INPUT,
                0,
                artifact,
                "Screenshot unavailable"));
    assertEquals(0, saved.completedGroupCount());
    assertEquals(1, saved.failedGroupCount());
    assertEquals(
        RunStatus.COMPLETED_WITH_ERRORS,
        agentReviewService.finishRun(run.id(), new FinishRequest(claim, 1, false)).status());
  }

  @Test
  public void checkpointRejectsUnpublishedForeignAndTamperedArtifactsWithoutAdvancing() {
    assertThrows(
        ResponseStatusException.class,
        () ->
            agentReviewService.checkpoint(
                run.id(),
                new CheckpointRequest(
                    claim, 0, "fr/settings", GroupStatus.COMPLETED, 1, "a".repeat(64), null)));
    assertEquals(0, agentReviewService.getRun(run.id()).revision());
    String hash = upload("{}");
    storedBlobs.put("runs/" + run.id() + "/artifacts/" + hash, "tampered");
    assertThrows(
        IllegalStateException.class,
        () ->
            agentReviewService.checkpoint(
                run.id(),
                new CheckpointRequest(
                    claim, 0, "fr/settings", GroupStatus.COMPLETED, 1, hash, null)));
    assertEquals(0, agentReviewService.getRun(run.id()).revision());
  }

  @Test
  public void checkpointCasAndCompletedGroupAreImmutable() {
    String artifact = upload("{}");
    agentReviewService.checkpoint(
        run.id(),
        new CheckpointRequest(claim, 0, "fr/settings", GroupStatus.COMPLETED, 1, artifact, null));
    assertConflict(
        () ->
            agentReviewService.checkpoint(
                run.id(),
                new CheckpointRequest(
                    claim, 0, "fr/settings", GroupStatus.FAILED, 0, artifact, "failure")));
    assertConflict(
        () ->
            agentReviewService.checkpoint(
                run.id(),
                new CheckpointRequest(
                    claim, 1, "fr/settings", GroupStatus.FAILED, 0, artifact, "failure")));
  }

  @Test
  public void completedGroupRejectsNewProposalsAndRevisionsButAcknowledgesSavedSubmissions() {
    SubmitProposalRequest initial = proposal("initial");
    AgentReviewProposal first = agentReviewService.submitProposal(run.id(), initial);
    SubmitProposalRequest revision =
        changed(
            proposal("revision"),
            "Corrected",
            Category.OBVIOUS_ERROR,
            Readiness.READY,
            first.getId(),
            null);
    AgentReviewProposal revised = agentReviewService.submitProposal(run.id(), revision);
    String artifact = upload("{}");
    RunView completedGroup =
        agentReviewService.checkpoint(
            run.id(),
            new CheckpointRequest(
                claim, 0, "fr/settings", GroupStatus.COMPLETED, 1, artifact, null));

    assertEquals(RunStatus.RUNNING, completedGroup.status());
    assertEquals(first.getId(), agentReviewService.submitProposal(run.id(), initial).getId());
    assertEquals(revised.getId(), agentReviewService.submitProposal(run.id(), revision).getId());
    assertConflict(() -> agentReviewService.submitProposal(run.id(), proposal("new-finding")));
    assertConflict(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    proposal("new-revision"),
                    "Another correction",
                    Category.OBVIOUS_ERROR,
                    Readiness.READY,
                    revised.getId(),
                    null)));
    assertEquals(2, storedProposals.size());
    assertEquals(Disposition.OPEN, revised.getDisposition());
    assertEquals(1, storedFeedback.size());
  }

  @Test
  public void submissionIsIdempotentAndKeepsInvalidReplacementAsEvidence() {
    SubmitProposalRequest invalid =
        changed(proposal("a"), "bad {", Category.OBVIOUS_ERROR, Readiness.READY, null, null);
    AgentReviewProposal first = agentReviewService.submitProposal(run.id(), invalid);
    assertEquals("bad {", first.getProposedTarget());
    assertEquals(Disposition.OPEN, first.getDisposition());
    assertEquals(first.getId(), agentReviewService.submitProposal(run.id(), invalid).getId());
    assertConflict(() -> agentReviewService.submitProposal(run.id(), proposal("a")));
    verify(tmTextUnitVariantRepository, never()).save(any());
    verify(tmTextUnitRepository, never()).save(any());
  }

  @Test
  public void suspectedFindingWithoutCorrectionKeepsAgentProvenanceAndCanRoute() {
    assertSuspectedProposalRoundTrip(null);
  }

  @Test
  public void suspectedFindingWithEmptyCorrectionKeepsIntentionalEmptyTarget() {
    assertSuspectedProposalRoundTrip("");
  }

  @Test
  public void suspectedFindingKeepsExactCorrectionWithoutAssertingVerification() {
    assertSuspectedProposalRoundTrip("  Nouveau\n");
  }

  @Test
  public void readyFindingStillRequiresIndependentVerification() {
    SubmitProposalRequest request = proposal("verified");
    assertBad(
        () -> agentReviewService.submitProposal(run.id(), withVerification(request, null, null)));
    assertBad(
        () ->
            agentReviewService.submitProposal(
                run.id(), withVerification(request, request.producerIdentity(), "Same reviewer")));
    assertBad(
        () ->
            agentReviewService.submitProposal(
                run.id(), withVerification(request, "verifier-fr", " ")));

    AgentReviewProposal verified = agentReviewService.submitProposal(run.id(), request);
    assertEquals(Readiness.READY, verified.getReadiness());
    assertEquals("verifier-fr", verified.getVerifierIdentity());
    assertEquals("Checked screen context", verified.getVerificationRationale());
  }

  @Test
  public void suspectedReadinessDoesNotAllowOptionalImprovementsOrHumanIntakeImpersonation() {
    assertBad(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    suspected("optional", "Better"),
                    "Better",
                    Category.OPTIONAL_IMPROVEMENT,
                    Readiness.SUSPECTED,
                    null,
                    null)));
    assertBad(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    suspected("human-category", null),
                    null,
                    Category.HUMAN_REVIEW,
                    Readiness.SUSPECTED,
                    null,
                    null)));
    assertBad(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    suspected("human-readiness", null),
                    null,
                    Category.OBVIOUS_ERROR,
                    Readiness.HUMAN_REVIEW,
                    null,
                    null)));
    assertTrue(storedProposals.isEmpty());
  }

  @Test
  public void suspectedFindingRetainsCompletedGroupAndHumanFollowUpGuards() {
    SubmitProposalRequest request = suspected("suspected", null);
    AgentReviewProposal saved = agentReviewService.submitProposal(run.id(), request);
    agentReviewService.linkProposal(saved.getId(), 40L, 50L, 60L);
    assertConflict(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    suspected("revision", "Nouveau"),
                    "Nouveau",
                    Category.OBVIOUS_ERROR,
                    Readiness.SUSPECTED,
                    saved.getId(),
                    null)));
    String artifact = upload("{}");
    agentReviewService.checkpoint(
        run.id(),
        new CheckpointRequest(claim, 0, "fr/settings", GroupStatus.COMPLETED, 1, artifact, null));
    assertEquals(saved.getId(), agentReviewService.submitProposal(run.id(), request).getId());
    assertConflict(
        () -> agentReviewService.submitProposal(run.id(), suspected("new-finding", null)));
    assertEquals(1, storedProposals.size());
    assertTrue(storedFeedback.isEmpty());
  }

  @Test
  public void optionalImprovementCannotMasqueradeAsVerifiedError() {
    assertBad(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    proposal("a"),
                    "Better",
                    Category.OPTIONAL_IMPROVEMENT,
                    Readiness.READY,
                    null,
                    null)));
    AgentReviewProposal optional =
        agentReviewService.submitProposal(
            run.id(),
            changed(
                proposal("a"),
                "Better",
                Category.OPTIONAL_IMPROVEMENT,
                Readiness.OPTIONAL,
                null,
                null));
    assertEquals(Readiness.OPTIONAL, optional.getReadiness());
  }

  @Test
  public void submissionRetainsHistoricalBaselineButRejectsFabricatedSnapshot() {
    // The known variant remains valid even when it is no longer current; application checks
    // current.
    AgentReviewProposal saved = agentReviewService.submitProposal(run.id(), proposal("a"));
    assertEquals(Long.valueOf(7), saved.getBaselineVariantId());
    TMTextUnitVariant variant = tmTextUnitVariantRepository.findById(7L).orElseThrow();
    variant.setContent("Different");
    assertBad(() -> agentReviewService.submitProposal(run.id(), proposal("b")));
  }

  @Test
  public void bulkSubmissionReadsEachImmutableRunArtifactOnce() {
    String artifact = upload("{}");
    agentReviewService.checkpoint(
        run.id(),
        new CheckpointRequest(claim, 0, "fr/settings", GroupStatus.IN_PROGRESS, 0, artifact, null));
    clearInvocations(blobs);
    List<SubmitProposalRequest> requests =
        java.util.stream.IntStream.range(0, MAX_BATCH_SIZE)
            .mapToObj(i -> proposal("batch-" + i))
            .toList();

    List<SubmissionResult> results = agentReviewService.submitProposals(run.id(), requests);

    assertEquals(MAX_BATCH_SIZE, results.size());
    assertTrue(results.stream().allMatch(result -> result.proposalId() != null));
    verify(blobs, times(2)).getString(eq(StructuredBlobStorage.Prefix.AGENT_REVIEW), anyString());
  }

  @Test
  public void humanKeepCurrentAndDeferDoNotModifyBaselineOrTm() {
    AgentReviewProposal proposal = agentReviewService.submitProposal(run.id(), proposal("a"));
    HumanFeedbackRequest keep =
        human(proposal, "keep", FeedbackAction.KEEP_CURRENT, false, null, null);
    AgentReviewFeedback kept = agentReviewService.appendHumanFeedback(keep);
    assertEquals(Disposition.RESOLVED, proposal.getDisposition());
    assertNull(kept.getAppliedVariantId());
    assertEquals("Ancien", proposal.getBaselineTarget());
    assertEquals(kept.getId(), agentReviewService.appendHumanFeedback(keep).getId());
    AgentReviewProposal second = agentReviewService.submitProposal(run.id(), proposal("b"));
    agentReviewService.appendHumanFeedback(
        human(second, "defer", FeedbackAction.DEFER, false, null, null));
    assertEquals(Disposition.ROUTED, second.getDisposition());
    verify(tmTextUnitVariantRepository, never()).save(any());
    verify(tmTextUnitRepository, never()).save(any());
  }

  @Test
  public void keptMetadataReceiptRequiresUnchangedTextReviewedStateAndNoFollowUp() {
    AgentReviewProposal proposal = agentReviewService.submitProposal(run.id(), proposal("a"));
    assertBad(
        () ->
            agentReviewService.appendHumanFeedback(
                human(
                    proposal, "missing-state", FeedbackAction.KEEP_CURRENT, false, "Ancien", 8L)));
    assertBad(
        () ->
            agentReviewService.appendHumanFeedback(
                savedKeep(proposal, "changed-text", "Different", null, false)));
    assertBad(
        () ->
            agentReviewService.appendHumanFeedback(
                savedKeep(proposal, "bad-original", "Ancien", OriginalAssessment.BAD, false)));
    assertBad(
        () ->
            agentReviewService.appendHumanFeedback(
                savedKeep(proposal, "follow-up", "Ancien", null, true)));
    assertBad(
        () ->
            agentReviewService.appendHumanFeedback(
                human(proposal, "defer", FeedbackAction.DEFER, false, "Ancien", 8L)));
    HumanFeedbackRequest request = savedKeep(proposal, "metadata", "Ancien", null, false);
    AgentReviewFeedback receipt = agentReviewService.appendHumanFeedback(request);
    assertEquals(FeedbackAction.KEEP_CURRENT, receipt.getAction());
    assertEquals(Long.valueOf(8L), receipt.getAppliedVariantId());
    assertEquals(Disposition.RESOLVED, proposal.getDisposition());
    assertEquals(receipt.getId(), agentReviewService.appendHumanFeedback(request).getId());
    verify(tmTextUnitVariantRepository, never()).save(any());
    verify(tmTextUnitRepository, never()).save(any());
  }

  private HumanFeedbackRequest savedKeep(
      AgentReviewProposal proposal,
      String key,
      String target,
      OriginalAssessment assessment,
      boolean followUp) {
    return new HumanFeedbackRequest(
        key,
        proposal.getId(),
        proposal.getVersion(),
        FeedbackAction.KEEP_CURRENT,
        assessment,
        null,
        null,
        followUp,
        target,
        8L,
        "a".repeat(64),
        "b".repeat(64));
  }

  @Test
  public void humanFeedbackRetryRequiresSameContentAndActorBeforeStateChecks() {
    AgentReviewProposal proposal = agentReviewService.submitProposal(run.id(), proposal("a"));
    HumanFeedbackRequest accepted =
        human(proposal, "accept", FeedbackAction.ACCEPT, false, "Nouveau", 8L);
    agentReviewService.appendHumanFeedback(accepted);
    assertEquals(Disposition.RESOLVED, proposal.getDisposition());
    proposal.setVersion(1);
    agentReviewService.appendHumanFeedback(accepted);
    assertConflict(
        () ->
            agentReviewService.appendHumanFeedback(
                new HumanFeedbackRequest(
                    "accept",
                    proposal.getId(),
                    0,
                    FeedbackAction.ACCEPT,
                    null,
                    null,
                    null,
                    false,
                    "Different",
                    8L,
                    "a".repeat(64))));
    when(teamService.getCurrentUserIdOrThrow()).thenReturn(99L);
    assertThrows(
        AccessDeniedException.class, () -> agentReviewService.appendHumanFeedback(accepted));
  }

  @Test
  public void heldDraftCanBeRevisedAndVerifiedBeforeHumanRouting() {
    AgentReviewProposal held =
        agentReviewService.submitProposal(
            run.id(),
            changed(proposal("held"), null, Category.OBVIOUS_ERROR, Readiness.HOLD, null, null));
    AgentReviewProposal ready =
        agentReviewService.submitProposal(
            run.id(),
            changed(
                proposal("verified"),
                "Enregistrer",
                Category.OBVIOUS_ERROR,
                Readiness.READY,
                held.getId(),
                null));
    assertEquals(held.getFindingId(), ready.getFindingId());
    assertEquals(2, ready.getProposalRevision());
    assertNull(held.getProposedTarget());
    assertEquals(Disposition.SUPERSEDED, held.getDisposition());
    assertEquals(Disposition.OPEN, ready.getDisposition());
    assertEquals(Readiness.READY, ready.getReadiness());
    AgentReviewFeedback revision = storedFeedback.values().iterator().next();
    assertEquals(ActorType.AGENT, revision.getActorType());
    assertEquals(FeedbackAction.REVISED_PROPOSAL, revision.getAction());
    assertNull(revision.getRespondsToFeedbackId());
    assertEquals(ready.getId(), revision.getResponseProposalId());
    assertNull(revision.getAppliedVariantId());
    assertEquals(
        ready.getId(),
        agentReviewService
            .submitProposal(
                run.id(),
                changed(
                    proposal("verified"),
                    "Enregistrer",
                    Category.OBVIOUS_ERROR,
                    Readiness.READY,
                    held.getId(),
                    null))
            .getId());
    assertEquals(1, storedFeedback.size());
  }

  @Test
  public void optionalDraftCanRetainFindingIdentityWhileNewEvidenceEstablishesError() {
    AgentReviewProposal optional =
        agentReviewService.submitProposal(
            run.id(),
            changed(
                proposal("optional"),
                "Better",
                Category.OPTIONAL_IMPROVEMENT,
                Readiness.OPTIONAL,
                null,
                null));
    AgentReviewProposal verified =
        agentReviewService.submitProposal(
            run.id(),
            changed(
                proposal("verified"),
                "Correct",
                Category.CONSISTENCY_ERROR,
                Readiness.READY,
                optional.getId(),
                null));
    assertEquals(optional.getFindingId(), verified.getFindingId());
    assertEquals(Category.OPTIONAL_IMPROVEMENT, optional.getCategory());
    assertEquals(Category.CONSISTENCY_ERROR, verified.getCategory());
  }

  @Test
  public void agentOnlyRevisionCannotReplaceRoutedProposalOrBypassHumanFeedback() {
    AgentReviewProposal routed = agentReviewService.submitProposal(run.id(), proposal("one"));
    agentReviewService.linkProposal(routed.getId(), 40L, 50L, 60L);
    assertConflict(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    proposal("replacement"),
                    "Again",
                    Category.OBVIOUS_ERROR,
                    Readiness.READY,
                    routed.getId(),
                    null)));
    agentReviewService.appendHumanFeedback(
        human(routed, "revise", FeedbackAction.REQUEST_REVISION, true, null, null));
    assertBad(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    proposal("replacement"),
                    "Again",
                    Category.OBVIOUS_ERROR,
                    Readiness.READY,
                    routed.getId(),
                    null)));
    assertEquals(Disposition.FOLLOW_UP, routed.getDisposition());
    assertEquals(1, storedProposals.size());
  }

  @Test
  public void agentRevisionPreservesFindingAndHumanFeedbackWithoutApplyingTranslation() {
    AgentReviewProposal first = agentReviewService.submitProposal(run.id(), proposal("a"));
    AgentReviewFeedback human =
        agentReviewService.appendHumanFeedback(
            human(first, "follow-up", FeedbackAction.REQUEST_REVISION, true, null, null));
    SubmitProposalRequest revised =
        changed(
            proposal("revision"),
            "Enregistrer",
            Category.OBVIOUS_ERROR,
            Readiness.READY,
            first.getId(),
            human.getId());
    AgentReviewProposal next = agentReviewService.submitProposal(run.id(), revised);
    assertEquals(first.getFindingId(), next.getFindingId());
    assertEquals(2, next.getProposalRevision());
    assertEquals(Disposition.SUPERSEDED, first.getDisposition());
    assertEquals(Disposition.OPEN, next.getDisposition());
    assertEquals(FeedbackAction.REQUEST_REVISION, human.getAction());
    AgentReviewFeedback response =
        agentReviewFeedbackRepository.findByRespondsToFeedbackId(human.getId()).orElseThrow();
    assertEquals(next.getId(), response.getResponseProposalId());
    assertEquals(next.getId(), agentReviewService.submitProposal(run.id(), revised).getId());
    assertEquals(2, storedFeedback.size());
    verify(tmTextUnitVariantRepository, never()).save(any());
  }

  @Test
  public void followupCannotMoveFindingAcrossTeamsOrReviewTypes() {
    AgentReviewProposal first = agentReviewService.submitProposal(run.id(), proposal("one"));
    AgentReviewFeedback human =
        agentReviewService.appendHumanFeedback(
            human(first, "follow", FeedbackAction.REQUEST_REVISION, true, null, null));
    CreateRunRequest request = create("another-run", "v1");
    RunView other =
        agentReviewService.createRun(
            new CreateRunRequest(
                request.requestKey(),
                "OTHER_REVIEW",
                request.teamId(),
                request.methodVersion(),
                request.configurationVersion(),
                request.groups(),
                request.inputManifestJson(),
                null,
                null,
                null));
    RunView claimed =
        agentReviewService.claimRun(other.id(), new ClaimRequest("other-worker", 0L, 300));
    claim = new Claim(claimed.claimOwner(), claimed.claimGeneration());
    SubmitProposalRequest revision =
        changed(
            proposal("revision"),
            "Again",
            Category.OBVIOUS_ERROR,
            Readiness.READY,
            first.getId(),
            human.getId());
    assertBad(() -> agentReviewService.submitProposal(other.id(), revision));
    ResponseRequest response =
        new ResponseRequest(
            claim,
            "response",
            human.getId(),
            FeedbackAction.CHALLENGE,
            "verifier",
            "Evidence",
            "{}");
    assertBad(() -> agentReviewService.respondToFeedback(other.id(), response));
    storedRuns.get(other.id()).setReviewType("TRANSLATION_QUALITY");
    storedRuns.get(other.id()).setTeamId(999L);
    assertBad(() -> agentReviewService.submitProposal(other.id(), revision));
    assertBad(() -> agentReviewService.respondToFeedback(other.id(), response));
    assertEquals(Disposition.FOLLOW_UP, first.getDisposition());
    assertEquals(1, storedFeedback.size());
  }

  @Test
  public void revisedProposalCannotSilentlyReopenResolvedFinding() {
    AgentReviewProposal first = agentReviewService.submitProposal(run.id(), proposal("a"));
    AgentReviewFeedback human =
        agentReviewService.appendHumanFeedback(
            human(first, "keep", FeedbackAction.KEEP_CURRENT, false, null, null));
    assertConflict(
        () ->
            agentReviewService.submitProposal(
                run.id(),
                changed(
                    proposal("revision"),
                    "Again",
                    Category.OBVIOUS_ERROR,
                    Readiness.READY,
                    first.getId(),
                    human.getId())));
  }

  @Test
  public void challengeIsSingleAppendOnlyResponseAndCannotOverrideHuman() {
    AgentReviewProposal proposal = agentReviewService.submitProposal(run.id(), proposal("a"));
    AgentReviewFeedback human =
        agentReviewService.appendHumanFeedback(
            human(proposal, "follow", FeedbackAction.REQUEST_REVISION, true, null, null));
    ResponseRequest challenge =
        new ResponseRequest(
            claim,
            "challenge",
            human.getId(),
            FeedbackAction.CHALLENGE,
            "verifier",
            "The screenshot confirms the noun refers to a file.",
            "{}");
    AgentReviewFeedback response = agentReviewService.respondToFeedback(run.id(), challenge);
    assertEquals(
        response.getId(), agentReviewService.respondToFeedback(run.id(), challenge).getId());
    assertEquals(FeedbackAction.REQUEST_REVISION, human.getAction());
    assertEquals(Disposition.FOLLOW_UP, proposal.getDisposition());
    assertConflict(
        () ->
            agentReviewService.respondToFeedback(
                run.id(),
                new ResponseRequest(
                    claim,
                    "again",
                    human.getId(),
                    FeedbackAction.CHALLENGE,
                    "verifier",
                    "More",
                    "{}")));
    assertEquals(2, storedFeedback.size());
    verify(tmTextUnitVariantRepository, never()).save(any());
  }

  @Test
  public void completedRespondingGroupRejectsNewRepliesButAcknowledgesSavedResponse() {
    AgentReviewProposal proposal = agentReviewService.submitProposal(run.id(), proposal("initial"));
    AgentReviewFeedback original =
        agentReviewService.appendHumanFeedback(
            human(proposal, "first-round", FeedbackAction.REQUEST_REVISION, true, null, null));
    RunView respondingRun = agentReviewService.createRun(create("responding-run", "v1"));
    RunView claimed =
        agentReviewService.claimRun(
            respondingRun.id(), new ClaimRequest("responding-worker", 0L, 300));
    claim = new Claim(claimed.claimOwner(), claimed.claimGeneration());
    ResponseRequest request =
        new ResponseRequest(
            claim,
            "first-reply",
            original.getId(),
            FeedbackAction.CHALLENGE,
            "verifier",
            "Please reconsider the screenshot evidence",
            "{}");
    AgentReviewFeedback response =
        agentReviewService.respondToFeedback(respondingRun.id(), request);
    String artifact =
        agentReviewService
            .uploadArtifact(
                respondingRun.id(), new ArtifactRequest(claim, "application/json", "e30="))
            .sha256();
    RunView completedGroup =
        agentReviewService.checkpoint(
            respondingRun.id(),
            new CheckpointRequest(
                claim, 0, "fr/settings", GroupStatus.COMPLETED, 1, artifact, null));
    AgentReviewFeedback nextRound =
        agentReviewService.appendHumanFeedback(
            human(proposal, "next-round", FeedbackAction.REQUEST_REVISION, true, null, null));

    assertEquals(RunStatus.RUNNING, completedGroup.status());
    assertEquals(
        response.getId(),
        agentReviewService.respondToFeedback(respondingRun.id(), request).getId());
    ResponseStatusException conflict =
        assertThrows(
            ResponseStatusException.class,
            () ->
                agentReviewService.respondToFeedback(
                    respondingRun.id(),
                    new ResponseRequest(
                        claim,
                        "next-reply",
                        nextRound.getId(),
                        FeedbackAction.CONTEXT_REQUEST,
                        "verifier",
                        "Need more context",
                        "{}")));
    assertEquals(409, conflict.getStatusCode().value());
    assertTrue(conflict.getReason().contains("Completed group"));
    assertEquals(3, storedFeedback.size());
    assertEquals(Disposition.FOLLOW_UP, proposal.getDisposition());
  }

  private CreateRunRequest create(String key, String method) {
    return new CreateRunRequest(
        key,
        "TRANSLATION_QUALITY",
        5L,
        method,
        "config-v1",
        List.of(group()),
        "{\"sourceVersion\":\"abc\"}",
        null,
        null,
        null);
  }

  private Group group() {
    return new Group("fr/settings", 2L, 3L, "settings", List.of(6L), "snapshot-v1");
  }

  private SubmitProposalRequest proposal(String key) {
    return new SubmitProposalRequest(
        claim,
        key,
        "fr/settings",
        6L,
        "Save",
        "Button",
        7L,
        "Ancien",
        "APPROVED",
        true,
        "Nouveau",
        Category.OBVIOUS_ERROR,
        Readiness.READY,
        "Meaning mismatch",
        "{}",
        "locale-fr",
        "verifier-fr",
        "Checked screen context",
        null,
        null,
        null);
  }

  private SubmitProposalRequest changed(
      SubmitProposalRequest p,
      String target,
      Category category,
      Readiness readiness,
      Long previous,
      Long respondsTo) {
    return new SubmitProposalRequest(
        p.claim(),
        p.submissionKey(),
        p.groupKey(),
        p.tmTextUnitId(),
        p.source(),
        p.sourceComment(),
        p.baselineVariantId(),
        p.baselineTarget(),
        p.baselineStatus(),
        p.baselineIncludedInLocalizedFile(),
        target,
        category,
        readiness,
        p.rationale(),
        p.evidenceJson(),
        p.producerIdentity(),
        p.verifierIdentity(),
        p.verificationRationale(),
        p.integrityDiagnostics(),
        previous,
        respondsTo);
  }

  private SubmitProposalRequest suspected(String key, String target) {
    return withVerification(
        changed(proposal(key), target, Category.OBVIOUS_ERROR, Readiness.SUSPECTED, null, null),
        null,
        null);
  }

  private SubmitProposalRequest withVerification(
      SubmitProposalRequest p, String verifier, String verification) {
    return new SubmitProposalRequest(
        p.claim(),
        p.submissionKey(),
        p.groupKey(),
        p.tmTextUnitId(),
        p.source(),
        p.sourceComment(),
        p.baselineVariantId(),
        p.baselineTarget(),
        p.baselineStatus(),
        p.baselineIncludedInLocalizedFile(),
        p.proposedTarget(),
        p.category(),
        p.readiness(),
        p.rationale(),
        p.evidenceJson(),
        p.producerIdentity(),
        verifier,
        verification,
        p.integrityDiagnostics(),
        p.previousProposalId(),
        p.respondsToFeedbackId(),
        p.concernKey());
  }

  private void assertSuspectedProposalRoundTrip(String target) {
    SubmitProposalRequest request = suspected("suspected", target);
    AgentReviewProposal saved = agentReviewService.submitProposal(run.id(), request);
    assertEquals(target, saved.getProposedTarget());
    assertEquals("locale-fr", saved.getProducerIdentity());
    assertNull(saved.getVerifierIdentity());
    assertNull(saved.getVerificationRationale());
    assertEquals(Readiness.SUSPECTED, saved.getReadiness());
    assertEquals(Category.OBVIOUS_ERROR, saved.getCategory());
    assertEquals("Ancien", saved.getBaselineTarget());
    assertEquals(Long.valueOf(7), saved.getBaselineVariantId());
    assertEquals(saved.getId(), agentReviewService.submitProposal(run.id(), request).getId());
    assertConflict(
        () ->
            agentReviewService.submitProposal(
                run.id(), suspected("suspected", target == null ? "" : null)));

    agentReviewService.linkProposal(saved.getId(), 40L, 50L, 60L);
    agentReviewService.linkProposal(saved.getId(), 40L, 50L, 60L);
    assertEquals(Disposition.ROUTED, saved.getDisposition());
    assertEquals(Long.valueOf(40), saved.getIncidentId());
    assertEquals(Long.valueOf(50), saved.getReviewProjectId());
    assertEquals(Long.valueOf(60), saved.getReviewProjectTextUnitId());
    assertTrue(storedFeedback.isEmpty());
    verify(agentReviewProposalRepository).saveAndFlush(any());
    verify(tmTextUnitVariantRepository, never()).save(any());
    verify(tmTextUnitRepository, never()).save(any());
  }

  private HumanFeedbackRequest human(
      AgentReviewProposal p,
      String key,
      FeedbackAction action,
      boolean followup,
      String target,
      Long variant) {
    return new HumanFeedbackRequest(
        key,
        p.getId(),
        p.getVersion(),
        action,
        null,
        null,
        null,
        followup,
        target,
        variant,
        "a".repeat(64));
  }

  private String upload(String value) {
    return agentReviewService
        .uploadArtifact(
            run.id(),
            new ArtifactRequest(
                claim,
                "application/json",
                Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8))))
        .sha256();
  }

  private void assertConflict(Runnable action) {
    assertEquals(
        409, assertThrows(ResponseStatusException.class, action::run).getStatusCode().value());
  }

  private void assertBad(Runnable action) {
    assertEquals(
        400, assertThrows(ResponseStatusException.class, action::run).getStatusCode().value());
  }
}
