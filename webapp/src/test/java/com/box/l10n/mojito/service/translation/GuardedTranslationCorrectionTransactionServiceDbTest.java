package com.box.l10n.mojito.service.translation;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.review.ReviewProject;
import com.box.l10n.mojito.entity.review.ReviewProjectTextUnit;
import com.box.l10n.mojito.entity.review.ReviewProjectType;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.asset.AssetService;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.review.ReviewProjectRepository;
import com.box.l10n.mojito.service.review.ReviewProjectTextUnitRepository;
import com.box.l10n.mojito.service.security.user.UserRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.AddTMTextUnitCurrentVariantResult;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitIntegrityCheckService;
import com.box.l10n.mojito.service.tm.TMTextUnitRevisionService;
import com.box.l10n.mojito.service.tm.TMTextUnitUpdatePolicyService;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.box.l10n.mojito.service.translation.GuardedTranslationCorrectionService.Correction;
import com.box.l10n.mojito.service.translation.GuardedTranslationCorrectionService.ItemResult;
import com.box.l10n.mojito.service.translation.GuardedTranslationCorrectionService.Outcome;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeMetadataGuard;
import com.box.l10n.mojito.test.TestIdWatcher;
import jakarta.persistence.EntityManager;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

// Isolate these races in MVCC so independent project writes and metadata changes can commit
// between correction validation and fencing rather than taking HSQL's default table locks.
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:hsqldb:mem:guarded-correction-concurrency;hsqldb.tx=mvcc")
public class GuardedTranslationCorrectionTransactionServiceDbTest extends ServiceTestBase {

  private static final String OLD_TARGET = "ancien";
  private static final String CORRECTION_TARGET = "corrig\u00e9";
  private static final String SOURCE_CORRECTION_TARGET = "Changed source";
  private static final String NEWER_TRANSLATOR_TARGET = "nouvelle traduction";

  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();

  @Autowired private EntityManager entityManager;
  @Autowired private RepositoryService repositoryService;
  @Autowired private RepositoryRepository repositoryRepository;
  @Autowired private AssetService assetService;
  @Autowired private TMService tmService;
  @Autowired private LocaleService localeService;
  @Autowired private ReviewProjectRepository reviewProjectRepository;
  @Autowired private ReviewProjectTextUnitRepository reviewProjectTextUnitRepository;
  @Autowired private TMTextUnitCurrentVariantRepository currentVariantRepository;
  @Autowired private TMTextUnitVariantRepository variantRepository;
  @Autowired private UserService userService;
  @Autowired private UserRepository userRepository;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private GuardedTranslationCorrectionTransactionService transactionService;
  @Autowired private TMTextUnitUpdatePolicyService updatePolicies;
  @Autowired private TMTextUnitRevisionService revisions;
  @Autowired private TMTextUnitIntegrityCheckService integrityChecks;
  @Autowired private SourceChangeMetadataGuard metadata;

  @Test
  public void appliesAndVerifiesTheDurablyStoredCurrentVariant() throws Exception {
    Fixture fixture = createFixture();

    ItemResult result = transactionService.apply(0, fixture.correction(), fixture.operatorUserId());

    assertThat(result.outcome()).isEqualTo(Outcome.APPLIED);
    assertThat(result.stored().target()).isEqualTo(CORRECTION_TARGET);
    assertThat(result.stored().status()).isEqualTo("REVIEW_NEEDED");
    assertThat(result.verification().verified()).isTrue();

    TMTextUnitCurrentVariant stored =
        currentVariantRepository.findByLocale_IdAndTmTextUnit_Id(
            fixture.localeId(), fixture.tmTextUnitId());
    assertThat(stored.getId()).isEqualTo(result.stored().currentVariantRowId());
    assertThat(stored.getTmTextUnitVariant().getId()).isEqualTo(result.stored().variantId());
    assertThat(stored.getTmTextUnitVariant().getContent()).isEqualTo(CORRECTION_TARGET);
    assertThat(stored.getTmTextUnitVariant().getStatus())
        .isEqualTo(TMTextUnitVariant.Status.REVIEW_NEEDED);
  }

