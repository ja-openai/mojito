package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.repository.RepositoryGenerationService;
import com.box.l10n.mojito.service.repository.RepositoryGenerationService.Settings;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/repositories/{repositoryId}/generation-excluded-locales")
public class RepositoryGenerationWS {

  private final RepositoryGenerationService repositoryGenerationService;

  public RepositoryGenerationWS(RepositoryGenerationService repositoryGenerationService) {
    this.repositoryGenerationService = repositoryGenerationService;
  }

  @GetMapping
  public List<String> getExcludedLocaleTags(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return repositoryGenerationService.getExcludedLocaleTags(repositoryId);
  }

  @GetMapping("/settings")
  public Settings getSettings(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return repositoryGenerationService.getSettings(repositoryId);
  }

  @PutMapping("/override")
  public Settings updateOverride(
      @PathVariable Long repositoryId, @RequestBody OverrideRequest request)
      throws RepositoryWithIdNotFoundException {
    try {
      return repositoryGenerationService.updateOverride(repositoryId, request.overrideLocaleTags());
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
    }
  }

  public record OverrideRequest(@JsonProperty(required = true) List<String> overrideLocaleTags) {}

  @PutMapping
  public List<String> updateExcludedLocaleTags(
      @PathVariable Long repositoryId, @RequestBody List<String> localeTags)
      throws RepositoryWithIdNotFoundException {
    try {
      return repositoryGenerationService.updateExcludedLocaleTags(repositoryId, localeTags);
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
    }
  }
}
