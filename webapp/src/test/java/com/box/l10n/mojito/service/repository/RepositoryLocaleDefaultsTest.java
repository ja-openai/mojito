package com.box.l10n.mojito.service.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.RepositoryLocaleStatistic;
import com.box.l10n.mojito.service.assetintegritychecker.AssetIntegrityCheckerRepository;
import com.box.l10n.mojito.service.drop.exporter.DropExporterConfig;
import com.box.l10n.mojito.service.glossary.GlossaryRepository;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.repository.statistics.RepositoryLocaleStatisticRepository;
import com.box.l10n.mojito.service.repository.statistics.RepositoryStatisticRepository;
import com.box.l10n.mojito.service.screenshot.ScreenshotRunRepository;
import com.box.l10n.mojito.service.tm.TMRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Before;
import org.junit.Test;

/** Exercises actual locale mutation and creation without external database services. */
public class RepositoryLocaleDefaultsTest {
  private final RepositoryService service = new RepositoryService();
  private final Map<Long, Repository> repositories = new LinkedHashMap<>();
  private final Map<String, Locale> catalog = new LinkedHashMap<>();
  private final AtomicLong ids = new AtomicLong(1L);

  @Before
  public void setup() {
    service.repositoryRepository = mock(RepositoryRepository.class);
    service.repositoryLocaleRepository = mock(RepositoryLocaleRepository.class);
    service.assetIntegrityCheckerRepository = mock(AssetIntegrityCheckerRepository.class);
    service.tmRepository = mock(TMRepository.class);
    service.localeService = mock(LocaleService.class);
    service.repositoryStatisticRepository = mock(RepositoryStatisticRepository.class);
    service.repositoryLocaleStatisticRepository = mock(RepositoryLocaleStatisticRepository.class);
    service.screenshotRunRepository = mock(ScreenshotRunRepository.class);
    service.translationLocaleSettings = mock(TranslationLocaleSettingsStore.class);
    service.aiTranslateAutomationConfigService = mock(AiTranslateAutomationConfigService.class);
    service.dropExporterConfiguration = new DropExporterConfig();
    for (String tag : List.of("en", "fr", "fr-CA", "ja", "de")) {
      Locale locale = new Locale();
      locale.setId(ids.getAndIncrement());
      locale.setBcp47Tag(tag);
      catalog.put(tag, locale);
    }
    when(service.localeService.findByBcp47Tag(anyString()))
        .thenAnswer(invocation -> catalog.get(invocation.getArgument(0)));
    when(service.localeService.getDefaultLocale()).thenReturn(catalog.get("en"));
    when(service.translationLocaleSettings.watchLocaleTags()).thenReturn(List.of());
    when(service.repositoryRepository.save(any()))
        .thenAnswer(
            invocation -> {
              Repository repository = invocation.getArgument(0);
              if (repository.getId() == null) repository.setId(ids.getAndIncrement());
              repositories.put(repository.getId(), repository);
              return repository;
            });
    when(service.repositoryRepository.findNoGraphById(anyLong()))
        .thenAnswer(invocation -> Optional.ofNullable(repositories.get(invocation.getArgument(0))));
    when(service.tmRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    when(service.repositoryStatisticRepository.save(any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(service.screenshotRunRepository.save(any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(service.repositoryLocaleRepository.save(any()))
        .thenAnswer(
            invocation -> {
              RepositoryLocale locale = invocation.getArgument(0);
              if (locale.getId() == null) locale.setId(ids.getAndIncrement());
              return locale;
            });
    when(service.repositoryLocaleRepository.findByRepositoryAndLocale_Bcp47Tag(any(), anyString()))
        .thenAnswer(invocation -> findLocale(invocation.getArgument(0), invocation.getArgument(1)));
  }

  @Test
  public void renameAndDeleteJoinTheSettingsEpochBeforeReadingOrChangingMembership()
      throws Exception {
    Repository repository = new Repository();
    repository.setId(7L);
    repository.setName("example");
    service.renameRepository(repository, "example-renamed");
    var order = inOrder(service.translationLocaleSettings, service.repositoryRepository);
    order.verify(service.translationLocaleSettings).watch();
    order.verify(service.translationLocaleSettings).refreshForWrite(repository);
    order.verify(service.repositoryRepository).findByName("example-renamed");
    order.verify(service.repositoryRepository).save(repository);
    org.mockito.Mockito.clearInvocations(
        service.translationLocaleSettings, service.repositoryRepository);
    service.deleteRepository(repository);
    order = inOrder(service.translationLocaleSettings, service.repositoryRepository);
    order.verify(service.translationLocaleSettings).watch();
    order.verify(service.translationLocaleSettings).refreshForWrite(repository);
    order.verify(service.repositoryRepository).save(repository);
    assertThat(repository.getDeleted()).isTrue();
  }

  @Test
  public void ordinaryCreationInheritsDefaultsAndOmitsItsOwnSource() throws Exception {
    when(service.translationLocaleSettings.watchLocaleTags()).thenReturn(List.of("en", "fr", "ja"));
    Repository repository = service.createRepository("example", "", catalog.get("fr"), false);

    assertThat(repository.isTargetLocalesOverride()).isFalse();
    assertThat(repository.getHidden()).isFalse();
    assertThat(repository.getRepositoryLocales())
        .extracting(locale -> locale.getLocale().getBcp47Tag())
        .containsExactlyInAnyOrder("en", "fr", "ja");
    RepositoryLocale source = findLocale(repository, "fr");
    assertThat(source.getParentLocale()).isNull();
    assertThat(findLocale(repository, "en").getParentLocale()).isSameAs(source);
    assertThat(findLocale(repository, "ja").getParentLocale()).isSameAs(source);
    var order = inOrder(service.translationLocaleSettings, service.repositoryRepository);
    order.verify(service.translationLocaleSettings).watchLocaleTags();
    order.verify(service.repositoryRepository).findByName("example");
  }

  @Test
  public void managedAndHiddenRepositoriesStartWithTheirOwnEmptyTargetList() throws Exception {
    when(service.translationLocaleSettings.watchLocaleTags()).thenReturn(List.of("fr", "ja"));
    Repository managed = service.createRepositoryWithLocaleOverride("terms", "", null, false);
    Repository hidden = service.createHiddenRepository("hidden", "", null, false);

    for (Repository repository : List.of(managed, hidden)) {
      assertThat(repository.isTargetLocalesOverride()).isTrue();
      assertThat(repository.getRepositoryLocales()).hasSize(1);
      assertThat(findLocale(repository, "en").getParentLocale()).isNull();
    }
    assertThat(managed.getHidden()).isFalse();
    assertThat(hidden.getHidden()).isTrue();
  }

  @Test
  public void membershipUpdatesKeepExistingIdsParentsAndPartialTranslationFlags() throws Exception {
    Repository repository = service.createRepository("example");
    RepositoryLocale source = findLocale(repository, "en");
    RepositoryLocale french = existing(repository, "fr", source, true);
    RepositoryLocale canadian = existing(repository, "fr-CA", french, false);
    RepositoryLocale german = existing(repository, "de", source, true);
    Long frenchId = french.getId();
    Long canadianId = canadian.getId();
    repository.getRepositoryStatistic().setId(40L);
    RepositoryLocaleStatistic removedStatistic = new RepositoryLocaleStatistic();
    repository.getRepositoryStatistic().getRepositoryLocaleStatistics().add(removedStatistic);
    when(service.repositoryLocaleStatisticRepository.findByRepositoryStatisticIdAndLocaleId(
            40L, catalog.get("de").getId()))
        .thenReturn(removedStatistic);

    service.updateRepositoryTargetLocales(repository, Set.of("fr", "fr-CA", "ja"));

    assertThat(findLocale(repository, "fr")).isSameAs(french);
    assertThat(french.getId()).isEqualTo(frenchId);
    assertThat(findLocale(repository, "fr-CA")).isSameAs(canadian);
    assertThat(canadian.getId()).isEqualTo(canadianId);
    assertThat(canadian.getParentLocale()).isSameAs(french);
    assertThat(canadian.isToBeFullyTranslated()).isFalse();
    assertThat(findLocale(repository, "ja").getParentLocale()).isSameAs(source);
    assertThat(findLocale(repository, "de")).isNull();
    assertThat(repository.getRepositoryStatistic().getRepositoryLocaleStatistics()).isEmpty();
    verify(service.repositoryLocaleRepository).delete(german);
    verify(service.repositoryLocaleStatisticRepository).delete(removedStatistic);
    verify(service.repositoryLocaleRepository, never()).delete(source);
    verify(service.aiTranslateAutomationConfigService).markTranslationLocalesChanged();
    assertThat(repository.isTargetLocalesOverride()).isFalse();
  }

  @Test
  public void unchangedMembershipDoesNotInvalidateAutomation() throws Exception {
    Repository repository = service.createRepository("example");
    service.updateRepositoryTargetLocales(repository, Set.of());
    verifyNoInteractions(service.aiTranslateAutomationConfigService);
  }

  @Test
  public void removedChildrenAreDeletedBeforeTheirParents() throws Exception {
    Repository repository = service.createRepository("example");
    RepositoryLocale french = existing(repository, "fr", findLocale(repository, "en"), true);
    RepositoryLocale canadian = existing(repository, "fr-CA", french, false);
    repository.getRepositoryStatistic().setId(40L);

    service.updateRepositoryTargetLocales(repository, Set.of());

    var order = inOrder(service.repositoryLocaleRepository);
    order.verify(service.repositoryLocaleRepository).delete(canadian);
    order.verify(service.repositoryLocaleRepository).flush();
    order.verify(service.repositoryLocaleRepository).delete(french);
    order.verify(service.repositoryLocaleRepository).flush();
  }

  @Test
  public void legacyLocaleAdditionAndReplacementMakeTheListExplicit() throws Exception {
    Repository added = service.createRepository("added");
    service.addRepositoryLocale(added, "fr");
    assertThat(added.isTargetLocalesOverride()).isTrue();
    assertThat(findLocale(added, "fr")).isNotNull();

    Repository updated = service.createRepository("updated");
    service.updateRepositoryLocales(
        updated, Set.of(new RepositoryLocale(updated, catalog.get("ja"), false, null)));
    assertThat(updated.isTargetLocalesOverride()).isTrue();
    assertThat(findLocale(updated, "ja").isToBeFullyTranslated()).isFalse();
    verify(service.repositoryLocaleRepository).deleteByRepositoryAndParentLocaleIsNotNull(updated);
  }

  private RepositoryLocale existing(
      Repository repository, String tag, RepositoryLocale parent, boolean fullyTranslated) {
    RepositoryLocale locale =
        new RepositoryLocale(repository, catalog.get(tag), fullyTranslated, parent);
    locale.setId(ids.getAndIncrement());
    repository.getRepositoryLocales().add(locale);
    return locale;
  }

  @Test
  public void bulkAdoptionKeepsRetainedLocaleRowsAndTheirSettings() throws Exception {
    Repository repository = service.createRepository("example");
    repository.setTargetLocalesOverride(true);
    RepositoryLocale source = findLocale(repository, "en");
    RepositoryLocale french = existing(repository, "fr", source, true);
    RepositoryLocale canadian = existing(repository, "fr-CA", french, false);
    Long frenchId = french.getId();
    Long canadianId = canadian.getId();
    when(service.translationLocaleSettings.watchLocaleTags())
        .thenReturn(List.of("en", "fr", "fr-CA", "ja"));
    var targetLocales =
        new RepositoryTargetLocalesService(
            service.repositoryRepository,
            service.localeService,
            service,
            service.translationLocaleSettings,
            mock(GlossaryRepository.class));
    targetLocales.history =
        mock(com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.class);

    targetLocales.applyGlobalLocaleTags(List.of(repository.getId()));

    assertThat(repository.isTargetLocalesOverride()).isFalse();
    assertThat(findLocale(repository, "fr")).isSameAs(french);
    assertThat(french.getId()).isEqualTo(frenchId);
    assertThat(findLocale(repository, "fr-CA")).isSameAs(canadian);
    assertThat(canadian.getId()).isEqualTo(canadianId);
    assertThat(canadian.getParentLocale()).isSameAs(french);
    assertThat(canadian.isToBeFullyTranslated()).isFalse();
    assertThat(findLocale(repository, "ja").getParentLocale()).isSameAs(source);
    verify(service.aiTranslateAutomationConfigService).markTranslationLocalesChanged();
  }

  @Test
  public void legacyAdditionAlsoUpdatesTheDetachedCallerRepository() throws Exception {
    Repository locked = service.createRepository("example");
    Repository detached = new Repository();
    detached.setId(locked.getId());
    detached.setSourceLocale(locked.getSourceLocale());

    RepositoryLocale added = service.addRepositoryLocale(detached, "fr");

    assertThat(detached.isTargetLocalesOverride()).isTrue();
    assertThat(locked.isTargetLocalesOverride()).isTrue();
    assertThat(detached.getRepositoryLocales()).contains(added);
    assertThat(findLocale(locked, "fr")).isSameAs(added);
  }

  @Test
  public void legacyCreationWithAnExplicitListDoesNotAddTheGlobalDefaults() throws Exception {
    when(service.translationLocaleSettings.watchLocaleTags()).thenReturn(List.of("fr", "ja"));
    RepositoryLocale requested = new RepositoryLocale(null, catalog.get("de"), false, null);

    Repository repository =
        service.createRepository(
            "example", "", catalog.get("en"), false, Set.of(), Set.of(requested));

    assertThat(repository.isTargetLocalesOverride()).isTrue();
    assertThat(repository.getRepositoryLocales())
        .extracting(locale -> locale.getLocale().getBcp47Tag())
        .containsExactlyInAnyOrder("en", "de");
    assertThat(findLocale(repository, "de").isToBeFullyTranslated()).isFalse();
  }

  private RepositoryLocale findLocale(Repository repository, String tag) {
    return repository.getRepositoryLocales().stream()
        .filter(locale -> locale.getLocale().getBcp47Tag().equals(tag))
        .findFirst()
        .orElse(null);
  }
}
