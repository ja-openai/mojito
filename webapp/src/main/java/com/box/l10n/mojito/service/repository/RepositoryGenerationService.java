package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryGenerationSettings;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RepositoryGenerationService {

  public record Settings(
      List<String> globalLocaleTags,
      @JsonInclude(JsonInclude.Include.ALWAYS) List<String> overrideLocaleTags,
      List<String> effectiveLocaleTags) {}

  private final RepositoryRepository repositoryRepository;
  private final LocaleService localeService;
  private final GlobalGenerationService globalGenerationService;
  private final RepositoryGenerationSettingsRepository repositoryGenerationSettingsRepository;
  @Autowired TranslationLocaleSettingsStore translationLocaleSettings;
  @Autowired ConfigurationHistoryService history;

  public RepositoryGenerationService(
      RepositoryRepository repositoryRepository,
      LocaleService localeService,
      GlobalGenerationService globalGenerationService,
      RepositoryGenerationSettingsRepository repositoryGenerationSettingsRepository) {
    this.repositoryRepository = repositoryRepository;
    this.localeService = localeService;
    this.globalGenerationService = globalGenerationService;
    this.repositoryGenerationSettingsRepository = repositoryGenerationSettingsRepository;
  }

  @Transactional(readOnly = true)
  public Set<String> getEffectiveExcludedLocaleTags(Repository repository) {
    if (repository != null && repository.getId() != null) {
      var override = repositoryGenerationSettingsRepository.findById(repository.getId());
      if (override.isPresent()) {
        return Set.copyOf(override.get().getExcludedLocaleTags());
      }
    }
    return Set.copyOf(globalGenerationService.getExcludedLocaleTags());
  }

  @Transactional(readOnly = true)
  public List<String> getExcludedLocaleTags(Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    getRepository(repositoryId);
    return getStoredExcludedLocaleTags(repositoryId);
  }

  @Transactional(readOnly = true)
  public Settings getSettings(Long repositoryId) throws RepositoryWithIdNotFoundException {
    getRepository(repositoryId);
    return settings(repositoryId);
  }

  @Transactional
  public List<String> updateExcludedLocaleTags(Long repositoryId, List<String> localeTags)
      throws RepositoryWithIdNotFoundException {
    if (localeTags == null) throw new IllegalArgumentException("Provide a locale list");
    return updateOverride(repositoryId, localeTags).overrideLocaleTags();
  }

  @Transactional
  public Settings updateOverride(Long repositoryId, List<String> localeTags)
      throws RepositoryWithIdNotFoundException {
    return updateOverride(repositoryId, localeTags, true);
  }

  @Transactional
  Settings updateOverrideWithoutHistory(Long repositoryId, List<String> localeTags)
      throws RepositoryWithIdNotFoundException {
    return updateOverride(repositoryId, localeTags, false);
  }

  /** Refresh before a combined settings writer takes its history snapshot. */
  @Transactional
  public void prepareForRepositorySettings(Long repositoryId) {
    translationLocaleSettings.watch();
    repositoryGenerationSettingsRepository
        .findById(repositoryId)
        .ifPresent(translationLocaleSettings::refreshForWrite);
  }

  private Settings updateOverride(Long repositoryId, List<String> localeTags, boolean recordHistory)
      throws RepositoryWithIdNotFoundException {
    translationLocaleSettings.watchLocaleTags();
    getRepositoryForUpdate(repositoryId);
    List<String> normalized =
        localeTags == null
            ? null
            : GenerationExcludedLocaleTags.normalize(localeTags, localeService, null);
    prepareForRepositorySettings(repositoryId);
    Map<String, Object> before = snapshot(settings(repositoryId));
    if (normalized == null) {
      repositoryGenerationSettingsRepository
          .findById(repositoryId)
          .ifPresent(repositoryGenerationSettingsRepository::delete);
    } else {
      saveOverride(repositoryId, normalized);
    }
    Settings after = settings(repositoryId);
    if (recordHistory)
      history.record(
          "REPOSITORY", repositoryId, "GENERATION_EXCLUSIONS_UPDATED", before, snapshot(after));
    return after;
  }

  static Map<String, Object> snapshot(Settings settings) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("generationExcludedLocaleTags", settings.overrideLocaleTags());
    snapshot.put("effectiveGenerationExcludedLocaleTags", settings.effectiveLocaleTags());
    return snapshot;
  }

  private void saveOverride(Long repositoryId, List<String> exclusions) {
    RepositoryGenerationSettings settings =
        repositoryGenerationSettingsRepository
            .findById(repositoryId)
            .orElseGet(RepositoryGenerationSettings::new);
    settings.setRepositoryId(repositoryId);
    settings.setExcludedLocaleTags(exclusions);
    translationLocaleSettings.created(repositoryGenerationSettingsRepository.save(settings));
  }

  private Settings settings(Long repositoryId) {
    List<String> global = globalGenerationService.getExcludedLocaleTags();
    List<String> override =
        repositoryGenerationSettingsRepository
            .findById(repositoryId)
            .map(RepositoryGenerationSettings::getExcludedLocaleTags)
            .orElse(null);
    return new Settings(global, override, override == null ? global : override);
  }

  private List<String> getStoredExcludedLocaleTags(Long repositoryId) {
    return repositoryGenerationSettingsRepository
        .findById(repositoryId)
        .map(RepositoryGenerationSettings::getExcludedLocaleTags)
        .orElseGet(List::of);
  }

  private Repository getRepository(Long repositoryId) throws RepositoryWithIdNotFoundException {
    return repositoryRepository
        .findNoGraphById(repositoryId)
        .filter(repository -> !Boolean.TRUE.equals(repository.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
  }

  private Repository getRepositoryForUpdate(Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    var found = repositoryRepository.findNoGraphById(repositoryId);
    found.ifPresent(translationLocaleSettings::refreshForWrite);
    return found
        .filter(repository -> !Boolean.TRUE.equals(repository.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
  }
}
