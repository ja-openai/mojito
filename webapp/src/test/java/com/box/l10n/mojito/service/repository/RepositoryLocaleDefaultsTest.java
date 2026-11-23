package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assert.assertThrows;

import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.test.TestIdWatcher;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.transaction.annotation.Transactional;

public class RepositoryLocaleDefaultsTest extends ServiceTestBase {

  @Autowired RepositoryService repositoryService;
  @Autowired GlobalSettingsRepository globalSettingsRepository;
  @Autowired RepositoryTargetLocalesService repositoryTargetLocalesService;
  @Autowired LocaleService localeService;
  @Autowired EntityManager entityManager;
  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();

  @Test
  @Transactional
  public void bulkAdoptionReplacesOnlyTheSelectedOverridesIncludingAnEmptyGlobalList()
      throws Exception {
    var english = localeService.findByBcp47Tag("en");
    var first =
        repositoryService.createRepositoryWithLocaleOverride(
            testIdWatcher.getEntityName("first"), "", english, false);
    var second =
        repositoryService.createRepositoryWithLocaleOverride(
            testIdWatcher.getEntityName("second"), "", english, false);
    var untouched =
        repositoryService.createRepositoryWithLocaleOverride(
            testIdWatcher.getEntityName("untouched"), "", english, false);
    repositoryTargetLocalesService.updateOverride(first.getId(), List.of("de-DE"));
    repositoryTargetLocalesService.updateGlobalLocaleTags(List.of());
    var result =
        repositoryTargetLocalesService.applyGlobalLocaleTags(
            List.of(second.getId(), first.getId(), first.getId()));
    assertThat(result.repositoryIds()).containsExactly(first.getId(), second.getId());
    assertThat(result.globalLocaleTags()).isEmpty();
    entityManager.flush();
    entityManager.clear();
    var firstLocales = repositoryTargetLocalesService.getTargetLocales(first.getId());
    assertThat(firstLocales.targetLocaleTags()).isEmpty();
    assertThat(firstLocales.overrideLocaleTags()).isNull();
    repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("en", "ja-JP"));
    assertThat(repositoryTargetLocalesService.getTargetLocales(second.getId()).targetLocaleTags())
        .containsExactly("ja-JP");
    assertThat(
            repositoryTargetLocalesService.getTargetLocales(untouched.getId()).overrideLocaleTags())
        .isEmpty();
  }

  @Test
  public void missingRepositoryRollsBackEarlierAdoptions() throws Exception {
    var repository =
        repositoryService.createRepositoryWithLocaleOverride(
            testIdWatcher.getEntityName("rollback"), "", localeService.findByBcp47Tag("en"), false);
    try {
      repositoryTargetLocalesService.updateOverride(repository.getId(), List.of("de-DE"));
      assertThrows(
          RepositoryWithIdNotFoundException.class,
          () ->
              repositoryTargetLocalesService.applyGlobalLocaleTags(
                  List.of(repository.getId(), Long.MAX_VALUE)));
      assertThat(
              repositoryTargetLocalesService
                  .getTargetLocales(repository.getId())
                  .overrideLocaleTags())
          .containsExactly("de-DE");
    } finally {
      repositoryService.deleteRepository(repository);
    }
  }

  @Test
  @Transactional
  public void globalChangesReachInheritingRepositoriesAndPreserveExplicitLists() throws Exception {
    repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("fr-FR", "ja-JP"));
    var french = localeService.findByBcp47Tag("fr-FR");
    Repository inheriting =
        repositoryService.createRepository(
            testIdWatcher.getEntityName("inheriting"), "", french, false);
    Repository explicit =
        repositoryService.createRepository(
            testIdWatcher.getEntityName("explicit"),
            "",
            french,
            false,
            Set.of(),
            Set.of(new RepositoryLocale(null, localeService.findByBcp47Tag("de-DE"), true, null)));
    Repository managed =
        repositoryService.createRepositoryWithLocaleOverride(
            testIdWatcher.getEntityName("managed"), "", french, false);
    Repository hidden =
        repositoryService.createHiddenRepository(
            testIdWatcher.getEntityName("hidden"), "", french, false);

    assertThat(
            repositoryTargetLocalesService.getTargetLocales(inheriting.getId()).targetLocaleTags())
        .containsExactly("ja-JP");
    repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("fr-FR", "it-IT"));
    entityManager.flush();
    entityManager.clear();
    assertThat(repositoryTargetLocalesService.getGlobalLocaleTags())
        .containsExactly("fr-FR", "it-IT");
    assertThat(
            repositoryTargetLocalesService.getTargetLocales(inheriting.getId()).targetLocaleTags())
        .containsExactly("it-IT");
    assertThat(
            repositoryTargetLocalesService.getTargetLocales(explicit.getId()).overrideLocaleTags())
        .containsExactly("de-DE");
    assertThat(
            repositoryTargetLocalesService.getTargetLocales(managed.getId()).overrideLocaleTags())
        .isEmpty();
    assertThat(repositoryTargetLocalesService.getTargetLocales(hidden.getId()).overrideLocaleTags())
        .isEmpty();

    repositoryTargetLocalesService.updateOverride(inheriting.getId(), List.of());
    repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("de-DE"));
    assertThat(
            repositoryTargetLocalesService.getTargetLocales(inheriting.getId()).targetLocaleTags())
        .isEmpty();
    assertThat(
            repositoryTargetLocalesService
                .updateOverride(inheriting.getId(), null)
                .targetLocaleTags())
        .containsExactly("de-DE");
  }

  @Test
  @Transactional
  public void legacyLocaleEditsKeepTheirTargetsAfterGlobalDefaultsChange() throws Exception {
    Repository repository =
        repositoryService.createRepository(testIdWatcher.getEntityName("legacy"));
    entityManager.flush();
    entityManager.clear();
    repositoryService.addRepositoryLocale(repository, "fr-FR");
    assertThat(repository.getRepositoryLocales())
        .extracting(row -> row.getLocale().getBcp47Tag())
        .contains("fr-FR");
    Repository replacement =
        repositoryService.createRepository(testIdWatcher.getEntityName("replacement"));
    repositoryService.updateRepositoryLocales(
        replacement,
        Set.of(
            new RepositoryLocale(replacement, localeService.findByBcp47Tag("de-DE"), false, null)));

    repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("ja-JP"));
    entityManager.flush();
    entityManager.clear();
    assertThat(
            repositoryTargetLocalesService
                .getTargetLocales(repository.getId())
                .overrideLocaleTags())
        .containsExactly("fr-FR");
    assertThat(
            repositoryTargetLocalesService
                .getTargetLocales(replacement.getId())
                .overrideLocaleTags())
        .containsExactly("de-DE");
  }

  @Test
  @Transactional
  public void creationSeesTheGlobalSaveAlreadyInProgress() throws Exception {
    List<String> previous = repositoryTargetLocalesService.getGlobalLocaleTags();
    globalSettingsRepository.lockForTranslationLocaleChange();
    String name = testIdWatcher.getEntityName("new");
    CountDownLatch creating = new CountDownLatch(1);
    try (var executor = Executors.newSingleThreadExecutor()) {
      var created =
          executor.submit(
              () -> {
                creating.countDown();
                return repositoryService.createRepository(name);
              });
      try {
        assertThat(creating.await(5, TimeUnit.SECONDS)).isTrue();
        assertThrows(TimeoutException.class, () -> created.get(200, TimeUnit.MILLISECONDS));
        repositoryTargetLocalesService.updateGlobalLocaleTags(List.of("ja-JP"));
        TestTransaction.flagForCommit();
      } finally {
        TestTransaction.end();
      }
      Repository repository = created.get(10, TimeUnit.SECONDS);
      assertThat(
              repositoryTargetLocalesService
                  .getTargetLocales(repository.getId())
                  .targetLocaleTags())
          .containsExactly("ja-JP");
      repositoryService.deleteRepository(repository);
    } finally {
      repositoryTargetLocalesService.updateGlobalLocaleTags(previous);
    }
  }
}
