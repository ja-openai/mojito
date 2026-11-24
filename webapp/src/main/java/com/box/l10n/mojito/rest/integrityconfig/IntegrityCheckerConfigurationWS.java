package com.box.l10n.mojito.rest.integrityconfig;

import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration.Rule;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerType;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.Configuration;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationService.RepositorySelection;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class IntegrityCheckerConfigurationWS {
  private final IntegrityCheckerConfigurationService integrityCheckerConfigurationService;

  public IntegrityCheckerConfigurationWS(
      IntegrityCheckerConfigurationService integrityCheckerConfigurationService) {
    this.integrityCheckerConfigurationService = integrityCheckerConfigurationService;
  }

  public record Catalog(
      List<Configuration> configurations, List<IntegrityCheckerType> checkerTypes) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Settings(
      Long configurationId,
      String configurationName,
      List<Rule> localRules,
      List<Rule> effectiveRules) {
    static Settings from(RepositorySelection selection) {
      var configuration = selection.configuration();
      var localRules = selection.localRules();
      return configuration == null
          ? new Settings(null, null, localRules, localRules)
          : new Settings(
              configuration.getId(), configuration.getName(), localRules, configuration.getRules());
    }
  }

  public record UpdateRequest(
      @JsonProperty(required = true) String name,
      @JsonProperty(required = true) List<Rule> rules) {}

  public record Selection(@JsonProperty(required = true) Long configurationId) {}

  @GetMapping("/api/integrity-checker-configurations")
  public Catalog catalog() {
    return new Catalog(
        integrityCheckerConfigurationService.configurations(),
        List.of(IntegrityCheckerType.values()));
  }

  @PostMapping("/api/integrity-checker-configurations")
  public Configuration create(@RequestBody UpdateRequest request) {
    return integrityCheckerConfigurationService.save(null, request.name(), request.rules());
  }

  @PutMapping("/api/integrity-checker-configurations/{id}")
  public Configuration update(@PathVariable Long id, @RequestBody UpdateRequest request) {
    return integrityCheckerConfigurationService.save(id, request.name(), request.rules());
  }

  @GetMapping("/api/repositories/{repositoryId}/integrity-checkers")
  public Settings settings(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return Settings.from(integrityCheckerConfigurationService.getSettings(repositoryId));
  }

  @PutMapping("/api/repositories/{repositoryId}/integrity-checkers")
  public Settings select(@PathVariable Long repositoryId, @RequestBody Selection selection)
      throws RepositoryWithIdNotFoundException {
    return Settings.from(
        integrityCheckerConfigurationService.updateSelection(
            repositoryId, selection.configurationId()));
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<String> invalid(IllegalArgumentException exception) {
    return ResponseEntity.badRequest().body(exception.getMessage());
  }
}