  @Test
  public void fullyMatchingSourceLocaleRequestConflictsWithoutChangingSourceVariant()
      throws Exception {
    Fixture fixture = createSourceLocaleFixture();

    ItemResult result = transactionService.apply(0, fixture.correction(), fixture.operatorUserId());

    assertThat(result.outcome()).isEqualTo(Outcome.CONFLICT);
    assertThat(result.code()).isEqualTo("SOURCE_LOCALE_CORRECTION_FORBIDDEN");
    assertThat(result.stored()).isNull();

    TMTextUnitCurrentVariant stored =
        currentVariantRepository.findByLocale_IdAndTmTextUnit_Id(
            fixture.localeId(), fixture.tmTextUnitId());
    assertThat(stored.getTmTextUnitVariant().getId())
        .isEqualTo(fixture.correction().expectedCurrentVariantId());
    assertThat(stored.getTmTextUnitVariant().getContent())
        .isEqualTo(fixture.correction().expectedOldTarget());
    assertThat(
            variantRepository.findAllByTmTextUnit_IdAndLocale_IdOrderByCreatedDateDesc(
                fixture.tmTextUnitId(), fixture.localeId()))
        .extracting(TMTextUnitVariant::getContent)
        .doesNotContain(SOURCE_CORRECTION_TARGET);
  }

  @Test
  public void fullyMatchingTerminologyProjectRequestsConflictWithoutChangingTargetVariant()
      throws Exception {
    for (ReviewProjectType type :
        List.of(ReviewProjectType.TERMINOLOGY, ReviewProjectType.TERM_CANDIDATE)) {
      Fixture fixture = createTerminologyFixture(type);

      ItemResult result =
          transactionService.apply(0, fixture.correction(), fixture.operatorUserId());

      assertThat(result.outcome()).as(type.name()).isEqualTo(Outcome.CONFLICT);
      assertThat(result.code()).isEqualTo("UNSUPPORTED_REVIEW_PROJECT_TYPE");
      assertThat(result.stored()).isNull();

      TMTextUnitCurrentVariant stored =
          currentVariantRepository.findByLocale_IdAndTmTextUnit_Id(
              fixture.localeId(), fixture.tmTextUnitId());
      assertThat(stored.getTmTextUnitVariant().getId())
          .isEqualTo(fixture.correction().expectedCurrentVariantId());
      assertThat(stored.getTmTextUnitVariant().getContent()).isEqualTo(OLD_TARGET);
      assertThat(
              variantRepository.findAllByTmTextUnit_IdAndLocale_IdOrderByCreatedDateDesc(
                  fixture.tmTextUnitId(), fixture.localeId()))
          .extracting(TMTextUnitVariant::getContent)
          .doesNotContain(CORRECTION_TARGET);
    }
  }

