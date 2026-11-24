package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryGenerationSettings;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RepositoryGenerationService {

  private final RepositoryRepository repositoryRepository;
  private final LocaleService localeService;
  private final GlobalGenerationService globalGenerationService;
  private final RepositoryGenerationSettingsRepository repositoryGenerationSettingsRepository;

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
    if (repository == null || repository.getId() == null) {
      return Set.copyOf(globalGenerationService.getExcludedLocaleTags());
    }
    return Set.copyOf(
        findOverride(repository.getId()).orElseGet(globalGenerationService::getExcludedLocaleTags));
  }

  @Transactional(readOnly = true)
  public Optional<List<String>> getOverride(Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    requireRepository(repositoryId);
    return findOverride(repositoryId);
  }

  @Transactional
  public List<String> updateExcludedLocaleTags(Long repositoryId, List<String> localeTags)
      throws RepositoryWithIdNotFoundException {
    requireRepository(repositoryId);
    List<String> exclusions = GenerationExcludedLocaleTags.normalize(localeTags, localeService);
    RepositoryGenerationSettings settings =
        repositoryGenerationSettingsRepository
            .findById(repositoryId)
            .orElseGet(RepositoryGenerationSettings::new);
    settings.setRepositoryId(repositoryId);
    settings.setExcludedLocaleTags(exclusions);
    repositoryGenerationSettingsRepository.save(settings);
    return exclusions;
  }

  @Transactional
  public void clearOverride(Long repositoryId) throws RepositoryWithIdNotFoundException {
    requireRepository(repositoryId);
    repositoryGenerationSettingsRepository
        .findById(repositoryId)
        .ifPresent(settings -> settings.setExcludedLocaleTags(null));
  }

  private Optional<List<String>> findOverride(Long repositoryId) {
    return repositoryGenerationSettingsRepository
        .findById(repositoryId)
        .map(RepositoryGenerationSettings::getExcludedLocaleTags);
  }

  private void requireRepository(Long repositoryId) throws RepositoryWithIdNotFoundException {
    repositoryRepository
        .findNoGraphById(repositoryId)
        .filter(repository -> !Boolean.TRUE.equals(repository.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
  }
}
