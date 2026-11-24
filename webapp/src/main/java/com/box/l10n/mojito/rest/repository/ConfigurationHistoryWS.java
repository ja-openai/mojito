package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryPage;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.Scope;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationRepository;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ConfigurationHistoryWS {
  private final ConfigurationHistoryService configurationHistoryService;
  private final RepositoryRepository repositoryRepository;
  private final IntegrityCheckerConfigurationRepository integrityCheckerConfigurationRepository;

  public ConfigurationHistoryWS(
      ConfigurationHistoryService configurationHistoryService,
      RepositoryRepository repositoryRepository,
      IntegrityCheckerConfigurationRepository integrityCheckerConfigurationRepository) {
    this.configurationHistoryService = configurationHistoryService;
    this.repositoryRepository = repositoryRepository;
    this.integrityCheckerConfigurationRepository = integrityCheckerConfigurationRepository;
  }

  @GetMapping("/api/repositories/{id}/settings/history")
  public HistoryPage repositoryHistory(
      @PathVariable Long id, @RequestParam(required = false) Long beforeId)
      throws RepositoryWithIdNotFoundException {
    repositoryRepository
        .findNoGraphById(id)
        .filter(repo -> !Boolean.TRUE.equals(repo.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(id));
    return page(Scope.REPOSITORY, id, beforeId);
  }

  @GetMapping("/api/translation-locales/history")
  public HistoryPage translationLocalesHistory(@RequestParam(required = false) Long beforeId) {
    return page(Scope.TRANSLATION_LOCALES, null, beforeId);
  }

  @GetMapping("/api/generation-excluded-locales/history")
  public HistoryPage generationExclusionsHistory(@RequestParam(required = false) Long beforeId) {
    return page(Scope.GENERATION_EXCLUSIONS, null, beforeId);
  }

  @GetMapping("/api/integrity-checker-configurations/{id}/history")
  public HistoryPage checkerConfigurationHistory(
      @PathVariable long id, @RequestParam(required = false) Long beforeId) {
    validateCursor(beforeId);
    if (!integrityCheckerConfigurationRepository.existsById(id))
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Checker configuration not found");
    return configurationHistoryService.checkerConfigurationHistory(id, beforeId);
  }

  private HistoryPage page(Scope scope, Long repositoryId, Long beforeId) {
    validateCursor(beforeId);
    return configurationHistoryService.page(scope, repositoryId, beforeId);
  }

  private void validateCursor(Long beforeId) {
    if (beforeId != null && beforeId <= 0)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "History cursor must be positive");
  }
}
