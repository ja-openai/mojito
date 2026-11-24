package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryPage;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Selection;
import com.box.l10n.mojito.service.repository.RepositoryLocaleCreationException;
import com.box.l10n.mojito.service.repository.RepositorySettingsService;
import com.box.l10n.mojito.service.repository.RepositorySettingsService.Settings;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/repositories/{repositoryId}/settings")
public class RepositorySettingsWS {
  private final RepositorySettingsService service;

  public RepositorySettingsWS(RepositorySettingsService service) {
    this.service = service;
  }

  public record UpdateRequest(
      @JsonProperty(required = true) List<String> targetLocaleTags,
      @JsonProperty(required = true) String contextMode,
      @JsonProperty(required = true) List<String> generationExcludedLocaleTags,
      Selection integrityCheckers) {}

  @GetMapping
  public Settings getSettings(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return service.getSettings(repositoryId);
  }

  @PutMapping
  public Settings updateSettings(
      @PathVariable Long repositoryId, @RequestBody UpdateRequest request)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    return service.updateSettings(
        repositoryId,
        request.targetLocaleTags(),
        request.contextMode(),
        request.generationExcludedLocaleTags(),
        request.integrityCheckers());
  }

  @GetMapping("/history")
  public HistoryPage getHistory(
      @PathVariable Long repositoryId, @RequestParam(required = false) Long beforeId)
      throws RepositoryWithIdNotFoundException {
    return service.getHistory(repositoryId, beforeId);
  }

  @ExceptionHandler({IllegalArgumentException.class, RepositoryLocaleCreationException.class})
  public ResponseEntity<String> invalidSettings(Exception exception) {
    return ResponseEntity.badRequest().body(exception.getMessage());
  }
}