  @Test
  public void concurrentWriterLosesRevisionRaceWithoutOverwritingCorrection() throws Exception {
    Fixture fixture = createFixture();
    CountDownLatch writerRead = new CountDownLatch(1);
    CountDownLatch releaseWriter = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    Future<Long> writerFuture = null;
    Future<ItemResult> correctionFuture = null;

    try {
      writerFuture =
          executor.submit(
              () ->
                  requiresNewTransaction()
                      .execute(
                          ignored -> {
                            TMTextUnitCurrentVariant baseline =
                                updatePolicies.readCurrentForWrite(
                                    fixture.tmTextUnitId(), fixture.localeId());
                            writerRead.countDown();
                            await(releaseWriter);

                            User operator =
                                userRepository.findById(fixture.operatorUserId()).orElseThrow();
                            TMTextUnitVariant previous = baseline.getTmTextUnitVariant();
                            AddTMTextUnitCurrentVariantResult writeResult =
                                tmService.addTMTextUnitCurrentVariantWithResult(
                                    baseline,
                                    fixture.tmId(),
                                    fixture.assetId(),
                                    fixture.tmTextUnitId(),
                                    fixture.localeId(),
                                    NEWER_TRANSLATOR_TARGET,
                                    previous.getComment(),
                                    TMTextUnitVariant.Status.REVIEW_NEEDED,
                                    previous.isIncludedInLocalizedFile(),
                                    null,
                                    operator);
                            return writeResult
                                .getTmTextUnitCurrentVariant()
                                .getTmTextUnitVariant()
                                .getId();
                          }));

      assertThat(writerRead.await(5, SECONDS)).isTrue();
      correctionFuture =
          executor.submit(
              () -> transactionService.apply(0, fixture.correction(), fixture.operatorUserId()));
      // An earlier optimistic read does not hold the source or current row hostage.
      ItemResult correction = correctionFuture.get(5, SECONDS);
      assertThat(correction.outcome()).isEqualTo(Outcome.APPLIED);
      releaseWriter.countDown();
      Future<Long> staleWriter = writerFuture;
      assertThatThrownBy(() -> staleWriter.get(5, SECONDS))
          .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);

      TMTextUnitCurrentVariant stored =
          currentVariantRepository.findByLocale_IdAndTmTextUnit_Id(
              fixture.localeId(), fixture.tmTextUnitId());
      assertThat(stored.getTmTextUnitVariant().getId()).isEqualTo(correction.stored().variantId());
      assertThat(stored.getTmTextUnitVariant().getContent()).isEqualTo(CORRECTION_TARGET);
      assertThat(
              variantRepository.findAllByTmTextUnit_IdAndLocale_IdOrderByCreatedDateDesc(
                  fixture.tmTextUnitId(), fixture.localeId()))
          .extracting(TMTextUnitVariant::getContent)
          .doesNotContain(NEWER_TRANSLATOR_TARGET);
    } finally {
      releaseWriter.countDown();
      if (writerFuture != null) writerFuture.cancel(true);
      if (correctionFuture != null) correctionFuture.cancel(true);
      executor.shutdownNow();
      assertThat(executor.awaitTermination(5, SECONDS)).isTrue();
    }
  }

  @Test
  public void independentProjectsInTheSameLocaleDoNotWaitForEachOthersCorrections()
      throws Exception {
    Fixture first = createFixture(false, ReviewProjectType.NORMAL, "first-repository");
    Fixture second = createFixture(false, ReviewProjectType.NORMAL, "second-repository");
    assertThat(first.localeId()).isEqualTo(second.localeId());
    CountDownLatch firstIdentityRead = new CountDownLatch(1);
    CountDownLatch releaseFirst = new CountDownLatch(1);
    SourceChangeMetadataGuard observedMetadata =
        mock(SourceChangeMetadataGuard.class, delegatesTo(metadata));
    doAnswer(
            invocation -> {
              metadata.watch(invocation.getArgument(0, Repository.class));
              firstIdentityRead.countDown();
              await(releaseFirst);
              return null;
            })
        .when(observedMetadata)
        .watch(any(Repository.class));
    var firstService =
        new GuardedTranslationCorrectionTransactionService(
            reviewProjectTextUnitRepository,
            currentVariantRepository,
            userRepository,
            tmService,
            integrityChecks,
            entityManager,
            revisions,
            observedMetadata);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    Future<ItemResult> firstFuture = null;
    Future<ItemResult> secondFuture = null;
    try {
      firstFuture =
          executor.submit(
              () ->
                  requiresNewTransaction()
                      .execute(
                          ignored ->
                              firstService.apply(0, first.correction(), first.operatorUserId())));
      assertThat(firstIdentityRead.await(5, SECONDS)).isTrue();
      secondFuture =
          executor.submit(
              () -> transactionService.apply(0, second.correction(), second.operatorUserId()));

      // The second transaction must commit while the first still holds its project identity.
      assertThat(secondFuture.get(5, SECONDS).outcome()).isEqualTo(Outcome.APPLIED);
      assertThat(firstFuture.isDone()).isFalse();
      releaseFirst.countDown();
      assertThat(firstFuture.get(5, SECONDS).outcome()).isEqualTo(Outcome.APPLIED);
      for (Fixture fixture : List.of(first, second)) {
        assertThat(
                currentVariantRepository
                    .findByLocale_IdAndTmTextUnit_Id(fixture.localeId(), fixture.tmTextUnitId())
                    .getTmTextUnitVariant()
                    .getContent())
            .isEqualTo(CORRECTION_TARGET);
      }
    } finally {
      releaseFirst.countDown();
      if (firstFuture != null) firstFuture.cancel(true);
      if (secondFuture != null) secondFuture.cancel(true);
      executor.shutdownNow();
      assertThat(executor.awaitTermination(5, SECONDS)).isTrue();
    }
  }

  @Test
  public void concurrentProjectTypeChangeIsRevalidatedBeforeTranslationWrite() throws Exception {
    assertProjectChangeIsRejected(false);
  }

  @Test
  public void concurrentProjectLocaleChangeIsRevalidatedBeforeTranslationWrite() throws Exception {
    assertProjectChangeIsRejected(true);
  }

  private void assertProjectChangeIsRejected(boolean changeLocale) throws Exception {
    Fixture fixture = createFixture();
    Locale replacementLocale = localeService.findByBcp47Tag("de-DE");
    CountDownLatch revisionRead = new CountDownLatch(1);
    CountDownLatch releaseCorrection = new CountDownLatch(1);
    TMTextUnitRevisionService observedRevisions =
        mock(TMTextUnitRevisionService.class, delegatesTo(revisions));
    doAnswer(
            invocation -> {
              boolean registered =
                  revisions.watch(invocation.getArgument(0), invocation.getArgument(1));
              revisionRead.countDown();
              await(releaseCorrection);
              return registered;
            })
        .when(observedRevisions)
        .watch(any(), any());
    var correctionService =
        new GuardedTranslationCorrectionTransactionService(
            reviewProjectTextUnitRepository,
            currentVariantRepository,
            userRepository,
            tmService,
            integrityChecks,
            entityManager,
            observedRevisions,
            metadata);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    Future<ItemResult> correctionFuture = null;
    try {
      correctionFuture =
          executor.submit(
              () ->
                  requiresNewTransaction()
                      .execute(
                          ignored ->
                              correctionService.apply(
                                  0, fixture.correction(), fixture.operatorUserId())));
      assertThat(revisionRead.await(5, SECONDS)).isTrue();
      requiresNewTransaction()
          .executeWithoutResult(
              ignored -> {
                ReviewProject project =
                    reviewProjectRepository
                        .findById(fixture.correction().reviewProjectId())
                        .orElseThrow();
                if (changeLocale) project.setLocale(replacementLocale);
                else project.setType(ReviewProjectType.TERMINOLOGY);
                reviewProjectRepository.saveAndFlush(project);
              });
      releaseCorrection.countDown();
      ItemResult result = correctionFuture.get(5, SECONDS);
      assertThat(result.outcome()).isEqualTo(Outcome.CONFLICT);
      assertThat(result.code())
          .isEqualTo(changeLocale ? "LOCALE_MISMATCH" : "UNSUPPORTED_REVIEW_PROJECT_TYPE");
      assertThat(
              currentVariantRepository
                  .findByLocale_IdAndTmTextUnit_Id(fixture.localeId(), fixture.tmTextUnitId())
                  .getTmTextUnitVariant()
                  .getId())
          .isEqualTo(fixture.correction().expectedCurrentVariantId());
      assertThat(
              variantRepository.findAllByTmTextUnit_IdAndLocale_IdOrderByCreatedDateDesc(
                  fixture.tmTextUnitId(), fixture.localeId()))
          .extracting(TMTextUnitVariant::getContent)
          .doesNotContain(CORRECTION_TARGET);
    } finally {
      releaseCorrection.countDown();
      if (correctionFuture != null) correctionFuture.cancel(true);
      executor.shutdownNow();
      assertThat(executor.awaitTermination(5, SECONDS)).isTrue();
    }
  }

  @Test
  public void concurrentRepositoryRenameRollsBackAtReadAfterWriteVerification() throws Exception {
    assertRepositoryMetadataChangeRollsBack(false);
  }

  @Test
  public void concurrentSourceLocaleChangeRollsBackAtFinalMetadataFence() throws Exception {
    assertRepositoryMetadataChangeRollsBack(true);
  }

  private void assertRepositoryMetadataChangeRollsBack(boolean changeSourceLocale)
      throws Exception {
    Fixture fixture = createFixture();
    Locale replacementSourceLocale = localeService.findByBcp47Tag("de-DE");
    CountDownLatch metadataRead = new CountDownLatch(1);
    CountDownLatch releaseCorrection = new CountDownLatch(1);
    SourceChangeMetadataGuard observedMetadata =
        mock(SourceChangeMetadataGuard.class, delegatesTo(metadata));
    doAnswer(
            invocation -> {
              metadata.watch(invocation.getArgument(0, Repository.class));
              metadataRead.countDown();
              await(releaseCorrection);
              return null;
            })
        .when(observedMetadata)
        .watch(any(Repository.class));
    var correctionService =
        new GuardedTranslationCorrectionTransactionService(
            reviewProjectTextUnitRepository,
            currentVariantRepository,
            userRepository,
            tmService,
            integrityChecks,
            entityManager,
            revisions,
            observedMetadata);
    ExecutorService executor = Executors.newSingleThreadExecutor();
    Future<ItemResult> correctionFuture = null;

    try {
      correctionFuture =
          executor.submit(
              () ->
                  requiresNewTransaction()
                      .execute(
                          ignored ->
                              correctionService.apply(
                                  0, fixture.correction(), fixture.operatorUserId())));
      assertThat(metadataRead.await(5, SECONDS)).isTrue();
      String renamed =
          requiresNewTransaction()
              .execute(
                  ignored -> {
                    Repository repository =
                        repositoryRepository.findById(fixture.repositoryId()).orElseThrow();
                    if (changeSourceLocale) {
                      // Source locale is an identity guard but is not part of the stored-target
                      // read-back receipt, so this change reaches the final metadata fence.
                      repository.setSourceLocale(replacementSourceLocale);
                    } else {
                      repository.setName(repository.getName() + "-renamed");
                    }
                    repositoryRepository.saveAndFlush(repository);
                    return repository.getName();
                  });
      releaseCorrection.countDown();
      Future<ItemResult> staleCorrection = correctionFuture;
      if (changeSourceLocale) {
        assertThatThrownBy(() -> staleCorrection.get(5, SECONDS))
            .hasCauseInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(
                repositoryRepository
                    .findById(fixture.repositoryId())
                    .orElseThrow()
                    .getSourceLocale()
                    .getId())
            .isEqualTo(replacementSourceLocale.getId());
      } else {
        assertThatThrownBy(() -> staleCorrection.get(5, SECONDS))
            .hasCauseInstanceOf(
                GuardedTranslationCorrectionTransactionService.CorrectionExecutionException.class)
            .satisfies(
                failure ->
                    assertThat(
                            ((GuardedTranslationCorrectionTransactionService
                                        .CorrectionExecutionException)
                                    failure.getCause())
                                .getCode())
                        .isEqualTo("READ_AFTER_WRITE_VERIFICATION_FAILED"));
      }
      assertThat(repositoryRepository.findById(fixture.repositoryId()).orElseThrow().getName())
          .isEqualTo(renamed);

      TMTextUnitCurrentVariant stored =
          currentVariantRepository.findByLocale_IdAndTmTextUnit_Id(
              fixture.localeId(), fixture.tmTextUnitId());
      assertThat(stored.getTmTextUnitVariant().getContent()).isEqualTo(OLD_TARGET);
      assertThat(
              variantRepository.findAllByTmTextUnit_IdAndLocale_IdOrderByCreatedDateDesc(
                  fixture.tmTextUnitId(), fixture.localeId()))
          .extracting(TMTextUnitVariant::getContent)
          .doesNotContain(CORRECTION_TARGET);
    } finally {
      releaseCorrection.countDown();
      if (correctionFuture != null) correctionFuture.cancel(true);
      executor.shutdownNow();
      assertThat(executor.awaitTermination(5, SECONDS)).isTrue();
    }
  }

  private Fixture createFixture() throws Exception {
    return createFixture(false, ReviewProjectType.NORMAL, "repository");
  }

  private Fixture createSourceLocaleFixture() throws Exception {
    return createFixture(true, ReviewProjectType.NORMAL, "repository");
  }

  private Fixture createTerminologyFixture(ReviewProjectType type) throws Exception {
    return createFixture(false, type, "repository-" + type.name());
  }

  private Fixture createFixture(
      boolean useSourceLocale, ReviewProjectType projectType, String repositoryName)
      throws Exception {
    Repository repository =
        repositoryService.createRepository(testIdWatcher.getEntityName(repositoryName));
    Asset asset =
        assetService.createAssetWithContent(repository.getId(), "path/to/messages.json", "{}");
    TMTextUnit textUnit =
        tmService.addTMTextUnit(
            repository.getTm().getId(), asset.getId(), "greeting", "Hello", null);
    Locale locale =
        useSourceLocale ? repository.getSourceLocale() : localeService.findByBcp47Tag("fr-FR");
    TMTextUnitVariant oldVariant;
    String expectedOldTarget;
    String replacementTarget;
    if (useSourceLocale) {
      oldVariant =
          currentVariantRepository
              .findByLocale_IdAndTmTextUnit_Id(locale.getId(), textUnit.getId())
              .getTmTextUnitVariant();
      expectedOldTarget = textUnit.getContent();
      replacementTarget = SOURCE_CORRECTION_TARGET;
    } else {
      oldVariant =
          tmService.addCurrentTMTextUnitVariant(
              textUnit.getId(),
              locale.getId(),
              OLD_TARGET,
              TMTextUnitVariant.Status.APPROVED,
              true);
      expectedOldTarget = OLD_TARGET;
      replacementTarget = CORRECTION_TARGET;
    }

    ReviewProject reviewProject = new ReviewProject();
    reviewProject.setType(projectType);
    reviewProject.setLocale(locale);
    reviewProject.setDueDate(ZonedDateTime.now().plusDays(1));
    reviewProject = reviewProjectRepository.saveAndFlush(reviewProject);

    ReviewProjectTextUnit reviewProjectTextUnit = new ReviewProjectTextUnit();
    reviewProjectTextUnit.setReviewProject(reviewProject);
    reviewProjectTextUnit.setTmTextUnit(textUnit);
    reviewProjectTextUnit.setTmTextUnitVariant(oldVariant);
    reviewProjectTextUnit = reviewProjectTextUnitRepository.saveAndFlush(reviewProjectTextUnit);

    Long operatorUserId = userService.getCurrentUser().orElseThrow().getId();
    Correction correction =
        new Correction(
            reviewProject.getId(),
            reviewProjectTextUnit.getId(),
            repository.getId(),
            repository.getName(),
            locale.getBcp47Tag(),
            textUnit.getId(),
            oldVariant.getId(),
            expectedOldTarget,
            replacementTarget);
    return new Fixture(
        correction,
        operatorUserId,
        repository.getId(),
        repository.getTm().getId(),
        asset.getId(),
        textUnit.getId(),
        locale.getId());
  }

  private TransactionTemplate requiresNewTransaction() {
    TransactionTemplate template = new TransactionTemplate(transactionManager);
    template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    return template;
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, SECONDS)) {
        throw new AssertionError("Timed out waiting to release concurrent writer");
      }
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new AssertionError("Interrupted while waiting to release concurrent writer", exception);
    }
  }

  private record Fixture(
      Correction correction,
      Long operatorUserId,
      Long repositoryId,
      Long tmId,
      Long assetId,
      Long tmTextUnitId,
      Long localeId) {}
}
