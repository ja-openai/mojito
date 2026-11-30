package com.box.l10n.mojito.service.review;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TM;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.Team;
import com.box.l10n.mojito.entity.TeamUser;
import com.box.l10n.mojito.entity.TeamUserRole;
import com.box.l10n.mojito.entity.glossary.Glossary;
import com.box.l10n.mojito.entity.glossary.GlossaryTermEvidence;
import com.box.l10n.mojito.entity.glossary.GlossaryTermIndexLink;
import com.box.l10n.mojito.entity.glossary.GlossaryTermMetadata;
import com.box.l10n.mojito.entity.glossary.termindex.TermIndexCandidate;
import com.box.l10n.mojito.entity.glossary.termindex.TermIndexReview;
import com.box.l10n.mojito.entity.review.ReviewFeature;
import com.box.l10n.mojito.entity.review.ReviewProject;
import com.box.l10n.mojito.entity.review.ReviewProjectAssignmentEventType;
import com.box.l10n.mojito.entity.review.ReviewProjectAssignmentHistory;
import com.box.l10n.mojito.entity.review.ReviewProjectAssignmentWindowEndReason;
import com.box.l10n.mojito.entity.review.ReviewProjectRequest;
import com.box.l10n.mojito.entity.review.ReviewProjectRequestScreenshot;
import com.box.l10n.mojito.entity.review.ReviewProjectStatus;
import com.box.l10n.mojito.entity.review.ReviewProjectTerminologyPhase;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnit;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnitFeedback;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnitSuggestion;
import com.box.l10n.mojito.entity.review.ReviewProjectType;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.quartz.QuartzJobInfo;
import com.box.l10n.mojito.quartz.QuartzPollableTaskScheduler;
import com.box.l10n.mojito.service.WordCountService;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.glossary.GlossaryTermEvidenceRepository;
import com.box.l10n.mojito.service.glossary.GlossaryTermIndexCurationService;
import com.box.l10n.mojito.service.glossary.GlossaryTermIndexLinkRepository;
import com.box.l10n.mojito.service.glossary.GlossaryTermMetadataRepository;
import com.box.l10n.mojito.service.glossary.GlossaryTermService;
import com.box.l10n.mojito.service.glossary.TermIndexCandidateRepository;
import com.box.l10n.mojito.service.glossary.TermIndexOccurrenceRepository;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.security.user.UserRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.team.TeamRepository;
import com.box.l10n.mojito.service.team.TeamService;
import com.box.l10n.mojito.service.team.TeamSlackNotificationService;
import com.box.l10n.mojito.service.team.TeamUserRepository;
import com.box.l10n.mojito.service.tm.AddTMTextUnitCurrentVariantResult;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitIntegrityCheckService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import com.box.l10n.mojito.service.tm.search.StatusFilter;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcherParameters;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

public class ReviewProjectServiceTest {

  private final ReviewProjectRepository reviewProjectRepository =
      Mockito.mock(ReviewProjectRepository.class);
  private final ReviewProjectTextUnitRepository reviewProjectTextUnitRepository =
      Mockito.mock(ReviewProjectTextUnitRepository.class);
  private final ReviewProjectTextUnitDecisionRepository reviewProjectTextUnitDecisionRepository =
      Mockito.mock(ReviewProjectTextUnitDecisionRepository.class);
  private final ReviewProjectTextUnitSuggestionRepository
      reviewProjectTextUnitSuggestionRepository =
          Mockito.mock(ReviewProjectTextUnitSuggestionRepository.class);
  private final ReviewProjectTextUnitFeedbackRepository reviewProjectTextUnitFeedbackRepository =
      Mockito.mock(ReviewProjectTextUnitFeedbackRepository.class);
  private final ReviewProjectRequestRepository reviewProjectRequestRepository =
      Mockito.mock(ReviewProjectRequestRepository.class);
  private final ReviewProjectRequestScreenshotRepository reviewProjectRequestScreenshotRepository =
      Mockito.mock(ReviewProjectRequestScreenshotRepository.class);
  private final ReviewProjectRequestSlackThreadRepository
      reviewProjectRequestSlackThreadRepository =
          Mockito.mock(ReviewProjectRequestSlackThreadRepository.class);
  private final GlossaryTermMetadataRepository glossaryTermMetadataRepository =
      Mockito.mock(GlossaryTermMetadataRepository.class);
  private final GlossaryTermEvidenceRepository glossaryTermEvidenceRepository =
      Mockito.mock(GlossaryTermEvidenceRepository.class);
  private final GlossaryTermIndexCurationService glossaryTermIndexCurationService =
      Mockito.mock(GlossaryTermIndexCurationService.class);
  private final GlossaryTermIndexLinkRepository glossaryTermIndexLinkRepository =
      Mockito.mock(GlossaryTermIndexLinkRepository.class);
  private final TermIndexCandidateRepository termIndexCandidateRepository =
      Mockito.mock(TermIndexCandidateRepository.class);
  private final TermIndexOccurrenceRepository termIndexOccurrenceRepository =
      Mockito.mock(TermIndexOccurrenceRepository.class);
  private final GlossaryTermService glossaryTermService = Mockito.mock(GlossaryTermService.class);
  private final LocaleService localeService = Mockito.mock(LocaleService.class);
  private final TextUnitSearcher textUnitSearcher = Mockito.mock(TextUnitSearcher.class);
  private final TMTextUnitRepository tmTextUnitRepository =
      Mockito.mock(TMTextUnitRepository.class);
  private final TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository =
      Mockito.mock(TMTextUnitCurrentVariantRepository.class);
  private final TMService tmService = Mockito.mock(TMService.class);
  private final TMTextUnitRevisionService translationRevisions =
      Mockito.mock(TMTextUnitRevisionService.class);
  private final TMTextUnitIntegrityCheckService tmTextUnitIntegrityCheckService =
      Mockito.mock(TMTextUnitIntegrityCheckService.class);
  private final WordCountService wordCountService = Mockito.mock(WordCountService.class);
  private final UserService userService = Mockito.mock(UserService.class);
  private final UserRepository userRepository = Mockito.mock(UserRepository.class);
  private final TeamService teamService = Mockito.mock(TeamService.class);
  private final TeamRepository teamRepository = Mockito.mock(TeamRepository.class);
  private final TeamUserRepository teamUserRepository = Mockito.mock(TeamUserRepository.class);
  private final ReviewProjectAssignmentHistoryRepository reviewProjectAssignmentHistoryRepository =
      Mockito.mock(ReviewProjectAssignmentHistoryRepository.class);
  private final ReviewProjectAssignmentWindowRepository reviewProjectAssignmentWindowRepository =
      Mockito.mock(ReviewProjectAssignmentWindowRepository.class);
  private final ReviewProjectAssignmentWindowService reviewProjectAssignmentWindowService =
      Mockito.mock(ReviewProjectAssignmentWindowService.class);
  private final ReviewProjectTimeSpentStatService reviewProjectTimeSpentStatService =
      Mockito.mock(ReviewProjectTimeSpentStatService.class);
  private final TeamSlackNotificationService teamSlackNotificationService =
      Mockito.mock(TeamSlackNotificationService.class);
  private final ReviewProjectNotificationOutboxService notificationOutbox =
      Mockito.mock(ReviewProjectNotificationOutboxService.class);
  private final QuartzPollableTaskScheduler quartzPollableTaskScheduler =
      Mockito.mock(QuartzPollableTaskScheduler.class);
  private final ReviewFeatureRepository reviewFeatureRepository =
      Mockito.mock(ReviewFeatureRepository.class);
  private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
  private final EntityManager entityManager = Mockito.mock(EntityManager.class);

  private final com.box.l10n.mojito.service.review.feedback.ReviewFeedbackCaptureService
      reviewFeedbackCapture =
          Mockito.mock(
              com.box.l10n.mojito.service.review.feedback.ReviewFeedbackCaptureService.class);
  private ReviewProjectService reviewProjectService;
  private User currentUser;

  @Before
  public void setUp() {
    reviewProjectService =
        Mockito.spy(
            new ReviewProjectService(
                reviewProjectRepository,
                reviewProjectTextUnitRepository,
                reviewProjectTextUnitDecisionRepository,
                reviewProjectTextUnitSuggestionRepository,
                reviewProjectTextUnitFeedbackRepository,
                reviewProjectRequestRepository,
                reviewProjectRequestScreenshotRepository,
                reviewProjectRequestSlackThreadRepository,
                glossaryTermMetadataRepository,
                glossaryTermEvidenceRepository,
                glossaryTermIndexCurationService,
                glossaryTermIndexLinkRepository,
                termIndexCandidateRepository,
                termIndexOccurrenceRepository,
                glossaryTermService,
                localeService,
                textUnitSearcher,
                tmTextUnitRepository,
                tmTextUnitCurrentVariantRepository,
                tmService,
                tmTextUnitIntegrityCheckService,
                wordCountService,
                userService,
                userRepository,
                teamService,
                teamRepository,
                teamUserRepository,
                reviewProjectAssignmentHistoryRepository,
                reviewProjectAssignmentWindowRepository,
                reviewProjectAssignmentWindowService,
                reviewProjectTimeSpentStatService,
                teamSlackNotificationService,
                quartzPollableTaskScheduler,
                reviewFeatureRepository,
                meterRegistry,
                Mockito.mock(
                    com.box.l10n.mojito.service.agentreview.AgentReviewDecisionService.class),
                reviewFeedbackCapture,
                translationRevisions,
                notificationOutbox));
    ReflectionTestUtils.setField(reviewProjectService, "entityManager", entityManager);
    doReturn(null).when(reviewProjectService).getProjectDetail(anyLong());

    currentUser = user(99L, "admin");
    currentUser.setCanTranslateAllLocales(true);

    when(teamService.getCurrentUserIdOrThrow()).thenReturn(99L);
    when(userService.isCurrentUserAdmin()).thenReturn(true);
    when(userService.isCurrentUserAdminOrPm()).thenReturn(true);
    when(userService.isCurrentUserPm()).thenReturn(false);
    when(userService.isCurrentUserTranslator()).thenReturn(false);
    when(userRepository.findById(99L)).thenReturn(Optional.of(currentUser));
  }

  @Test
  public void currentTargetReadRegistersRevisionAndDoesNotRefreshAgainAfterOwnWrites() {
    TMTextUnit source = new TMTextUnit();
    source.setId(321L);
    TMTextUnitCurrentVariant current = new TMTextUnitCurrentVariant();
    TMTextUnitVariant variant = new TMTextUnitVariant();
    current.setTmTextUnitVariant(variant);
    when(translationRevisions.watch(321L, 14L)).thenReturn(true, false);
    when(tmTextUnitCurrentVariantRepository.findByLocale_IdAndTmTextUnit_Id(14L, 321L))
        .thenReturn(current);

    ReflectionTestUtils.invokeMethod(reviewProjectService, "watchCurrentVariant", source, 14L);
    ReflectionTestUtils.invokeMethod(reviewProjectService, "watchCurrentVariant", source, 14L);

    var order = inOrder(translationRevisions, tmTextUnitCurrentVariantRepository, entityManager);
    order.verify(translationRevisions).watch(321L, 14L);
    order.verify(tmTextUnitCurrentVariantRepository).findByLocale_IdAndTmTextUnit_Id(14L, 321L);
    order.verify(entityManager).refresh(current);
    order.verify(entityManager).refresh(variant);
    order.verify(translationRevisions).watch(321L, 14L);
    order.verify(tmTextUnitCurrentVariantRepository).findByLocale_IdAndTmTextUnit_Id(14L, 321L);
    verify(entityManager, times(1)).refresh(current);
    verify(entityManager, times(1)).refresh(variant);
    verify(entityManager, never()).lock(any(), any());
  }

