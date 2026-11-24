package com.box.l10n.mojito.rest.integrityconfig;

import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryPage;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Catalog;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Configuration;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Rule;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Settings;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class IntegrityCheckerConfigurationWS {
  private final IntegrityCheckerConfigurationService service;

  public IntegrityCheckerConfigurationWS(IntegrityCheckerConfigurationService service) {
    this.service = service;
  }

  public record UpdateRequest(
      @JsonProperty(required = true) String name,
      @JsonProperty(required = true) List<Rule> rules) {}

  @GetMapping("/api/integrity-checker-configurations")
  public Catalog catalog() {
    return service.catalog();
  }

  @PostMapping("/api/integrity-checker-configurations")
  public Configuration create(@RequestBody UpdateRequest request) {
    return service.create(request.name(), request.rules());
  }

  @PutMapping("/api/integrity-checker-configurations/{id}")
  public Configuration update(@PathVariable Long id, @RequestBody UpdateRequest request) {
    return service.update(id, request.name(), request.rules());
  }

  @GetMapping("/api/integrity-checker-configurations/{id}/history")
  public HistoryPage history(@PathVariable Long id, @RequestParam(required = false) Long beforeId) {
    return service.getHistory(id, beforeId);
  }

  @GetMapping("/api/repositories/{repositoryId}/integrity-checkers")
  public Settings settings(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return service.getSettings(repositoryId);
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<String> invalid(IllegalArgumentException exception) {
    return ResponseEntity.badRequest().body(exception.getMessage());
  }
}