  @Test
  public void updateProjectAssignmentDoesNotNotifyForPmOnlyReassignment() {
    Team team = team(7L);
    User previousPm = user(101L, "pm-a");
    User nextPm = user(102L, "pm-b");
    User translator = user(103L, "translator-a");
    ReviewProject project = project(11L, team, locale(13L, "fr-FR"), previousPm, translator);

    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team));
    when(userRepository.findById(102L)).thenReturn(Optional.of(nextPm));
    when(userRepository.findById(103L)).thenReturn(Optional.of(translator));
    when(teamService.isUserInTeamRole(7L, 102L, TeamUserRole.PM)).thenReturn(true);
    when(teamService.isUserInTeamRole(7L, 103L, TeamUserRole.TRANSLATOR)).thenReturn(true);

    reviewProjectService.updateProjectAssignment(11L, 7L, 102L, 103L, "pm only");

    verify(reviewProjectAssignmentHistoryRepository)
        .save(any(ReviewProjectAssignmentHistory.class));
    verify(teamSlackNotificationService, never())
        .sendReviewProjectAssignmentNotification(any(), any(), any());
  }

  @Test
  public void translatorCannotCloseIncompleteProject() {
    setCurrentUserRole(false, false, true);
    ReviewProject project = project(11L, team(7L), locale(13L, "fr-FR"), null, currentUser);
    project.setTextUnitCount(3);
    project.setDecidedCount(2L);
    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));

    try {
      reviewProjectService.updateProjectStatus(11L, ReviewProjectStatus.CLOSED, null);
      fail("Expected AccessDeniedException");
    } catch (AccessDeniedException exception) {
      assertEquals(
          "Translators can only close projects after they are 100% complete",
          exception.getMessage());
    }

    verify(reviewProjectRepository, never()).save(project);
  }

  @Test
  public void translatorCanCloseCompleteProject() {
    setCurrentUserRole(false, false, true);
    ReviewProject project = project(11L, team(7L), locale(13L, "fr-FR"), null, currentUser);
    project.setTextUnitCount(3);
    project.setDecidedCount(3L);
    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));

    reviewProjectService.updateProjectStatus(11L, ReviewProjectStatus.CLOSED, null);

    assertEquals(ReviewProjectStatus.CLOSED, project.getStatus());
    verify(reviewProjectRepository).save(project);
    verify(userService).checkUserCanEditLocale(13L);
    verify(reviewProjectAssignmentWindowService)
        .closeOpenWindow(project, ReviewProjectAssignmentWindowEndReason.PROJECT_CLOSED);
    verify(reviewProjectTimeSpentStatService)
        .computeProjectStats(eq(project), any(ZonedDateTime.class));
  }

  @Test
  public void pmCanCloseIncompleteProject() {
    setCurrentUserRole(false, true, false);
    currentUser.setCanTranslateAllLocales(false);
    ReviewProject project = project(11L, team(7L), locale(13L, "fr-FR"), currentUser, null);
    project.setTextUnitCount(3);
    project.setDecidedCount(2L);
    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));

    reviewProjectService.updateProjectStatus(11L, ReviewProjectStatus.CLOSED, null);

    assertEquals(ReviewProjectStatus.CLOSED, project.getStatus());
    verify(reviewProjectRepository).save(project);
    verify(userService, never()).checkUserCanEditLocale(anyLong());
  }

  @Test
  public void pmCanReopenTeamProjectWithoutTranslationLocaleAccess() {
    setCurrentUserRole(false, true, false);
    currentUser.setCanTranslateAllLocales(false);
    Team team = team(7L);
    User translator = user(103L, "translator-a");
    ReviewProject project = project(11L, team, locale(13L, "fr-FR"), null, translator);
    project.setStatus(ReviewProjectStatus.CLOSED);
    project.setCloseReason("Closed early");
    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));
    when(teamUserRepository.findByUserIdAndRole(99L, TeamUserRole.PM))
        .thenReturn(List.of(teamUser(team, currentUser, TeamUserRole.PM)));

    reviewProjectService.updateProjectStatus(11L, ReviewProjectStatus.OPEN, null);

    assertEquals(ReviewProjectStatus.OPEN, project.getStatus());
    assertNull(project.getCloseReason());
    verify(reviewProjectRepository).save(project);
    verify(userService, never()).checkUserCanEditLocale(anyLong());
    verify(reviewProjectAssignmentWindowService)
        .syncTranslatorAssignmentWindow(project, null, translator);
  }

  @Test
  public void pmCannotChangeStatusOfProjectOutsideTheirScope() {
    setCurrentUserRole(false, true, false);
    ReviewProject project = project(11L, team(7L), locale(13L, "fr-FR"), null, null);
    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));

    for (ReviewProjectStatus status : ReviewProjectStatus.values()) {
      assertThrows(
          AccessDeniedException.class,
          () -> reviewProjectService.updateProjectStatus(11L, status, null));
    }

    verify(reviewProjectRepository, never()).save(any());
  }

  @Test
  public void pmCanBatchCloseAndReopenAccessibleProjectsWithoutTranslationLocaleAccess() {
    setCurrentUserRole(false, true, false);
    currentUser.setCanTranslateAllLocales(false);
    Team team = team(7L);
    User translator = user(103L, "translator-a");
    ReviewProject assignedProject =
        project(11L, team(8L), locale(13L, "fr-FR"), currentUser, translator);
    assignedProject.setTextUnitCount(3);
    assignedProject.setDecidedCount(2L);
    ReviewProject teamProject = project(12L, team, locale(14L, "ja-JP"), null, translator);
    List<ReviewProject> projects = List.of(assignedProject, teamProject);
    when(reviewProjectRepository.findAllById(List.of(11L, 12L))).thenReturn(projects);
    when(teamUserRepository.findByUserIdAndRole(99L, TeamUserRole.PM))
        .thenReturn(List.of(teamUser(team, currentUser, TeamUserRole.PM)));

    assertEquals(
        2,
        reviewProjectService.adminBatchUpdateStatus(
            List.of(11L, 12L), ReviewProjectStatus.CLOSED, " Closed early "));
    InOrder closeLifecycle =
        inOrder(reviewProjectAssignmentWindowService, reviewProjectTimeSpentStatService);
    for (ReviewProject project : projects) {
      assertEquals(ReviewProjectStatus.CLOSED, project.getStatus());
      assertEquals("Closed early", project.getCloseReason());
      closeLifecycle
          .verify(reviewProjectAssignmentWindowService)
          .closeOpenWindow(project, ReviewProjectAssignmentWindowEndReason.PROJECT_CLOSED);
      closeLifecycle
          .verify(reviewProjectTimeSpentStatService)
          .computeProjectStats(eq(project), any(ZonedDateTime.class));
    }

    assertEquals(
        2,
        reviewProjectService.adminBatchUpdateStatus(
            List.of(11L, 12L), ReviewProjectStatus.OPEN, null));
    for (ReviewProject project : projects) {
      assertEquals(ReviewProjectStatus.OPEN, project.getStatus());
      assertNull(project.getCloseReason());
      verify(reviewProjectRepository, times(2)).save(project);
      verify(reviewProjectAssignmentWindowService)
          .syncTranslatorAssignmentWindow(project, null, translator);
    }
    verify(userService, never()).checkUserCanEditLocale(anyLong());
  }

  @Test
  public void batchStatusDoesNotRepeatLifecycleWhenStatusIsUnchanged() {
    ReviewProject openProject = project(11L, team(7L), locale(13L, "fr-FR"), null, currentUser);
    ReviewProject closedProject = project(12L, team(7L), locale(14L, "ja-JP"), null, currentUser);
    closedProject.setStatus(ReviewProjectStatus.CLOSED);
    closedProject.setCloseReason("Already completed");
    when(reviewProjectRepository.findAllById(List.of(11L))).thenReturn(List.of(openProject));
    when(reviewProjectRepository.findAllById(List.of(12L))).thenReturn(List.of(closedProject));

    reviewProjectService.adminBatchUpdateStatus(List.of(11L), ReviewProjectStatus.OPEN, null);
    reviewProjectService.adminBatchUpdateStatus(List.of(12L), ReviewProjectStatus.CLOSED, null);

    assertEquals(ReviewProjectStatus.OPEN, openProject.getStatus());
    assertNull(openProject.getCloseReason());
    assertEquals(ReviewProjectStatus.CLOSED, closedProject.getStatus());
    assertEquals("Already completed", closedProject.getCloseReason());
    verifyNoInteractions(reviewProjectAssignmentWindowService, reviewProjectTimeSpentStatService);
  }

  @Test
  public void pmBatchStatusChecksAllProjectsBeforeChangingAny() {
    setCurrentUserRole(false, true, false);
    ReviewProject accessible = project(11L, team(7L), locale(13L, "fr-FR"), currentUser, null);
    ReviewProject inaccessible = project(12L, team(8L), locale(13L, "fr-FR"), null, null);
    when(reviewProjectRepository.findAllById(List.of(11L, 12L)))
        .thenReturn(List.of(accessible, inaccessible));

    for (ReviewProjectStatus status : ReviewProjectStatus.values()) {
      assertThrows(
          AccessDeniedException.class,
          () -> reviewProjectService.adminBatchUpdateStatus(List.of(11L, 12L), status, null));
    }

    assertEquals(ReviewProjectStatus.OPEN, accessible.getStatus());
    assertEquals(ReviewProjectStatus.OPEN, inaccessible.getStatus());
    verify(reviewProjectRepository, never()).save(any());
    verifyNoInteractions(reviewProjectAssignmentWindowService, reviewProjectTimeSpentStatService);
  }

  @Test
  public void translatorCannotBatchChangeProjectStatus() {
    setCurrentUserRole(false, false, true);

    assertThrows(
        AccessDeniedException.class,
        () ->
            reviewProjectService.adminBatchUpdateStatus(
                List.of(11L), ReviewProjectStatus.CLOSED, null));

    verify(reviewProjectRepository, never()).findAllById(any());
  }

  @Test
  public void batchStatusRejectsMissingProjectsBeforeChangingAny() {
    ReviewProject openProject = project(11L, team(7L), locale(13L, "fr-FR"), null, currentUser);
    ReviewProject closedProject = project(12L, team(7L), locale(14L, "ja-JP"), null, currentUser);
    closedProject.setStatus(ReviewProjectStatus.CLOSED);
    closedProject.setCloseReason("Already completed");
    when(reviewProjectRepository.findAllById(List.of(11L, 12L, 13L)))
        .thenReturn(List.of(openProject, closedProject));

    for (ReviewProjectStatus status : ReviewProjectStatus.values()) {
      assertThrows(
          IllegalArgumentException.class,
          () -> reviewProjectService.adminBatchUpdateStatus(List.of(11L, 12L, 13L), status, null));
    }

    assertEquals(ReviewProjectStatus.OPEN, openProject.getStatus());
    assertEquals(ReviewProjectStatus.CLOSED, closedProject.getStatus());
    assertEquals("Already completed", closedProject.getCloseReason());
    verify(reviewProjectRepository, never()).save(any());
    verifyNoInteractions(reviewProjectAssignmentWindowService, reviewProjectTimeSpentStatService);
  }

  @Test
  public void batchStatusDeduplicatesProjectIdsBeforeCheckingCompleteness() {
    ReviewProject project = project(11L, team(7L), locale(13L, "fr-FR"), null, currentUser);
    when(reviewProjectRepository.findAllById(List.of(11L))).thenReturn(List.of(project));

    assertEquals(
        1,
        reviewProjectService.adminBatchUpdateStatus(
            List.of(11L, 11L), ReviewProjectStatus.CLOSED, "Completed"));

    assertEquals(ReviewProjectStatus.CLOSED, project.getStatus());
    verify(reviewProjectRepository).save(project);
  }

  @Test
  public void pmCannotDeleteProjectsOrRecomputeDecidedCounts() {
    setCurrentUserRole(false, true, false);

    assertThrows(
        AccessDeniedException.class,
        () -> reviewProjectService.adminBatchDeleteProjects(List.of(11L)));
    assertThrows(
        AccessDeniedException.class,
        () -> reviewProjectService.adminRecomputeRequestDecidedCounts(1L));
  }

  @Test
  public void pmCanExtendAssignedProjectDueDateWithoutTranslationLocaleAccess() {
    setCurrentUserRole(false, true, false);
    currentUser.setCanTranslateAllLocales(false);
    ReviewProject project = project(11L, team(7L), locale(13L, "fr-FR"), currentUser, null);
    ZonedDateTime originalDueDate = ZonedDateTime.parse("2026-09-29T17:00:00Z");
    project.setDueDate(originalDueDate);
    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));

    reviewProjectService.updateProjectDueDate(11L, originalDueDate.plusDays(2));

    assertEquals(originalDueDate.plusDays(2), project.getDueDate());
    verify(reviewProjectRepository).save(project);
    verify(reviewProjectRepository, never()).saveAll(any());
    verify(userService, never()).checkUserCanEditLocale(anyLong());
  }

  @Test
  public void pmCanExtendTeamProjectDueDateWithoutTranslationLocaleAccess() {
    setCurrentUserRole(false, true, false);
    currentUser.setCanTranslateAllLocales(false);
    Team team = team(7L);
    ReviewProject project = project(11L, team, locale(13L, "fr-FR"), null, null);
    ZonedDateTime originalDueDate = ZonedDateTime.parse("2026-09-29T17:00:00Z");
    project.setDueDate(originalDueDate);
    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));
    when(teamUserRepository.findByUserIdAndRole(99L, TeamUserRole.PM))
        .thenReturn(List.of(teamUser(team, currentUser, TeamUserRole.PM)));

    reviewProjectService.updateProjectDueDate(11L, originalDueDate.plusDays(2));

    assertEquals(originalDueDate.plusDays(2), project.getDueDate());
    verify(reviewProjectRepository).save(project);
    verify(userService, never()).checkUserCanEditLocale(anyLong());
  }

  @Test
  public void pmCannotExtendDueDateOfProjectOutsideTheirScope() {
    setCurrentUserRole(false, true, false);
    ReviewProject project = project(11L, team(7L), locale(13L, "fr-FR"), null, null);
    ZonedDateTime originalDueDate = ZonedDateTime.parse("2026-09-29T17:00:00Z");
    project.setDueDate(originalDueDate);
    when(reviewProjectRepository.findById(11L)).thenReturn(Optional.of(project));

    assertThrows(
        AccessDeniedException.class,
        () -> reviewProjectService.updateProjectDueDate(11L, originalDueDate.plusDays(2)));

    assertEquals(originalDueDate, project.getDueDate());
    verify(reviewProjectRepository, never()).save(any());
  }

  @Test
  public void updateProjectAssignmentNotifiesWhenTranslatorChanges() {
    Team team = team(7L);
    User pm = user(101L, "pm-a");
    User previousTranslator = user(103L, "translator-a");
    User nextTranslator = user(104L, "translator-b");
    ReviewProject project = project(12L, team, locale(14L, "ja-JP"), pm, previousTranslator);

    when(reviewProjectRepository.findById(12L)).thenReturn(Optional.of(project));
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team));
    when(userRepository.findById(101L)).thenReturn(Optional.of(pm));
    when(userRepository.findById(104L)).thenReturn(Optional.of(nextTranslator));
    when(teamService.isUserInTeamRole(7L, 101L, TeamUserRole.PM)).thenReturn(true);
    when(teamService.isUserInTeamRole(7L, 104L, TeamUserRole.TRANSLATOR)).thenReturn(true);

    reviewProjectService.updateProjectAssignment(12L, 7L, 101L, 104L, "translator change");

    verify(teamSlackNotificationService)
        .sendReviewProjectAssignmentNotification(
            project, ReviewProjectAssignmentEventType.REASSIGNED, "translator change");
  }

  @Test
  public void updateProjectAssignmentTranslatorCanClaimUnassignedProject() {
    setCurrentUserRole(false, false, true);
    Team team = team(7L);
    User pm = user(101L, "pm-a");
    ReviewProject project = project(13L, team, locale(15L, "fr-FR"), pm, null);

    when(reviewProjectRepository.findById(13L)).thenReturn(Optional.of(project));
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team));
    when(userRepository.findById(101L)).thenReturn(Optional.of(pm));
    when(teamUserRepository.findByUserIdAndRole(99L, TeamUserRole.TRANSLATOR))
        .thenReturn(List.of(teamUser(team, currentUser, TeamUserRole.TRANSLATOR)));
    when(teamService.isUserInTeamRole(7L, 101L, TeamUserRole.PM)).thenReturn(true);
    when(teamService.isUserInTeamRole(7L, 99L, TeamUserRole.TRANSLATOR)).thenReturn(true);

    reviewProjectService.updateProjectAssignment(13L, 7L, 101L, 99L, "claim");

    assertEquals(currentUser, project.getAssignedTranslatorUser());
    verify(reviewProjectAssignmentHistoryRepository)
        .save(any(ReviewProjectAssignmentHistory.class));
  }

  @Test
  public void claimProjectTranslatorAssignmentUsesCurrentUser() {
    setCurrentUserRole(false, false, true);
    Team team = team(7L);
    User pm = user(101L, "pm-a");
    ReviewProject project = project(16L, team, locale(18L, "fr-FR"), pm, null);

    when(reviewProjectRepository.findById(16L)).thenReturn(Optional.of(project));
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team));
    when(userRepository.findById(101L)).thenReturn(Optional.of(pm));
    when(teamUserRepository.findByUserIdAndRole(99L, TeamUserRole.TRANSLATOR))
        .thenReturn(List.of(teamUser(team, currentUser, TeamUserRole.TRANSLATOR)));
    when(teamService.isUserInTeamRole(7L, 101L, TeamUserRole.PM)).thenReturn(true);
    when(teamService.isUserInTeamRole(7L, 99L, TeamUserRole.TRANSLATOR)).thenReturn(true);

    reviewProjectService.claimProjectTranslatorAssignment(16L);

    assertEquals(currentUser, project.getAssignedTranslatorUser());
    verify(reviewProjectAssignmentHistoryRepository)
        .save(any(ReviewProjectAssignmentHistory.class));
  }

  @Test
  public void updateProjectAssignmentTranslatorCannotClaimAssignedProject() {
    setCurrentUserRole(false, false, true);
    Team team = team(7L);
    User pm = user(101L, "pm-a");
    User previousTranslator = user(103L, "translator-a");
    ReviewProject project = project(14L, team, locale(16L, "fr-FR"), pm, previousTranslator);

    when(reviewProjectRepository.findById(14L)).thenReturn(Optional.of(project));
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team));
    when(userRepository.findById(101L)).thenReturn(Optional.of(pm));
    when(teamUserRepository.findByUserIdAndRole(99L, TeamUserRole.TRANSLATOR))
        .thenReturn(List.of(teamUser(team, currentUser, TeamUserRole.TRANSLATOR)));

    try {
      reviewProjectService.updateProjectAssignment(14L, 7L, 101L, 99L, "steal");
      fail("Expected AccessDeniedException");
    } catch (AccessDeniedException e) {
      assertEquals("Translators can only claim unassigned projects", e.getMessage());
    }

    assertEquals(previousTranslator, project.getAssignedTranslatorUser());
    verify(reviewProjectRepository, never()).save(any(ReviewProject.class));
  }

  @Test
  public void updateProjectAssignmentTranslatorCanOnlyAssignThemselves() {
    setCurrentUserRole(false, false, true);
    Team team = team(7L);
    User pm = user(101L, "pm-a");
    User otherTranslator = user(104L, "translator-b");
    ReviewProject project = project(15L, team, locale(17L, "fr-FR"), pm, null);

    when(reviewProjectRepository.findById(15L)).thenReturn(Optional.of(project));
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team));
    when(userRepository.findById(101L)).thenReturn(Optional.of(pm));
    when(userRepository.findById(104L)).thenReturn(Optional.of(otherTranslator));
    when(teamUserRepository.findByUserIdAndRole(99L, TeamUserRole.TRANSLATOR))
        .thenReturn(List.of(teamUser(team, currentUser, TeamUserRole.TRANSLATOR)));

    try {
      reviewProjectService.updateProjectAssignment(15L, 7L, 101L, 104L, "assign other");
      fail("Expected AccessDeniedException");
    } catch (AccessDeniedException e) {
      assertEquals("Translators can only assign themselves", e.getMessage());
    }

    assertNull(project.getAssignedTranslatorUser());
    verify(reviewProjectRepository, never()).save(any(ReviewProject.class));
  }

  @Test
  public void pmCanUpdateRequestDetailsAndDueDatesWithoutTranslationLocaleAccess() {
    setCurrentUserRole(false, true, false);
    currentUser.setCanTranslateAllLocales(false);
    ReviewProjectRequest request = reviewProjectRequest(44L, "Catalog refresh");
    ReviewProject projectA = project(21L, team(7L), locale(31L, "fr-FR"), currentUser, null);
    ReviewProject projectB = project(22L, team(7L), locale(32L, "de-DE"), currentUser, null);
    projectA.setReviewProjectRequest(request);
    projectB.setReviewProjectRequest(request);
    ZonedDateTime dueDate = ZonedDateTime.parse("2026-10-15T12:00:00Z");
    when(reviewProjectRepository.findById(21L)).thenReturn(Optional.of(projectA));
    when(reviewProjectRepository.findByRequestIdWithAssignment(44L))
        .thenReturn(List.of(projectA, projectB));
    Mockito.doThrow(new AccessDeniedException("No translation locale access"))
        .when(userService)
        .checkUserCanEditLocale(anyLong());

    reviewProjectService.updateProjectRequest(
        21L, "Updated request", "Updated notes", null, dueDate, null, null, false);

    assertEquals("Updated request", request.getName());
    assertEquals("Updated notes", request.getNotes());
    assertEquals(dueDate, projectA.getDueDate());
    assertEquals(dueDate, projectB.getDueDate());
    verify(userService, never()).checkUserCanEditLocale(anyLong());
  }

  @Test
  public void pmCannotChangeRequestTeam() {
    setCurrentUserRole(false, true, false);
    ReviewProjectRequest request = reviewProjectRequest(44L, "Catalog refresh");
    ReviewProject project = project(21L, team(7L), locale(31L, "fr-FR"), currentUser, null);
    project.setReviewProjectRequest(request);
    when(reviewProjectRepository.findById(21L)).thenReturn(Optional.of(project));

    assertThrows(
        AccessDeniedException.class,
        () ->
            reviewProjectService.updateProjectRequest(
                21L, "Updated request", "notes", null, null, null, 8L, true));

    assertEquals("Catalog refresh", request.getName());
    verify(reviewProjectRequestRepository, never()).save(any());
  }

  @Test
  public void pmCannotUpdateAnInaccessibleRequest() {
    setCurrentUserRole(false, true, false);
    ReviewProjectRequest request = reviewProjectRequest(44L, "Catalog refresh");
    ReviewProject project = project(21L, team(7L), locale(31L, "fr-FR"), user(101L, "pm-a"), null);
    project.setReviewProjectRequest(request);
    when(reviewProjectRepository.findById(21L)).thenReturn(Optional.of(project));

    assertThrows(
        AccessDeniedException.class,
        () ->
            reviewProjectService.updateProjectRequest(
                21L, "Updated request", null, null, null, null, null, false));

    verify(reviewProjectRequestRepository, never()).save(any());
  }

  @Test
  public void updateProjectRequestTeamAppliesToAllProjectsAndClearsAssignees() {
    Team previousTeam = team(7L);
    Team nextTeam = team(8L);
    ReviewProjectRequest request = reviewProjectRequest(44L, "Catalog refresh");
    ReviewProject projectA =
        project(21L, previousTeam, locale(31L, "fr-FR"), user(101L, "pm-a"), null);
    ReviewProject projectB =
        project(
            22L,
            previousTeam,
            locale(32L, "de-DE"),
            user(102L, "pm-b"),
            user(103L, "translator-a"));
    projectA.setReviewProjectRequest(request);
    projectB.setReviewProjectRequest(request);

    when(reviewProjectRepository.findById(21L)).thenReturn(Optional.of(projectA));
    when(reviewProjectRepository.findByRequestIdWithAssignment(44L))
        .thenReturn(List.of(projectA, projectB));
    when(teamRepository.findByIdAndEnabledTrue(8L)).thenReturn(Optional.of(nextTeam));

    reviewProjectService.updateProjectRequest(
        21L, "Catalog refresh", "notes", null, null, List.of("updated-context.png"), 8L, true);

    assertEquals(nextTeam, projectA.getTeam());
    assertEquals(nextTeam, projectB.getTeam());
    assertNull(projectA.getAssignedPmUser());
    assertNull(projectB.getAssignedPmUser());
    assertNull(projectB.getAssignedTranslatorUser());
    verify(reviewProjectAssignmentHistoryRepository, times(2))
        .save(any(ReviewProjectAssignmentHistory.class));
    verify(teamSlackNotificationService)
        .sendReviewProjectRequestAssignmentNotification(request, List.of(projectA, projectB));
    var notificationOrder =
        inOrder(reviewProjectRequestScreenshotRepository, teamSlackNotificationService);
    notificationOrder
        .verify(reviewProjectRequestScreenshotRepository)
        .deleteByReviewProjectRequestId(44L);
    notificationOrder
        .verify(reviewProjectRequestScreenshotRepository)
        .save(any(ReviewProjectRequestScreenshot.class));
    notificationOrder
        .verify(teamSlackNotificationService)
        .sendReviewProjectRequestAssignmentNotification(request, List.of(projectA, projectB));
  }

  @Test
  public void updateRequestAssignedPmKeepsBatchNotification() {
    Team team = team(7L);
    ReviewProjectRequest request = reviewProjectRequest(44L, "Catalog refresh");
    User nextPm = user(202L, "pm-b");
    ReviewProject projectA = project(21L, team, locale(31L, "fr-FR"), user(101L, "pm-a"), null);
    ReviewProject projectB = project(22L, team, locale(32L, "de-DE"), user(101L, "pm-a"), null);
    projectA.setReviewProjectRequest(request);
    projectB.setReviewProjectRequest(request);

    when(reviewProjectRepository.findByRequestIdWithAssignment(44L))
        .thenReturn(List.of(projectA, projectB));
    when(userRepository.findById(202L)).thenReturn(Optional.of(nextPm));
    when(teamService.isUserInTeamRole(7L, 202L, TeamUserRole.PM)).thenReturn(true);

    reviewProjectService.updateRequestAssignedPm(44L, 202L, "batch pm change");

    verify(reviewProjectAssignmentHistoryRepository, times(2))
        .save(any(ReviewProjectAssignmentHistory.class));
    verify(teamSlackNotificationService)
        .sendReviewProjectRequestAssignmentNotification(request, List.of(projectA, projectB));
  }

  @Test
  public void updateRequestAssignedPmAllowsTranslatorDeciderForTerminologyRequests() {
    Team team = team(7L);
    ReviewProjectRequest request = reviewProjectRequest(44L, "Terminology source review");
    User decider = user(202L, "translator-decider");
    ReviewProject projectA = project(21L, team, locale(31L, "en"), null, user(103L, "advisor-a"));
    ReviewProject projectB = project(22L, team, locale(31L, "en"), null, user(104L, "advisor-b"));
    projectA.setType(ReviewProjectType.TERMINOLOGY);
    projectB.setType(ReviewProjectType.TERMINOLOGY);
    projectA.setReviewProjectRequest(request);
    projectB.setReviewProjectRequest(request);

    when(reviewProjectRepository.findByRequestIdWithAssignment(44L))
        .thenReturn(List.of(projectA, projectB));
    when(userRepository.findById(202L)).thenReturn(Optional.of(decider));
    when(teamService.isUserInTeamRole(7L, 202L, TeamUserRole.PM)).thenReturn(false);
    when(teamService.isUserInTeamRole(7L, 202L, TeamUserRole.TRANSLATOR)).thenReturn(true);

    reviewProjectService.updateRequestAssignedPm(44L, 202L, "decider change");

    assertEquals(decider, projectA.getAssignedPmUser());
    assertEquals(decider, projectB.getAssignedPmUser());
    verify(teamSlackNotificationService)
        .sendReviewProjectRequestAssignmentNotification(request, List.of(projectA, projectB));
  }

  @Test
  public void updateProjectAssignmentAllowsTranslatorDeciderForTerminologyProject() {
    Team team = team(7L);
    User decider = user(202L, "translator-decider");
    User advisor = user(103L, "advisor-a");
    ReviewProject project = project(21L, team, locale(31L, "en"), null, advisor);
    project.setType(ReviewProjectType.TERMINOLOGY);

    when(reviewProjectRepository.findById(21L)).thenReturn(Optional.of(project));
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team));
    when(userRepository.findById(202L)).thenReturn(Optional.of(decider));
    when(userRepository.findById(103L)).thenReturn(Optional.of(advisor));
    when(teamService.isUserInTeamRole(7L, 202L, TeamUserRole.PM)).thenReturn(false);
    when(teamService.isUserInTeamRole(7L, 202L, TeamUserRole.TRANSLATOR)).thenReturn(true);
    when(teamService.isUserInTeamRole(7L, 103L, TeamUserRole.TRANSLATOR)).thenReturn(true);

    reviewProjectService.updateProjectAssignment(21L, 7L, 202L, 103L, "decider change");

    assertEquals(decider, project.getAssignedPmUser());
    verify(reviewProjectAssignmentHistoryRepository)
        .save(any(ReviewProjectAssignmentHistory.class));
  }

  @Test
  public void adminBatchDeleteProjectsDeletesOrphanRequestSlackThreads() {
    when(reviewProjectRepository.findRequestIdsByProjectIds(List.of(11L, 12L)))
        .thenReturn(List.of(44L));
    when(reviewProjectRepository.deleteByProjectIds(List.of(11L, 12L))).thenReturn(2);
    when(reviewProjectRequestRepository.findOrphanRequestIds(List.of(44L)))
        .thenReturn(List.of(44L));

    reviewProjectService.adminBatchDeleteProjects(List.of(11L, 12L));

    verify(reviewProjectAssignmentHistoryRepository).deleteByReviewProjectIds(List.of(11L, 12L));
    verify(reviewProjectTimeSpentStatService).deleteByReviewProjectIds(List.of(11L, 12L));
    verify(reviewProjectAssignmentWindowRepository).deleteByReviewProjectIds(List.of(11L, 12L));
    verify(reviewProjectTextUnitDecisionRepository).deleteByReviewProjectIds(List.of(11L, 12L));
    verify(reviewProjectTextUnitFeedbackRepository).deleteByReviewProjectIds(List.of(11L, 12L));
    verify(reviewProjectTextUnitRepository).deleteByReviewProjectIds(List.of(11L, 12L));
    InOrder deleteOrder =
        Mockito.inOrder(
            reviewProjectTimeSpentStatService,
            reviewProjectAssignmentWindowRepository,
            reviewProjectRepository);
    deleteOrder
        .verify(reviewProjectTimeSpentStatService)
        .deleteByReviewProjectIds(List.of(11L, 12L));
    deleteOrder
        .verify(reviewProjectAssignmentWindowRepository)
        .deleteByReviewProjectIds(List.of(11L, 12L));
    deleteOrder.verify(reviewProjectRepository).deleteByProjectIds(List.of(11L, 12L));
    verify(reviewProjectRequestScreenshotRepository).deleteByReviewProjectRequestIdIn(List.of(44L));
    verify(reviewProjectRequestSlackThreadRepository)
        .deleteByReviewProjectRequestIdIn(List.of(44L));
    verify(reviewProjectRequestRepository).deleteAllById(List.of(44L));
  }

  @Test
  public void adminRecomputeRequestDecidedCountsDelegatesToRepository() {
    when(reviewProjectRepository.recomputeDecidedCountsByRequestId(44L)).thenReturn(2);

    int affected = reviewProjectService.adminRecomputeRequestDecidedCounts(44L);

    assertEquals(2, affected);
    verify(reviewProjectRepository).recomputeDecidedCountsByRequestId(44L);
  }

  @Test
  public void createReviewProjectRequestSplitsSelectedTextUnitsBySourceWords() {
    assertManualProjectWordCounts("textUnits", 5, List.of(5, 7, 2));
  }

  @Test
  public void createReviewProjectRequestSplitsRepositoryScopeBySourceWords() {
    assertManualProjectWordCounts("repositories", 5, List.of(5, 7, 2));
  }

  @Test
  public void createReviewProjectRequestSplitsReviewFeatureBySourceWords() {
    assertManualProjectWordCounts("feature", 5, List.of(5, 7, 2));
  }

  @Test
  public void createReviewProjectRequestWithoutWordLimitKeepsOneProjectPerLocale() {
    assertManualProjectWordCounts("textUnits", null, List.of(14));
  }

  @Test
  public void createTerminologyCleanupUsesTranslationReview() {
    assertManualProjectWordCounts(
        "textUnits", null, List.of(14), ReviewProjectType.TERMINOLOGY_CLEANUP);
  }

  @Test
  public void createReviewProjectRequestAsyncPreservesWordLimit() {
    reviewProjectService.createReviewProjectRequestAsync(manualWordLimitRequest("textUnits", 5));

    ArgumentCaptor<QuartzJobInfo> jobCaptor = ArgumentCaptor.forClass(QuartzJobInfo.class);
    verify(quartzPollableTaskScheduler).scheduleJob(jobCaptor.capture());
    CreateReviewProjectRequestCommand command =
        (CreateReviewProjectRequestCommand) jobCaptor.getValue().getInput();
    assertEquals(Integer.valueOf(5), command.maxWordCountPerProject());
    assertEquals(Long.valueOf(99L), command.requestedByUserId());
  }

  @Test
  public void createReviewProjectRequestRejectsNonPositiveWordLimit() {
    for (int wordLimit : List.of(0, -1)) {
      IllegalArgumentException error =
          assertThrows(
              IllegalArgumentException.class, () -> manualWordLimitRequest("textUnits", wordLimit));
      assertEquals("maxWordCountPerProject must be positive", error.getMessage());
    }
  }

  private void assertManualProjectWordCounts(
      String scope, Integer wordLimit, List<Integer> expectedWordCounts) {
    assertManualProjectWordCounts(scope, wordLimit, expectedWordCounts, ReviewProjectType.NORMAL);
  }

  private void assertManualProjectWordCounts(
      String scope, Integer wordLimit, List<Integer> expectedWordCounts, ReviewProjectType type) {
    Locale locale = locale(41L, "ar");
    when(localeService.findByBcp47Tag("ar")).thenReturn(locale);
    when(localeService.findByBcp47Tag("fr")).thenReturn(locale(42L, "fr"));
    when(reviewFeatureRepository.findByIdWithRepositories(51L))
        .thenReturn(Optional.of(reviewFeature(51L, "Feature", repository(71L))));
    List<TextUnitDTO> candidates =
        List.of(
            wordCountCandidate(1001L, "one two", 2),
            wordCountCandidate(1002L, "one two three", 3),
            wordCountCandidate(1003L, "one two three four five six seven", 7),
            wordCountCandidate(1004L, "eight nine", 2),
            wordCountCandidate(1005L, "already covered", 2));
    when(textUnitSearcher.search(any(TextUnitSearcherParameters.class)))
        .thenAnswer(
            invocation -> {
              TextUnitSearcherParameters parameters = invocation.getArgument(0);
              return parameters.getLocaleId().equals(41L) ? candidates : List.of();
            });
    when(reviewProjectTextUnitRepository
            .findTmTextUnitIdsByReviewProjectStatusAndLocaleIdAndTmTextUnitIds(
                eq(ReviewProjectStatus.OPEN), eq(41L), any()))
        .thenReturn(List.of(1005L));
    when(reviewProjectRequestRepository.save(any(ReviewProjectRequest.class)))
        .thenAnswer(
            invocation -> {
              ReviewProjectRequest request = invocation.getArgument(0);
              request.setId(44L);
              return request;
            });
    long[] nextProjectId = {12L};
    when(reviewProjectRepository.save(any(ReviewProject.class)))
        .thenAnswer(
            invocation -> {
              ReviewProject project = invocation.getArgument(0);
              project.setId(nextProjectId[0]++);
              return project;
            });

    CreateReviewProjectRequestResult result =
        reviewProjectService.createReviewProjectRequest(
            manualWordLimitRequest(scope, wordLimit, type));

    assertEquals(expectedWordCounts.size(), result.projectIds().size());
    assertEquals(2, result.requestedLocaleCount());
    assertEquals(1, result.createdLocaleCount());
    assertEquals(1, result.skippedLocaleCount());
    assertEquals(0, result.erroredLocaleCount());
    assertEquals(4, result.localeResults().get(0).textUnitCount());
    assertEquals(expectedWordCounts.size(), result.localeResults().get(0).projectCount());
    assertEquals("Manual review", result.requestName());
    verify(notificationOutbox).enqueue(44L);
    verifyNoInteractions(teamSlackNotificationService);
    ArgumentCaptor<ReviewProject> projects = ArgumentCaptor.forClass(ReviewProject.class);
    verify(reviewProjectRepository, times(expectedWordCounts.size())).save(projects.capture());
    assertEquals(
        expectedWordCounts,
        projects.getAllValues().stream().map(ReviewProject::getWordCount).toList());
    for (ReviewProject project : projects.getAllValues()) {
      assertEquals(Long.valueOf(44L), project.getReviewProjectRequest().getId());
      assertEquals("ar", project.getLocale().getBcp47Tag());
      assertEquals(type, project.getType());
      assertNull(project.getTerminologyPhase());
      assertNull(project.getAssignedTranslatorUser());
    }
    ArgumentCaptor<ReviewProjectTextUnit> textUnits =
        ArgumentCaptor.forClass(ReviewProjectTextUnit.class);
    verify(reviewProjectTextUnitRepository, times(4)).save(textUnits.capture());
    assertEquals(
        List.of(1001L, 1002L, 1003L, 1004L),
        textUnits.getAllValues().stream().map(unit -> unit.getTmTextUnit().getId()).toList());
  }

  @Test
  public void snapshotReviewPersistsExactVariantsWithoutCurrentSearchOrSynchronousNotification() {
    Locale locale = locale(41L, "fr");
    TMTextUnit source = new TMTextUnit();
    source.setId(1001L);
    source.setContent("Example source");
    TMTextUnitVariant variant = new TMTextUnitVariant();
    variant.setId(2001L);
    variant.setTmTextUnit(source);
    variant.setLocale(locale);
    when(entityManager.find(Locale.class, 41L)).thenReturn(locale);
    when(entityManager.find(TMTextUnitVariant.class, 2001L)).thenReturn(variant);
    when(entityManager.getReference(TMTextUnit.class, 1001L)).thenReturn(source);
    when(entityManager.getReference(TMTextUnitVariant.class, 2001L)).thenReturn(variant);
    when(wordCountService.getEnglishWordCount("Example source")).thenReturn(2);
    when(reviewProjectRequestRepository.save(any(ReviewProjectRequest.class)))
        .thenAnswer(
            invocation -> {
              ReviewProjectRequest request = invocation.getArgument(0);
              request.setId(44L);
              return request;
            });
    when(reviewProjectRepository.save(any(ReviewProject.class)))
        .thenAnswer(
            invocation -> {
              ReviewProject project = invocation.getArgument(0);
              project.setId(12L);
              return project;
            });

    var result =
        inTransaction(
            () ->
                reviewProjectService.createSnapshotReviewProject(
                    "Source refresh",
                    41L,
                    null,
                    ZonedDateTime.parse("2027-01-10T12:00:00Z"),
                    false,
                    99L,
                    List.of(new ReviewProjectService.ReviewSnapshot(1001L, 2001L))));

    assertEquals(Long.valueOf(44L), result.requestId());
    assertEquals(List.of(12L), result.projectIds());
    var rows = ArgumentCaptor.forClass(ReviewProjectTextUnit.class);
    verify(reviewProjectTextUnitRepository).save(rows.capture());
    assertEquals(Long.valueOf(1001L), rows.getValue().getTmTextUnit().getId());
    assertEquals(Long.valueOf(2001L), rows.getValue().getTmTextUnitVariant().getId());
    verifyNoInteractions(
        textUnitSearcher,
        tmTextUnitCurrentVariantRepository,
        teamSlackNotificationService,
        notificationOutbox);
  }

  @Test
  public void snapshotReviewRejectsVariantFromAnotherSourceBeforeCreatingRows() {
    Locale locale = locale(41L, "fr");
    TMTextUnit source = new TMTextUnit();
    source.setId(1002L);
    TMTextUnitVariant variant = new TMTextUnitVariant();
    variant.setId(2001L);
    variant.setTmTextUnit(source);
    variant.setLocale(locale);
    when(entityManager.find(Locale.class, 41L)).thenReturn(locale);
    when(entityManager.find(TMTextUnitVariant.class, 2001L)).thenReturn(variant);

    assertThrows(
        IllegalStateException.class,
        () ->
            inTransaction(
                () ->
                    reviewProjectService.createSnapshotReviewProject(
                        "Source refresh",
                        41L,
                        null,
                        ZonedDateTime.parse("2027-01-10T12:00:00Z"),
                        false,
                        99L,
                        List.of(new ReviewProjectService.ReviewSnapshot(1001L, 2001L)))));

    verifyNoInteractions(
        reviewProjectRequestRepository,
        reviewProjectRepository,
        reviewProjectTextUnitRepository,
        teamSlackNotificationService);
  }

  private TextUnitDTO wordCountCandidate(Long id, String source, int wordCount) {
    TextUnitDTO candidate = new TextUnitDTO();
    candidate.setTmTextUnitId(id);
    candidate.setSource(source);
    TMTextUnit textUnit = new TMTextUnit();
    textUnit.setId(id);
    when(entityManager.getReference(TMTextUnit.class, id)).thenReturn(textUnit);
    when(wordCountService.getEnglishWordCount(source)).thenReturn(wordCount);
    return candidate;
  }

  private CreateReviewProjectRequestCommand manualWordLimitRequest(
      String scope, Integer wordLimit) {
    return manualWordLimitRequest(scope, wordLimit, ReviewProjectType.NORMAL);
  }

  private CreateReviewProjectRequestCommand manualWordLimitRequest(
      String scope, Integer wordLimit, ReviewProjectType type) {
    return new CreateReviewProjectRequestCommand(
        List.of("ar", "fr"),
        null,
        "textUnits".equals(scope) ? List.of(1001L, 1002L, 1003L, 1004L, 1005L) : null,
        "feature".equals(scope) ? 51L : null,
        "repositories".equals(scope) ? List.of(71L) : null,
        StatusFilter.REVIEW_NEEDED,
        true,
        type,
        ZonedDateTime.parse("2026-03-30T12:00:00Z"),
        List.of(),
        "Manual review",
        null,
        false,
        99L,
        null,
        wordLimit);
  }

  @Test
  public void createReviewProjectRequestFiltersSelectedTextUnitsByStatus() {
    Locale locale = locale(41L, "ar");
    when(localeService.findByBcp47Tag("ar")).thenReturn(locale);
    when(textUnitSearcher.search(any(TextUnitSearcherParameters.class))).thenReturn(List.of());

    reviewProjectService.createReviewProjectRequest(
        new CreateReviewProjectRequestCommand(
            List.of("ar"),
            null,
            List.of(1001L, 1002L),
            null,
            StatusFilter.NOT_ACCEPTED,
            false,
            ReviewProjectType.NORMAL,
            ZonedDateTime.parse("2026-03-30T12:00:00Z"),
            List.of(),
            "Manual selected ids",
            null,
            true,
            99L,
            null));

    ArgumentCaptor<TextUnitSearcherParameters> parametersCaptor =
        ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(textUnitSearcher).search(parametersCaptor.capture());
    assertEquals(StatusFilter.NOT_ACCEPTED, parametersCaptor.getValue().getStatusFilter());
    assertEquals(List.of(1001L, 1002L), parametersCaptor.getValue().getTmTextUnitIds());
    verifyNoInteractions(notificationOutbox, teamSlackNotificationService);
  }

  @Test
  public void createReviewProjectRequestSearchesSelectedRepositories() {
    Locale locale = locale(41L, "ar");
    when(localeService.findByBcp47Tag("ar")).thenReturn(locale);
    when(textUnitSearcher.search(any(TextUnitSearcherParameters.class))).thenReturn(List.of());

    reviewProjectService.createReviewProjectRequest(
        new CreateReviewProjectRequestCommand(
            List.of("ar"),
            null,
            null,
            null,
            List.of(71L, 72L, 71L),
            null,
            false,
            ReviewProjectType.NORMAL,
            ZonedDateTime.parse("2026-03-30T12:00:00Z"),
            List.of(),
            "Manual repositories",
            null,
            true,
            99L,
            null));

    ArgumentCaptor<TextUnitSearcherParameters> parametersCaptor =
        ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(textUnitSearcher).search(parametersCaptor.capture());
    assertEquals(StatusFilter.REVIEW_NEEDED, parametersCaptor.getValue().getStatusFilter());
    assertEquals(List.of(71L, 72L), parametersCaptor.getValue().getRepositoryIds());
  }

  @Test
  public void createReviewProjectRequestUsesSourceTextUnitsForTerminologyProjects() {
    Locale locale = locale(41L, "en");
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(1001L);
    tmTextUnit.setName("term.acme");
    tmTextUnit.setContent("Acme");
    tmTextUnit.setComment("Brand term");

    when(localeService.findByBcp47Tag("en")).thenReturn(locale);
    when(tmTextUnitRepository.findByIdIn(List.of(1001L))).thenReturn(List.of(tmTextUnit));
    when(entityManager.getReference(TMTextUnit.class, 1001L)).thenReturn(tmTextUnit);
    when(reviewProjectRequestRepository.save(any(ReviewProjectRequest.class)))
        .thenAnswer(
            invocation -> {
              ReviewProjectRequest request = invocation.getArgument(0);
              request.setId(44L);
              return request;
            });
    when(reviewProjectRepository.save(any(ReviewProject.class)))
        .thenAnswer(
            invocation -> {
              ReviewProject project = invocation.getArgument(0);
              project.setId(12L);
              return project;
            });
    when(wordCountService.getEnglishWordCount("Acme")).thenReturn(1);

    CreateReviewProjectRequestResult result =
        reviewProjectService.createReviewProjectRequest(
            new CreateReviewProjectRequestCommand(
                List.of("en"),
                null,
                List.of(1001L),
                null,
                StatusFilter.ALL,
                false,
                ReviewProjectType.TERMINOLOGY,
                ZonedDateTime.parse("2026-03-30T12:00:00Z"),
                List.of(),
                "Terminology source review",
                null,
                false,
                99L,
                null));

    assertEquals(List.of(12L), result.projectIds());
    assertEquals(1, result.createdLocaleCount());
    verify(textUnitSearcher, never()).search(any(TextUnitSearcherParameters.class));
    verify(reviewProjectTextUnitRepository).save(any(ReviewProjectTextUnit.class));
  }

  @Test
  public void createReviewProjectRequestCreatesTerminologyPhaseProjects() {
    assertTerminologyPhaseProjects(null, 2);
  }

  @Test
  public void createReviewProjectRequestPreservesTerminologyPhasesForEveryChunk() {
    assertTerminologyPhaseProjects(1, 4);
  }

  private void assertTerminologyPhaseProjects(Integer wordLimit, int projectCount) {
    Team team = team(7L);
    Locale locale = locale(41L, "en");
    User defaultPm = user(101L, "default-pm");
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(1001L);
    tmTextUnit.setName("term.acme");
    tmTextUnit.setContent("Acme");
    tmTextUnit.setComment("Brand term");
    TMTextUnit secondTextUnit = new TMTextUnit();
    secondTextUnit.setId(1002L);
    secondTextUnit.setContent("Example");
    ZonedDateTime specialistDueDate = ZonedDateTime.parse("2026-03-30T12:00:00Z");
    ZonedDateTime pmDueDate = ZonedDateTime.parse("2026-03-31T12:00:00Z");

    when(localeService.findByBcp47Tag("en")).thenReturn(locale);
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team));
    when(teamService.getPmPool(7L)).thenReturn(List.of(101L));
    when(userRepository.findById(101L)).thenReturn(Optional.of(defaultPm));
    when(tmTextUnitRepository.findByIdIn(List.of(1001L, 1002L)))
        .thenReturn(List.of(tmTextUnit, secondTextUnit));
    when(entityManager.getReference(TMTextUnit.class, 1001L)).thenReturn(tmTextUnit);
    when(entityManager.getReference(TMTextUnit.class, 1002L)).thenReturn(secondTextUnit);
    when(reviewProjectRequestRepository.save(any(ReviewProjectRequest.class)))
        .thenAnswer(
            invocation -> {
              ReviewProjectRequest request = invocation.getArgument(0);
              request.setId(44L);
              return request;
            });
    long[] nextProjectId = {12L};
    when(reviewProjectRepository.save(any(ReviewProject.class)))
        .thenAnswer(
            invocation -> {
              ReviewProject project = invocation.getArgument(0);
              project.setId(nextProjectId[0]++);
              return project;
            });
    when(wordCountService.getEnglishWordCount("Acme")).thenReturn(1);
    when(wordCountService.getEnglishWordCount("Example")).thenReturn(1);

    CreateReviewProjectRequestResult result =
        reviewProjectService.createReviewProjectRequest(
            new CreateReviewProjectRequestCommand(
                List.of("en"),
                null,
                List.of(1001L, 1002L),
                null,
                null,
                StatusFilter.ALL,
                false,
                ReviewProjectType.TERMINOLOGY,
                specialistDueDate,
                List.of(),
                "Terminology source review",
                7L,
                false,
                99L,
                List.of(
                    new CreateReviewProjectRequestCommand.ProjectSpec(
                        ReviewProjectTerminologyPhase.SPECIALIST_INPUT,
                        specialistDueDate,
                        null,
                        null),
                    new CreateReviewProjectRequestCommand.ProjectSpec(
                        ReviewProjectTerminologyPhase.PM_RESOLUTION, pmDueDate, null, null)),
                wordLimit));

    assertEquals(projectCount, result.projectIds().size());
    assertEquals(1, result.createdLocaleCount());
    assertEquals(projectCount, result.localeResults().get(0).projectCount());
    ArgumentCaptor<ReviewProject> projectCaptor = ArgumentCaptor.forClass(ReviewProject.class);
    verify(reviewProjectRepository, times(projectCount)).save(projectCaptor.capture());
    for (int index = 0; index < projectCount; index += 2) {
      ReviewProject specialist = projectCaptor.getAllValues().get(index);
      ReviewProject pm = projectCaptor.getAllValues().get(index + 1);
      assertEquals(
          ReviewProjectTerminologyPhase.SPECIALIST_INPUT, specialist.getTerminologyPhase());
      assertEquals(specialistDueDate, specialist.getDueDate());
      assertNull(specialist.getAssignedPmUser());
      assertEquals(ReviewProjectTerminologyPhase.PM_RESOLUTION, pm.getTerminologyPhase());
      assertEquals(pmDueDate, pm.getDueDate());
      assertNull(pm.getAssignedPmUser());
    }
    verify(reviewProjectTextUnitRepository, times(4)).save(any(ReviewProjectTextUnit.class));
  }

  @Test
  public void createReviewProjectRequestUsesExplicitStatusFilterForReviewFeature() {
    Locale locale = locale(42L, "am");
    when(localeService.findByBcp47Tag("am")).thenReturn(locale);
    when(textUnitSearcher.search(any(TextUnitSearcherParameters.class))).thenReturn(List.of());
    when(reviewFeatureRepository.findByIdWithRepositories(51L))
        .thenReturn(Optional.of(reviewFeature(51L, "Feature A", repository(71L))));

    reviewProjectService.createReviewProjectRequest(
        new CreateReviewProjectRequestCommand(
            List.of("am"),
            null,
            null,
            51L,
            StatusFilter.APPROVED_AND_NOT_REJECTED,
            false,
            ReviewProjectType.NORMAL,
            ZonedDateTime.parse("2026-03-30T12:00:00Z"),
            List.of(),
            "Manual feature",
            null,
            true,
            99L,
            null));

    ArgumentCaptor<TextUnitSearcherParameters> parametersCaptor =
        ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(textUnitSearcher).search(parametersCaptor.capture());
    assertEquals(
        StatusFilter.APPROVED_AND_NOT_REJECTED, parametersCaptor.getValue().getStatusFilter());
  }

  @Test
  public void createReviewProjectRequestDefaultsReviewFeatureStatusFilterToReviewNeeded() {
    Locale locale = locale(43L, "fr-FR");
    when(localeService.findByBcp47Tag("fr-FR")).thenReturn(locale);
    when(textUnitSearcher.search(any(TextUnitSearcherParameters.class))).thenReturn(List.of());
    when(reviewFeatureRepository.findByIdWithRepositories(52L))
        .thenReturn(Optional.of(reviewFeature(52L, "Feature B", repository(72L))));

    reviewProjectService.createReviewProjectRequest(
        new CreateReviewProjectRequestCommand(
            List.of("fr-FR"),
            null,
            null,
            52L,
            null,
            false,
            ReviewProjectType.NORMAL,
            ZonedDateTime.parse("2026-03-30T12:00:00Z"),
            List.of(),
            "Manual feature default",
            null,
            true,
            99L,
            null));

    ArgumentCaptor<TextUnitSearcherParameters> parametersCaptor =
        ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(textUnitSearcher).search(parametersCaptor.capture());
    assertEquals(StatusFilter.REVIEW_NEEDED, parametersCaptor.getValue().getStatusFilter());
  }

  @Test
  public void createAutomatedReviewProjectRequestLoadsReviewFeatureWithRepositoryLocales() {
    Locale targetLocale = locale(42L, "fr-FR");
    when(reviewFeatureRepository.findByIdWithRepositories(53L))
        .thenReturn(Optional.of(reviewFeature(53L, "Feature C", repository(71L))));
    when(reviewFeatureRepository.findNonRootLocaleRowsByFeatureId(53L))
        .thenReturn(
            List.of(new ReviewFeatureLocaleRow(targetLocale.getId(), targetLocale.getBcp47Tag())));
    when(textUnitSearcher.search(any(TextUnitSearcherParameters.class))).thenReturn(List.of());

    CreateReviewProjectRequestResult result =
        reviewProjectService.createAutomatedReviewProjectRequest(
            new CreateAutomatedReviewProjectRequestCommand(
                53L,
                "Automated feature",
                null,
                ZonedDateTime.parse("2026-03-30T12:00:00Z"),
                7L,
                null,
                true,
                99L,
                null));

    assertEquals(1, result.requestedLocaleCount());
    assertEquals("fr-FR", result.localeResults().get(0).localeTag());
    verify(reviewFeatureRepository).findByIdWithRepositories(53L);
    verify(reviewFeatureRepository).findNonRootLocaleRowsByFeatureId(53L);
  }

  @Test
  public void automatedReviewSkipsExcludedLocaleBeforeSearchAndCreatesAllowedLocaleProject() {
    Locale french = locale(42L, "fr-FR");
    when(reviewFeatureRepository.findByIdWithRepositories(53L))
        .thenReturn(Optional.of(reviewFeature(53L, "Feature", repository(71L), repository(72L))));
    when(reviewFeatureRepository.findNonRootLocaleRowsByFeatureId(53L))
        .thenReturn(
            List.of(
                new ReviewFeatureLocaleRow(43L, "he"), new ReviewFeatureLocaleRow(42L, "fr-FR")));
    when(entityManager.getReference(Locale.class, 42L)).thenReturn(french);
    when(teamRepository.findByIdAndEnabledTrue(7L)).thenReturn(Optional.of(team(7L)));
    TextUnitDTO candidate = wordCountCandidate(1001L, "Welcome", 1);
    when(textUnitSearcher.search(any(TextUnitSearcherParameters.class)))
        .thenReturn(List.of(candidate));
    when(reviewProjectRequestRepository.save(any(ReviewProjectRequest.class)))
        .thenAnswer(
            invocation -> {
              ReviewProjectRequest request = invocation.getArgument(0);
              request.setId(44L);
              return request;
            });
    when(reviewProjectRepository.save(any(ReviewProject.class)))
        .thenAnswer(
            invocation -> {
              ReviewProject project = invocation.getArgument(0);
              project.setId(12L);
              return project;
            });

    CreateReviewProjectRequestResult result =
        reviewProjectService.createAutomatedReviewProjectRequest(
            new CreateAutomatedReviewProjectRequestCommand(
                53L,
                "Automated feature",
                null,
                ZonedDateTime.parse("2026-03-30T12:00:00Z"),
                7L,
                null,
                false,
                99L,
                List.of("he")));

    assertEquals(Long.valueOf(44L), result.requestId());
    assertEquals(List.of(12L), result.projectIds());
    assertEquals(2, result.requestedLocaleCount());
    assertEquals(1, result.createdLocaleCount());
    assertEquals(1, result.skippedLocaleCount());
    assertEquals(0, result.erroredLocaleCount());
    ArgumentCaptor<TextUnitSearcherParameters> search =
        ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(textUnitSearcher).search(search.capture());
    assertEquals(Long.valueOf(42L), search.getValue().getLocaleId());
    assertEquals(Set.of(71L, 72L), Set.copyOf(search.getValue().getRepositoryIds()));
    ArgumentCaptor<ReviewProject> project = ArgumentCaptor.forClass(ReviewProject.class);
    verify(reviewProjectRepository).save(project.capture());
    assertEquals("fr-FR", project.getValue().getLocale().getBcp47Tag());
  }

  @Test
  public void automatedReviewWithAllLocalesExcludedCreatesNoRequestOrProjects() {
    when(reviewFeatureRepository.findByIdWithRepositories(53L))
        .thenReturn(Optional.of(reviewFeature(53L, "Feature", repository(71L))));
    when(reviewFeatureRepository.findNonRootLocaleRowsByFeatureId(53L))
        .thenReturn(List.of(new ReviewFeatureLocaleRow(43L, "he")));

    CreateReviewProjectRequestResult result =
        reviewProjectService.createAutomatedReviewProjectRequest(
            new CreateAutomatedReviewProjectRequestCommand(
                53L,
                "Automated feature",
                null,
                ZonedDateTime.parse("2026-03-30T12:00:00Z"),
                7L,
                null,
                false,
                99L,
                List.of("he")));

    assertNull(result.requestId());
    assertEquals(List.of(), result.projectIds());
    assertEquals(1, result.requestedLocaleCount());
    assertEquals(0, result.createdLocaleCount());
    assertEquals(1, result.skippedLocaleCount());
    verify(textUnitSearcher, never()).search(any(TextUnitSearcherParameters.class));
    verify(reviewProjectRequestRepository, never()).save(any());
    verify(reviewProjectRepository, never()).save(any());
    verify(reviewProjectTextUnitRepository, never()).save(any());
  }

  @Test
  public void saveDecisionBlocksTranslatorIntegrityBypass() {
    when(userService.isCurrentUserAdmin()).thenReturn(false);
    when(userService.isCurrentUserTranslator()).thenReturn(true);

    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));

    try {
      Mockito.doThrow(new IntegrityCheckException("broken placeholder"))
          .when(tmTextUnitIntegrityCheckService)
          .checkTMTextUnitIntegrityForLocale(321L, "Bonjour %", "ja-JP");
    } catch (IntegrityCheckException e) {
      throw new RuntimeException(e);
    }

    try {
      reviewProjectService.saveDecision(
          55L,
          "Bonjour %",
          null,
          "ACCEPTED",
          true,
          com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision.DecisionState.DECIDED,
          null,
          false,
          null,
          null);
      fail("Expected AccessDeniedException");
    } catch (AccessDeniedException e) {
      assertEquals(
          "This translation failed the placeholder/integrity check. "
              + "Please fix the translation and try saving again.",
          e.getMessage());
    }

    verify(tmTextUnitIntegrityCheckService)
        .checkTMTextUnitIntegrityForLocale(eq(321L), eq("Bonjour %"), eq("ja-JP"));
    verify(tmService, never())
        .addTMTextUnitCurrentVariantWithResult(
            any(),
            anyLong(),
            anyLong(),
            anyLong(),
            anyLong(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any());
    assertNotNull(
        meterRegistry
            .find("ReviewProjectService.saveDecisionDuration")
            .tag("phase", "initialRead")
            .tag("result", "success")
            .tag("hasTarget", "true")
            .timer());
    assertNotNull(
        meterRegistry
            .find("ReviewProjectService.saveDecisionDuration")
            .tag("phase", "integrityCheck")
            .tag("result", "failure")
            .tag("hasTarget", "true")
            .timer());
    assertNotNull(
        meterRegistry
            .find("ReviewProjectService.saveDecisionDuration")
            .tag("phase", "total")
            .tag("result", "forbidden")
            .tag("hasTarget", "true")
            .timer());
  }

  @Test
  public void saveDecisionRecordsConflictMetric() {
    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);

    TMTextUnitVariant currentVariant = new TMTextUnitVariant();
    currentVariant.setId(777L);
    TMTextUnitCurrentVariant current = new TMTextUnitCurrentVariant();
    current.setTmTextUnitVariant(currentVariant);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(tmTextUnitCurrentVariantRepository.findByLocale_IdAndTmTextUnit_Id(14L, 321L))
        .thenReturn(current);
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));

    try {
      reviewProjectService.saveDecision(
          55L,
          "Bonjour",
          null,
          "ACCEPTED",
          true,
          com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision.DecisionState.DECIDED,
          776L,
          false,
          null,
          null);
      fail("Expected ReviewProjectCurrentVariantConflictException");
    } catch (ReviewProjectCurrentVariantConflictException e) {
      assertEquals(Long.valueOf(776L), e.getExpectedVariantId());
      assertEquals(Long.valueOf(777L), e.getCurrentVariantId());
    }

    assertNotNull(
        meterRegistry
            .find("ReviewProjectService.saveDecisionDuration")
            .tag("phase", "initialRead")
            .tag("result", "conflict")
            .tag("hasTarget", "true")
            .timer());
    assertNotNull(
        meterRegistry
            .find("ReviewProjectService.saveDecisionDuration")
            .tag("phase", "total")
            .tag("result", "conflict")
            .tag("hasTarget", "true")
            .timer());
    verify(tmService, never())
        .addTMTextUnitCurrentVariantWithResult(
            any(),
            anyLong(),
            anyLong(),
            anyLong(),
            anyLong(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any());
  }

  @Test
  public void saveDecisionRecordsSuccessPhaseMetrics() {
    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);

    TM tm = new TM();
    tm.setId(91L);
    Asset asset = new Asset();
    asset.setId(81L);
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    tmTextUnit.setTm(tm);
    tmTextUnit.setAsset(asset);
    tmTextUnit.setWordCount(7);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);

    TMTextUnitVariant decisionVariant = new TMTextUnitVariant();
    decisionVariant.setId(888L);
    TMTextUnitCurrentVariant currentVariant = new TMTextUnitCurrentVariant();
    currentVariant.setTmTextUnitVariant(decisionVariant);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(tmService.addTMTextUnitCurrentVariantWithResult(
            any(),
            anyLong(),
            anyLong(),
            anyLong(),
            anyLong(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any()))
        .thenReturn(new AddTMTextUnitCurrentVariantResult(true, currentVariant));
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));

    GetProjectDetailView.ReviewProjectTextUnit detail =
        reviewProjectService.saveDecision(
            55L,
            "Bonjour",
            "Accepted",
            "APPROVED",
            true,
            com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision.DecisionState.DECIDED,
            null,
            false,
            "Looks good",
            null);

    var order = Mockito.inOrder(reviewProjectTextUnitDecisionRepository, reviewFeedbackCapture);
    order.verify(reviewProjectTextUnitDecisionRepository).saveAndFlush(any());
    order
        .verify(reviewFeedbackCapture)
        .capture(
            eq(reviewProjectTextUnit), any(), any(), any(), eq("Bonjour"), eq(99L), any(), any());
    assertEquals(Long.valueOf(55L), detail.id());
    verify(reviewProjectTextUnitDecisionRepository).saveAndFlush(any());
    verify(reviewProjectRepository).incrementDecidedProgress(12L, 7L);
    assertEquals(1L, saveDecisionDurationCount("initialRead", "success", true));
    assertEquals(1L, saveDecisionDurationCount("currentVariantWrite", "success", true));
    assertEquals(1L, saveDecisionDurationCount("decisionWrite", "success", true));
    assertEquals(1L, saveDecisionDurationCount("decidedCountUpdate", "success", true));
    assertEquals(1L, saveDecisionDurationCount("detailReload", "success", true));
    assertEquals(1L, saveDecisionDurationCount("total", "success", true));
  }

  @Test
  public void saveDecisionRecordsFailedPhaseMetric() {
    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);

    TM tm = new TM();
    tm.setId(91L);
    Asset asset = new Asset();
    asset.setId(81L);
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    tmTextUnit.setTm(tm);
    tmTextUnit.setAsset(asset);
    tmTextUnit.setWordCount(7);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);

    TMTextUnitVariant decisionVariant = new TMTextUnitVariant();
    decisionVariant.setId(888L);
    TMTextUnitCurrentVariant currentVariant = new TMTextUnitCurrentVariant();
    currentVariant.setTmTextUnitVariant(decisionVariant);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(tmService.addTMTextUnitCurrentVariantWithResult(
            any(),
            anyLong(),
            anyLong(),
            anyLong(),
            anyLong(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any()))
        .thenReturn(new AddTMTextUnitCurrentVariantResult(true, currentVariant));
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());

    try {
      reviewProjectService.saveDecision(
          55L,
          "Bonjour",
          "Accepted",
          "APPROVED",
          true,
          com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision.DecisionState.DECIDED,
          null,
          false,
          "Looks good",
          null);
      fail("Expected IllegalArgumentException");
    } catch (IllegalArgumentException e) {
      assertEquals("reviewProjectTextUnit with id: 55 not found", e.getMessage());
    }

    assertEquals(1L, saveDecisionDurationCount("initialRead", "success", true));
    assertEquals(1L, saveDecisionDurationCount("detailReload", "bad_request", true));
    assertEquals(1L, saveDecisionDurationCount("total", "bad_request", true));
  }

  @Test
  public void saveDecisionRecordsNoopDetailReloadMetric() {
    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);

    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));

    GetProjectDetailView.ReviewProjectTextUnit detail =
        reviewProjectService.saveDecision(
            55L,
            null,
            null,
            null,
            null,
            com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision.DecisionState.PENDING,
            null,
            false,
            null,
            null);

    assertEquals(Long.valueOf(55L), detail.id());
    verify(reviewProjectTextUnitDecisionRepository, never()).saveAndFlush(any());
    verify(reviewProjectRepository, never()).incrementDecidedProgress(anyLong(), anyLong());
    verify(reviewProjectRepository, never()).decrementDecidedProgress(anyLong(), anyLong());
    assertEquals(1L, saveDecisionDurationCount("initialRead", "success", false));
    assertEquals(1L, saveDecisionDurationCount("detailReload", "success", false));
    assertEquals(1L, saveDecisionDurationCount("total", "noop", false));
  }

  @Test
  public void saveDecisionStoresPendingNotesWithoutWritingCurrentVariant() {
    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);

    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    tmTextUnit.setWordCount(7);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);
    String stagedNote =
        "__mojito_find_replace_stage_v1__:"
            + "{\"source\":\"find-replace\",\"target\":\"Bonjour\",\"previousTarget\":\"Salut\"}";

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));

    GetProjectDetailView.ReviewProjectTextUnit detail =
        reviewProjectService.saveDecision(
            55L,
            null,
            null,
            null,
            null,
            com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision.DecisionState.PENDING,
            null,
            false,
            stagedNote,
            null);

    assertEquals(Long.valueOf(55L), detail.id());
    ArgumentCaptor<ReviewProjectTextUnitDecision> decisionCaptor =
        ArgumentCaptor.forClass(ReviewProjectTextUnitDecision.class);
    verify(reviewProjectTextUnitDecisionRepository).saveAndFlush(decisionCaptor.capture());
    assertEquals(stagedNote, decisionCaptor.getValue().getNotes());
    assertEquals(
        com.box.l10n.mojito.entity.review.ReviewProjectTextUnitDecision.DecisionState.PENDING,
        decisionCaptor.getValue().getDecisionState());
    assertNull(decisionCaptor.getValue().getDecisionVariant());
    verify(tmService, never())
        .addTMTextUnitCurrentVariantWithResult(
            any(),
            anyLong(),
            anyLong(),
            anyLong(),
            anyLong(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any());
    verify(reviewProjectRepository, never()).incrementDecidedProgress(anyLong(), anyLong());
    verify(reviewProjectRepository, never()).decrementDecidedProgress(anyLong(), anyLong());
    assertEquals(1L, saveDecisionDurationCount("decisionWrite", "success", false));
    assertEquals(1L, saveDecisionDurationCount("total", "success", false));
  }

  @Test
  public void saveSuggestionStagesTargetWithoutWritingCurrentVariant() throws Exception {
    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);

    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(reviewProjectTextUnitSuggestionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty(), Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));

    reviewProjectService.saveSuggestion(
        55L, "Bonjour", "FIND_REPLACE", "manual cleanup", "Salut", null, false, null);

    ArgumentCaptor<ReviewProjectTextUnitSuggestion> suggestionCaptor =
        ArgumentCaptor.forClass(ReviewProjectTextUnitSuggestion.class);
    verify(reviewProjectTextUnitSuggestionRepository).saveAndFlush(suggestionCaptor.capture());
    ReviewProjectTextUnitSuggestion suggestion = suggestionCaptor.getValue();
    assertEquals(reviewProjectTextUnit, suggestion.getReviewProjectTextUnit());
    assertEquals("Bonjour", suggestion.getTarget());
    assertEquals("Salut", suggestion.getPreviousTarget());
    assertEquals(ReviewProjectTextUnitSuggestion.Source.FIND_REPLACE, suggestion.getSource());
    assertEquals("manual cleanup", suggestion.getNotes());
    verify(tmTextUnitIntegrityCheckService)
        .checkTMTextUnitIntegrityForLocale(321L, "Bonjour", "ja-JP");
    verify(tmService, never())
        .addTMTextUnitCurrentVariantWithResult(
            any(),
            anyLong(),
            anyLong(),
            anyLong(),
            anyLong(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any());
  }

  @Test
  public void saveSuggestionConflictsWhenCurrentVariantChangedFromExpectedNull() throws Exception {
    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);

    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);

    TMTextUnitVariant currentVariant = new TMTextUnitVariant();
    currentVariant.setId(777L);
    TMTextUnitCurrentVariant current = new TMTextUnitCurrentVariant();
    current.setTmTextUnitVariant(currentVariant);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(tmTextUnitCurrentVariantRepository.findByLocale_IdAndTmTextUnit_Id(14L, 321L))
        .thenReturn(current);
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));

    try {
      reviewProjectService.saveSuggestion(
          55L, "Bonjour", "FIND_REPLACE", "manual cleanup", "Salut", null, false, null);
      fail("Expected ReviewProjectCurrentVariantConflictException");
    } catch (ReviewProjectCurrentVariantConflictException e) {
      assertNull(e.getExpectedVariantId());
      assertEquals(Long.valueOf(777L), e.getCurrentVariantId());
    }

    verify(reviewProjectTextUnitSuggestionRepository, never()).saveAndFlush(any());
    verify(tmService, never())
        .addTMTextUnitCurrentVariantWithResult(
            any(),
            anyLong(),
            anyLong(),
            anyLong(),
            anyLong(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any());
  }

  @Test
  public void deleteSuggestionClearsStagedTargetWithoutWritingCurrentVariant() throws Exception {
    Team team = team(7L);
    Locale locale = locale(14L, "ja-JP");
    ReviewProject reviewProject = project(12L, team, locale, user(101L, "pm-a"), currentUser);

    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);
    ReviewProjectTextUnitSuggestion suggestion = new ReviewProjectTextUnitSuggestion();
    suggestion.setReviewProjectTextUnit(reviewProjectTextUnit);
    suggestion.setTarget("Bonjour");

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(reviewProjectTextUnitSuggestionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(suggestion), Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));

    reviewProjectService.deleteSuggestion(55L, null);

    verify(reviewProjectTextUnitSuggestionRepository).delete(suggestion);
    verify(reviewProjectTextUnitSuggestionRepository).flush();
    verify(tmTextUnitIntegrityCheckService, never())
        .checkTMTextUnitIntegrityForLocale(anyLong(), any(), any());
    verify(tmService, never())
        .addTMTextUnitCurrentVariantWithResult(
            any(),
            anyLong(),
            anyLong(),
            anyLong(),
            anyLong(),
            any(),
            any(),
            any(),
            anyBoolean(),
            any(),
            any());
  }

  @Test
  public void saveTerminologyFeedbackStoresCurrentUserInput() {
    ReviewProject reviewProject =
        project(12L, team(7L), locale(14L, "en"), user(101L, "pm-a"), currentUser);
    reviewProject.setType(ReviewProjectType.TERMINOLOGY);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(reviewProjectTextUnitFeedbackRepository.findByReviewProjectTextUnitIdAndReviewerUserId(
            55L, 99L))
        .thenReturn(Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));
    when(reviewProjectTextUnitFeedbackRepository
            .findByReviewProjectTextUnitIdOrderByLastModifiedDateDesc(55L))
        .thenReturn(List.of());

    reviewProjectService.saveTerminologyFeedback(
        55L, ReviewProjectTextUnitFeedback.Recommendation.APPROVE, 5, " ship it ");

    ArgumentCaptor<ReviewProjectTextUnitFeedback> feedbackCaptor =
        ArgumentCaptor.forClass(ReviewProjectTextUnitFeedback.class);
    verify(reviewProjectTextUnitFeedbackRepository).saveAndFlush(feedbackCaptor.capture());
    ReviewProjectTextUnitFeedback feedback = feedbackCaptor.getValue();
    assertEquals(reviewProjectTextUnit, feedback.getReviewProjectTextUnit());
    assertEquals(currentUser, feedback.getReviewerUser());
    assertEquals(
        ReviewProjectTextUnitFeedback.Recommendation.APPROVE, feedback.getRecommendation());
    assertEquals(Integer.valueOf(5), feedback.getConfidence());
    assertEquals("ship it", feedback.getNotes());
  }

  @Test
  public void saveTerminologyResolutionUpdatesGlossaryStatusAndMarksDecided() {
    ReviewProject reviewProject =
        project(12L, team(7L), locale(14L, "en"), user(101L, "pm-a"), currentUser);
    reviewProject.setType(ReviewProjectType.TERMINOLOGY);
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    tmTextUnit.setWordCount(7);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);
    GlossaryTermMetadata metadata = new GlossaryTermMetadata();
    metadata.setStatus(GlossaryTermMetadata.STATUS_CANDIDATE);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(glossaryTermMetadataRepository.findByGlossaryIdAndTmTextUnitId(17L, 321L))
        .thenReturn(Optional.of(metadata));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));
    when(reviewProjectTextUnitFeedbackRepository
            .findByReviewProjectTextUnitIdOrderByLastModifiedDateDesc(55L))
        .thenReturn(List.of());

    reviewProjectService.saveTerminologyResolution(
        55L, 17L, GlossaryTermMetadata.STATUS_APPROVED, " final ", true);

    assertEquals(GlossaryTermMetadata.STATUS_APPROVED, metadata.getStatus());
    verify(glossaryTermMetadataRepository).saveAndFlush(metadata);
    ArgumentCaptor<ReviewProjectTextUnitDecision> decisionCaptor =
        ArgumentCaptor.forClass(ReviewProjectTextUnitDecision.class);
    verify(reviewProjectTextUnitDecisionRepository).saveAndFlush(decisionCaptor.capture());
    ReviewProjectTextUnitDecision decision = decisionCaptor.getValue();
    assertEquals(reviewProjectTextUnit, decision.getReviewProjectTextUnit());
    assertEquals(ReviewProjectTextUnitDecision.DecisionState.DECIDED, decision.getDecisionState());
    assertEquals("final", decision.getNotes());
    verify(reviewProjectRepository).incrementDecidedProgress(12L, 7L);
  }

  @Test
  public void saveTermCandidateResolutionWritesBackCandidateReview() {
    ReviewProject reviewProject =
        project(12L, team(7L), locale(14L, "en"), user(101L, "pm-a"), currentUser);
    reviewProject.setType(ReviewProjectType.TERM_CANDIDATE);
    reviewProject.setTerminologyPhase(ReviewProjectTerminologyPhase.PM_RESOLUTION);
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(321L);
    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(tmTextUnit);
    GlossaryTermMetadata metadata = new GlossaryTermMetadata();
    metadata.setId(88L);
    metadata.setStatus(GlossaryTermMetadata.STATUS_CANDIDATE);
    TermIndexCandidate candidate = new TermIndexCandidate();
    candidate.setId(501L);
    GlossaryTermIndexLink link = new GlossaryTermIndexLink();
    link.setGlossaryTermMetadata(metadata);
    link.setTermIndexCandidate(candidate);
    link.setRelationType(GlossaryTermIndexLink.RELATION_TYPE_PRIMARY);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(glossaryTermMetadataRepository.findByGlossaryIdAndTmTextUnitId(17L, 321L))
        .thenReturn(Optional.of(metadata));
    when(glossaryTermIndexLinkRepository.findByGlossaryTermMetadataId(88L))
        .thenReturn(List.of(link));
    when(userService.getCurrentUser()).thenReturn(Optional.of(currentUser));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));
    when(reviewProjectTextUnitFeedbackRepository
            .findByReviewProjectTextUnitIdOrderByLastModifiedDateDesc(55L))
        .thenReturn(List.of());

    reviewProjectService.saveTerminologyResolution(
        55L, 17L, GlossaryTermMetadata.STATUS_REJECTED, " false positive ", true);

    assertEquals(TermIndexReview.STATUS_REJECTED, candidate.getReviewStatus());
    assertEquals(TermIndexReview.AUTHORITY_HUMAN, candidate.getReviewAuthority());
    assertEquals("false positive", candidate.getReviewRationale());
    assertEquals(currentUser, candidate.getReviewChangedByUser());
    verify(termIndexCandidateRepository).save(candidate);
  }

  @Test
  public void saveTermCandidateResolutionPromotesLinkedCandidateAtPmResolution() {
    ReviewProject reviewProject =
        project(12L, team(7L), locale(14L, "en"), user(101L, "pm-a"), currentUser);
    reviewProject.setType(ReviewProjectType.TERM_CANDIDATE);
    reviewProject.setTerminologyPhase(ReviewProjectTerminologyPhase.PM_RESOLUTION);
    ReviewProjectRequest request = new ReviewProjectRequest();
    request.setId(44L);
    reviewProject.setReviewProjectRequest(request);

    TMTextUnit representativeTextUnit = new TMTextUnit();
    representativeTextUnit.setId(321L);
    TMTextUnit promotedTextUnit = new TMTextUnit();
    promotedTextUnit.setId(654L);
    TermIndexCandidate candidate = new TermIndexCandidate();
    candidate.setId(501L);
    candidate.setTerm("Google Drive");
    candidate.setDefinition("Cloud storage service");
    candidate.setPartOfSpeech("proper noun");
    candidate.setTermType(GlossaryTermMetadata.TERM_TYPE_BRAND);
    candidate.setEnforcement(GlossaryTermMetadata.ENFORCEMENT_SOFT);
    candidate.setDoNotTranslate(null);
    candidate.setConfidence(98);
    candidate.setRationale("Known product name");

    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(representativeTextUnit);
    reviewProjectTextUnit.setTermIndexCandidate(candidate);
    Glossary targetGlossary = new Glossary();
    targetGlossary.setId(17L);
    reviewProjectTextUnit.setTargetGlossary(targetGlossary);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(glossaryTermIndexCurationService.acceptSuggestion(
            eq(17L), eq(501L), any(GlossaryTermIndexCurationService.AcceptSuggestionCommand.class)))
        .thenReturn(
            new GlossaryTermService.TermView(
                88L,
                null,
                null,
                null,
                654L,
                "google drive",
                "Google Drive",
                null,
                "Cloud storage service",
                "proper noun",
                GlossaryTermMetadata.TERM_TYPE_BRAND,
                GlossaryTermMetadata.ENFORCEMENT_SOFT,
                GlossaryTermMetadata.STATUS_APPROVED,
                GlossaryTermMetadata.PROVENANCE_AI_EXTRACTED,
                false,
                false,
                501L,
                null,
                null,
                null,
                List.of(),
                List.of()));
    when(tmTextUnitRepository.findById(654L)).thenReturn(Optional.of(promotedTextUnit));
    when(reviewProjectTextUnitRepository
            .findByReviewProject_ReviewProjectRequest_IdAndTermIndexCandidate_Id(44L, 501L))
        .thenReturn(List.of(reviewProjectTextUnit));
    when(userService.getCurrentUser()).thenReturn(Optional.of(currentUser));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));
    when(reviewProjectTextUnitFeedbackRepository
            .findByReviewProjectTextUnitIdOrderByLastModifiedDateDesc(55L))
        .thenReturn(List.of());

    reviewProjectService.saveTerminologyResolution(
        55L, null, GlossaryTermMetadata.STATUS_APPROVED, " approved ", true);

    ArgumentCaptor<GlossaryTermIndexCurationService.AcceptSuggestionCommand> commandCaptor =
        ArgumentCaptor.forClass(GlossaryTermIndexCurationService.AcceptSuggestionCommand.class);
    verify(glossaryTermIndexCurationService)
        .acceptSuggestion(eq(17L), eq(501L), commandCaptor.capture());
    GlossaryTermIndexCurationService.AcceptSuggestionCommand command = commandCaptor.getValue();
    assertEquals("Google Drive", command.source());
    assertEquals("Cloud storage service", command.definition());
    assertEquals(GlossaryTermMetadata.STATUS_APPROVED, command.status());
    assertNull(command.doNotTranslate());
    assertEquals(promotedTextUnit, reviewProjectTextUnit.getTmTextUnit());
    assertEquals(TermIndexReview.STATUS_ACCEPTED, candidate.getReviewStatus());
    assertEquals(TermIndexReview.AUTHORITY_HUMAN, candidate.getReviewAuthority());
    assertEquals("approved", candidate.getReviewRationale());
    verify(reviewProjectTextUnitRepository).saveAll(List.of(reviewProjectTextUnit));
    verify(termIndexCandidateRepository).save(candidate);
  }

  @Test
  public void saveTermCandidateResolutionCanAcceptWithoutGlossaryPromotion() {
    ReviewProject reviewProject =
        project(12L, team(7L), locale(14L, "en"), user(101L, "pm-a"), currentUser);
    reviewProject.setType(ReviewProjectType.TERM_CANDIDATE);
    reviewProject.setTerminologyPhase(ReviewProjectTerminologyPhase.PM_RESOLUTION);
    TMTextUnit representativeTextUnit = new TMTextUnit();
    representativeTextUnit.setId(321L);
    TermIndexCandidate candidate = new TermIndexCandidate();
    candidate.setId(501L);
    candidate.setTerm("Google Drive");

    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(representativeTextUnit);
    reviewProjectTextUnit.setTermIndexCandidate(candidate);
    Glossary targetGlossary = new Glossary();
    targetGlossary.setId(17L);
    reviewProjectTextUnit.setTargetGlossary(targetGlossary);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(userService.getCurrentUser()).thenReturn(Optional.of(currentUser));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));
    when(reviewProjectTextUnitFeedbackRepository
            .findByReviewProjectTextUnitIdOrderByLastModifiedDateDesc(55L))
        .thenReturn(List.of());

    reviewProjectService.saveTerminologyResolution(
        55L, null, GlossaryTermMetadata.STATUS_APPROVED, " valid term ", false);

    verify(glossaryTermIndexCurationService, never())
        .acceptSuggestion(
            anyLong(),
            anyLong(),
            any(GlossaryTermIndexCurationService.AcceptSuggestionCommand.class));
    assertEquals(representativeTextUnit, reviewProjectTextUnit.getTmTextUnit());
    assertEquals(TermIndexReview.STATUS_ACCEPTED, candidate.getReviewStatus());
    assertEquals(TermIndexReview.AUTHORITY_HUMAN, candidate.getReviewAuthority());
    assertEquals("valid term", candidate.getReviewRationale());
    verify(termIndexCandidateRepository).save(candidate);
  }

  @Test
  public void saveTermCandidateResolutionRejectsLinkedCandidateWithoutPromoting() {
    ReviewProject reviewProject =
        project(12L, team(7L), locale(14L, "en"), user(101L, "pm-a"), currentUser);
    reviewProject.setType(ReviewProjectType.TERM_CANDIDATE);
    reviewProject.setTerminologyPhase(ReviewProjectTerminologyPhase.PM_RESOLUTION);
    TMTextUnit representativeTextUnit = new TMTextUnit();
    representativeTextUnit.setId(321L);
    TermIndexCandidate candidate = new TermIndexCandidate();
    candidate.setId(501L);

    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setId(55L);
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(representativeTextUnit);
    reviewProjectTextUnit.setTermIndexCandidate(candidate);
    Glossary targetGlossary = new Glossary();
    targetGlossary.setId(17L);
    reviewProjectTextUnit.setTargetGlossary(targetGlossary);

    when(reviewProjectTextUnitRepository.findById(55L))
        .thenReturn(Optional.of(reviewProjectTextUnit));
    when(userService.getCurrentUser()).thenReturn(Optional.of(currentUser));
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.empty());
    when(reviewProjectTextUnitRepository.findDetailByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(reviewProjectTextUnitDetail(55L)));
    when(reviewProjectTextUnitFeedbackRepository
            .findByReviewProjectTextUnitIdOrderByLastModifiedDateDesc(55L))
        .thenReturn(List.of());

    reviewProjectService.saveTerminologyResolution(
        55L, null, GlossaryTermMetadata.STATUS_REJECTED, " noisy ", true);

    verify(glossaryTermIndexCurationService)
        .ignoreSuggestion(
            eq(17L), eq(501L), any(GlossaryTermIndexCurationService.IgnoreSuggestionCommand.class));
    verify(glossaryTermIndexCurationService, never())
        .acceptSuggestion(
            anyLong(),
            anyLong(),
            any(GlossaryTermIndexCurationService.AcceptSuggestionCommand.class));
    assertEquals(representativeTextUnit, reviewProjectTextUnit.getTmTextUnit());
    assertEquals(TermIndexReview.STATUS_REJECTED, candidate.getReviewStatus());
    assertEquals(TermIndexReview.AUTHORITY_HUMAN, candidate.getReviewAuthority());
    assertEquals("noisy", candidate.getReviewRationale());
    verify(termIndexCandidateRepository).save(candidate);
  }

  @Test
  public void createGlossaryTerminologyReviewProjectBuildsEnProjectFromReviewableTerms() {
    ZonedDateTime dueDate = ZonedDateTime.parse("2026-05-12T09:00:00Z");
    GlossaryTermMetadata candidate =
        glossaryTermMetadata(3L, GlossaryTermMetadata.STATUS_CANDIDATE);
    GlossaryTermMetadata approved = glossaryTermMetadata(2L, GlossaryTermMetadata.STATUS_APPROVED);
    GlossaryTermMetadata rejected = glossaryTermMetadata(4L, GlossaryTermMetadata.STATUS_REJECTED);

    when(glossaryTermMetadataRepository.findByGlossaryId(17L))
        .thenReturn(List.of(rejected, candidate, approved));

    reviewProjectService.createGlossaryTerminologyReviewProjectAsync(
        17L,
        new CreateGlossaryTerminologyReviewProjectCommand(
            "Glossary source review",
            "Review source terms",
            dueDate,
            7L,
            false,
            null,
            null,
            null,
            null,
            null));

    verify(teamService).assertUserCanAccessTeam(7L, 99L);
    ArgumentCaptor<QuartzJobInfo> jobCaptor = ArgumentCaptor.forClass(QuartzJobInfo.class);
    verify(quartzPollableTaskScheduler).scheduleJob(jobCaptor.capture());
    CreateReviewProjectRequestCommand command =
        (CreateReviewProjectRequestCommand) jobCaptor.getValue().getInput();

    assertEquals(List.of("en"), command.localeTags());
    assertEquals("Review source terms", command.notes());
    assertEquals(List.of(2L, 3L), command.tmTextUnitIds());
    assertEquals(StatusFilter.ALL, command.statusFilter());
    assertEquals(Boolean.FALSE, command.skipTextUnitsInOpenProjects());
    assertEquals(ReviewProjectType.TERMINOLOGY, command.type());
    assertEquals(dueDate, command.dueDate());
    assertEquals("Glossary source review", command.name());
    assertEquals(Long.valueOf(7L), command.teamId());
    assertEquals(Boolean.FALSE, command.assignTranslator());
    assertEquals(Long.valueOf(99L), command.requestedByUserId());
    assertEquals(1, command.projectSpecs().size());
    assertEquals(
        ReviewProjectTerminologyPhase.PM_RESOLUTION,
        command.projectSpecs().get(0).terminologyPhase());
    assertEquals(dueDate, command.projectSpecs().get(0).dueDate());
  }

  @Test
  public void createGlossaryTermCandidateReviewProjectSchedulesCandidateReviewJob() {
    ZonedDateTime dueDate = ZonedDateTime.parse("2026-05-12T09:00:00Z");

    reviewProjectService.createGlossaryTermCandidateReviewProjectAsync(
        17L,
        new CreateGlossaryTermCandidateReviewProjectCommand(
            "Candidate review",
            "Review candidates",
            dueDate,
            7L,
            false,
            List.of(501L, 502L),
            List.of(88L),
            77L,
            dueDate,
            dueDate.plusDays(1)));

    verify(teamService).assertUserCanAccessTeam(7L, 99L);
    verify(glossaryTermIndexCurationService, never())
        .acceptSuggestion(
            any(), any(), any(GlossaryTermIndexCurationService.AcceptSuggestionCommand.class));
    ArgumentCaptor<QuartzJobInfo> jobCaptor = ArgumentCaptor.forClass(QuartzJobInfo.class);
    verify(quartzPollableTaskScheduler).scheduleJob(jobCaptor.capture());
    CreateGlossaryTermCandidateReviewProjectJobInput command =
        (CreateGlossaryTermCandidateReviewProjectJobInput) jobCaptor.getValue().getInput();

    assertEquals(Long.valueOf(17L), command.glossaryId());
    assertEquals("Review candidates", command.notes());
    assertEquals(List.of(501L, 502L), command.termIndexCandidateIds());
    assertEquals("Candidate review", command.name());
    assertEquals(Long.valueOf(7L), command.teamId());
    assertEquals(Boolean.FALSE, command.assignTranslator());
    assertEquals(Long.valueOf(99L), command.requestedByUserId());
    assertEquals(List.of(88L), command.specialistUserIds());
    assertEquals(Long.valueOf(77L), command.pmUserId());
  }

  @Test
  @SuppressWarnings("unchecked")
  public void getTerminologyTermsIncludesGlossaryEvidence() {
    ReviewProject reviewProject = new ReviewProject();
    reviewProject.setType(ReviewProjectType.TERMINOLOGY);
    ReviewProjectTextUnitDetail detail = reviewProjectTextUnitDetail(55L);

    Glossary glossary = new Glossary();
    glossary.setId(17L);
    glossary.setName("Product UI");
    GlossaryTermMetadata metadata =
        glossaryTermMetadata(321L, GlossaryTermMetadata.STATUS_APPROVED);
    metadata.setId(88L);
    metadata.setGlossary(glossary);

    GlossaryTermEvidence evidence = new GlossaryTermEvidence();
    evidence.setId(99L);
    evidence.setGlossaryTermMetadata(metadata);
    evidence.setEvidenceType(GlossaryTermEvidence.EVIDENCE_TYPE_SCREENSHOT);
    evidence.setCaption("Primary sidebar");
    evidence.setImageKey("glossary/screenshots/sidebar.png");
    evidence.setSortOrder(1);

    when(glossaryTermMetadataRepository.findByTmTextUnitIdIn(List.of(321L)))
        .thenReturn(List.of(metadata));
    when(glossaryTermIndexLinkRepository.findByGlossaryTermMetadataIdInAndRelationType(
            List.of(88L), GlossaryTermIndexLink.RELATION_TYPE_PRIMARY))
        .thenReturn(List.of());
    when(glossaryTermEvidenceRepository.findByGlossaryTermMetadataIdInOrderBySortOrderAsc(
            List.of(88L)))
        .thenReturn(List.of(evidence));

    Map<Long, GetProjectDetailView.TerminologyTerm> termsByTextUnitId =
        ReflectionTestUtils.invokeMethod(
            reviewProjectService,
            "getTerminologyTermsByReviewProjectTextUnitId",
            reviewProject,
            List.of(detail));

    GetProjectDetailView.TerminologyTerm term = termsByTextUnitId.get(55L);
    assertEquals(17L, term.glossaryId().longValue());
    assertEquals(1, term.evidence().size());
    assertEquals("glossary/screenshots/sidebar.png", term.evidence().get(0).imageKey());
  }

  @Test
  @SuppressWarnings("unchecked")
  public void getGlossaryTermEvidenceIncludesNormalReviewTextUnits() {
    ReviewProjectTextUnitDetail detail = reviewProjectTextUnitDetail(55L);

    GlossaryTermMetadata metadata =
        glossaryTermMetadata(321L, GlossaryTermMetadata.STATUS_APPROVED);
    metadata.setId(88L);

    GlossaryTermEvidence evidence = new GlossaryTermEvidence();
    evidence.setId(99L);
    evidence.setGlossaryTermMetadata(metadata);
    evidence.setEvidenceType(GlossaryTermEvidence.EVIDENCE_TYPE_SCREENSHOT);
    evidence.setImageKey("glossary/screenshots/sidebar.png");
    evidence.setSortOrder(1);

    when(glossaryTermMetadataRepository.findByTmTextUnitIdIn(List.of(321L)))
        .thenReturn(List.of(metadata));
    when(glossaryTermEvidenceRepository.findByGlossaryTermMetadataIdInOrderBySortOrderAsc(
            List.of(88L)))
        .thenReturn(List.of(evidence));

    Map<Long, List<GetProjectDetailView.TerminologyTermEvidence>> evidenceByTextUnitId =
        ReflectionTestUtils.invokeMethod(
            reviewProjectService,
            "getGlossaryTermEvidenceByReviewProjectTextUnitId",
            List.of(detail));

    assertEquals(1, evidenceByTextUnitId.get(55L).size());
    assertEquals(
        "glossary/screenshots/sidebar.png", evidenceByTextUnitId.get(55L).get(0).imageKey());
  }

  private ReviewProject project(
      Long id, Team team, Locale locale, User assignedPmUser, User assignedTranslatorUser) {
    ReviewProject project = new ReviewProject();
    project.setId(id);
    project.setTeam(team);
    project.setLocale(locale);
    project.setAssignedPmUser(assignedPmUser);
    project.setAssignedTranslatorUser(assignedTranslatorUser);
    return project;
  }

  private ReviewProjectRequest reviewProjectRequest(Long id, String name) {
    ReviewProjectRequest request = new ReviewProjectRequest();
    request.setId(id);
    request.setName(name);
    return request;
  }

  private Team team(Long id) {
    Team team = new Team();
    team.setId(id);
    return team;
  }

  private TeamUser teamUser(Team team, User user, TeamUserRole role) {
    TeamUser teamUser = new TeamUser();
    teamUser.setTeam(team);
    teamUser.setUser(user);
    teamUser.setRole(role);
    return teamUser;
  }

  private void setCurrentUserRole(boolean isAdmin, boolean isPm, boolean isTranslator) {
    currentUser = user(99L, "current-user");
    currentUser.setCanTranslateAllLocales(true);
    when(userService.isCurrentUserAdmin()).thenReturn(isAdmin);
    when(userService.isCurrentUserPm()).thenReturn(isPm);
    when(userService.isCurrentUserTranslator()).thenReturn(isTranslator);
    when(userService.isCurrentUserAdminOrPm()).thenReturn(isAdmin || isPm);
    when(userRepository.findById(99L)).thenReturn(Optional.of(currentUser));
  }

  @Test
  public void reopenIncidentReviewPreservesDecisionEvidenceAndUpdatesPendingProgress() {
    when(userService.isCurrentUserTranslationRole()).thenReturn(true);
    ReviewProject project = project(12L, team(7L), locale(13L, "fr"), null, null);
    project.setAgentReviewRunId(1L);
    TMTextUnit unit = new TMTextUnit();
    unit.setId(321L);
    unit.setWordCount(7);
    ReviewProjectTextUnit row = new ReviewProjectTextUnit();
    row.setId(55L);
    row.setTmTextUnit(unit);
    row.setReviewProject(project);
    TMTextUnitVariant originalDecision = new TMTextUnitVariant();
    originalDecision.setId(20L);
    ReviewProjectTextUnitDecision decision = new ReviewProjectTextUnitDecision();
    decision.setReviewProjectTextUnit(row);
    decision.setDecisionState(ReviewProjectTextUnitDecision.DecisionState.DECIDED);
    decision.setDecisionVariant(originalDecision);
    decision.setNotes("Earlier human explanation");
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(decision));
    TMTextUnitVariant current = new TMTextUnitVariant();
    current.setId(30L);
    assertEquals(row, inTransaction(() -> reviewProjectService.reopenHumanReviewRow(row, current)));
    assertEquals(current, row.getTmTextUnitVariant());
    assertEquals(ReviewProjectTextUnitDecision.DecisionState.PENDING, decision.getDecisionState());
    assertEquals(originalDecision, decision.getDecisionVariant());
    assertEquals("Earlier human explanation", decision.getNotes());
    verify(reviewProjectRepository).decrementDecidedProgress(12L, 7L);
    verify(userService).checkUserCanEditLocale(13L);
    verify(reviewProjectRequestRepository, never()).save(any());
    verify(reviewProjectRepository, never()).save(any());
  }

  @Test
  public void refreshPendingIncidentPreservesProgressWithoutCreatingADecision() {
    when(userService.isCurrentUserTranslationRole()).thenReturn(true);
    ReviewProject project = project(12L, team(7L), locale(13L, "fr"), null, null);
    project.setAgentReviewRunId(1L);
    ReviewProjectTextUnit row = new ReviewProjectTextUnit();
    row.setId(55L);
    row.setReviewProject(project);
    TMTextUnitVariant current = new TMTextUnitVariant();
    current.setId(30L);

    assertEquals(
        row, inTransaction(() -> reviewProjectService.refreshPendingHumanReviewRow(row, current)));

    assertEquals(current, row.getTmTextUnitVariant());
    verify(reviewProjectTextUnitRepository).save(row);
    verify(reviewProjectTextUnitDecisionRepository, never()).saveAndFlush(any());
    verify(reviewProjectRepository, never()).decrementDecidedProgress(anyLong(), anyLong());
    verify(userService).checkUserCanEditLocale(13L);
  }

  @Test
  public void refreshPendingIncidentPreservesPendingDecisionEvidence() {
    when(userService.isCurrentUserTranslationRole()).thenReturn(true);
    ReviewProject project = project(12L, team(7L), locale(13L, "fr"), null, null);
    project.setAgentReviewRunId(1L);
    ReviewProjectTextUnit row = new ReviewProjectTextUnit();
    row.setId(55L);
    row.setReviewProject(project);
    ReviewProjectTextUnitDecision decision = new ReviewProjectTextUnitDecision();
    decision.setDecisionState(ReviewProjectTextUnitDecision.DecisionState.PENDING);
    decision.setNotes("Retained draft note");
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(decision));
    TMTextUnitVariant current = new TMTextUnitVariant();
    current.setId(30L);

    inTransaction(() -> reviewProjectService.refreshPendingHumanReviewRow(row, current));

    assertEquals(current, row.getTmTextUnitVariant());
    assertEquals(ReviewProjectTextUnitDecision.DecisionState.PENDING, decision.getDecisionState());
    assertEquals("Retained draft note", decision.getNotes());
    verify(reviewProjectTextUnitDecisionRepository, never()).saveAndFlush(any());
    verify(reviewProjectRepository, never()).decrementDecidedProgress(anyLong(), anyLong());
  }

  @Test
  public void refreshPendingIncidentCannotReopenADecidedRow() {
    when(userService.isCurrentUserTranslationRole()).thenReturn(true);
    ReviewProject project = project(12L, team(7L), locale(13L, "fr"), null, null);
    project.setAgentReviewRunId(1L);
    ReviewProjectTextUnit row = new ReviewProjectTextUnit();
    row.setId(55L);
    row.setReviewProject(project);
    ReviewProjectTextUnitDecision decision = new ReviewProjectTextUnitDecision();
    decision.setDecisionState(ReviewProjectTextUnitDecision.DecisionState.DECIDED);
    when(reviewProjectTextUnitDecisionRepository.findByReviewProjectTextUnitId(55L))
        .thenReturn(Optional.of(decision));

    assertThrows(
        org.springframework.web.server.ResponseStatusException.class,
        () -> inTransaction(() -> reviewProjectService.refreshPendingHumanReviewRow(row, null)));

    assertEquals(ReviewProjectTextUnitDecision.DecisionState.DECIDED, decision.getDecisionState());
    verify(reviewProjectTextUnitRepository, never()).save(any());
    verify(reviewProjectTextUnitDecisionRepository, never()).saveAndFlush(any());
    verify(reviewProjectRepository, never()).decrementDecidedProgress(anyLong(), anyLong());
  }

  @Test
  public void reopenIncidentReviewRequiresOpenProjectAndTranslationRole() {
    when(userService.isCurrentUserTranslationRole()).thenReturn(true);
    ReviewProject project = project(12L, team(7L), locale(13L, "fr"), null, null);
    project.setAgentReviewRunId(1L);
    project.setStatus(ReviewProjectStatus.CLOSED);
    ReviewProjectTextUnit row = new ReviewProjectTextUnit();
    row.setId(55L);
    row.setReviewProject(project);
    assertThrows(
        org.springframework.web.server.ResponseStatusException.class,
        () -> inTransaction(() -> reviewProjectService.reopenHumanReviewRow(row, null)));
    assertThrows(
        org.springframework.web.server.ResponseStatusException.class,
        () -> inTransaction(() -> reviewProjectService.refreshPendingHumanReviewRow(row, null)));
    project.setStatus(ReviewProjectStatus.OPEN);
    when(userService.isCurrentUserTranslationRole()).thenReturn(false);
    assertThrows(
        AccessDeniedException.class,
        () -> inTransaction(() -> reviewProjectService.reopenHumanReviewRow(row, null)));
    assertThrows(
        AccessDeniedException.class,
        () -> inTransaction(() -> reviewProjectService.refreshPendingHumanReviewRow(row, null)));
    verify(reviewProjectTextUnitDecisionRepository, never()).saveAndFlush(any());
    verify(reviewProjectRepository, never()).decrementDecidedProgress(anyLong(), anyLong());
  }

  private <T> T inTransaction(Supplier<T> action) {
    EmbeddedDatabase database =
        new EmbeddedDatabaseBuilder()
            .generateUniqueName(true)
            .setType(EmbeddedDatabaseType.HSQL)
            .build();
    DataSourceTransactionManager transactions = new DataSourceTransactionManager(database);
    try (ThreadBoundTransactionAdvice ignored = new ThreadBoundTransactionAdvice(transactions)) {
      return new TransactionTemplate(transactions).execute(status -> action.get());
    } finally {
      database.shutdown();
    }
  }

  private long saveDecisionDurationCount(String phase, String result, boolean hasTarget) {
    return meterRegistry
        .find("ReviewProjectService.saveDecisionDuration")
        .tag("phase", phase)
        .tag("result", result)
        .tag("hasTarget", Boolean.toString(hasTarget))
        .timer()
        .count();
  }

  private ReviewFeature reviewFeature(Long id, String name, Repository... repositories) {
    ReviewFeature reviewFeature = new ReviewFeature();
    reviewFeature.setId(id);
    reviewFeature.setName(name);
    reviewFeature.setRepositories(Set.of(repositories));
    return reviewFeature;
  }

  private Repository repository(Long id) {
    Repository repository = new Repository();
    repository.setId(id);
    repository.setDeleted(false);
    return repository;
  }

  private Locale locale(Long id, String bcp47Tag) {
    Locale locale = new Locale();
    locale.setId(id);
    locale.setBcp47Tag(bcp47Tag);
    return locale;
  }

  private User user(Long id, String username) {
    User user = new User();
    user.setId(id);
    user.setUsername(username);
    return user;
  }

  private GlossaryTermMetadata glossaryTermMetadata(Long tmTextUnitId, String status) {
    TMTextUnit tmTextUnit = new TMTextUnit();
    tmTextUnit.setId(tmTextUnitId);
    GlossaryTermMetadata metadata = new GlossaryTermMetadata();
    metadata.setTmTextUnit(tmTextUnit);
    metadata.setStatus(status);
    return metadata;
  }

  private ReviewProjectTextUnitDetail reviewProjectTextUnitDetail(Long reviewProjectTextUnitId) {
    return new ReviewProjectTextUnitDetail(
        reviewProjectTextUnitId,
        321L,
        "term.name",
        "Term",
        null,
        ZonedDateTime.parse("2026-03-30T12:00:00Z"),
        1,
        "glossary",
        7L,
        "repo",
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        null);
  }
}
