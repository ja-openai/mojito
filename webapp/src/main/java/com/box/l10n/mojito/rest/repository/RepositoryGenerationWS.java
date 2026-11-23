package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.repository.GlobalGenerationService;
import com.box.l10n.mojito.service.repository.RepositoryGenerationService;
import com.fasterxml.jackson.annotation.JsonInclude;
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
  private final GlobalGenerationService globalGenerationService;

  public RepositoryGenerationWS(
      RepositoryGenerationService repositoryGenerationService,
      GlobalGenerationService globalGenerationService) {
    this.globalGenerationService = globalGenerationService;
    this.repositoryGenerationService = repositoryGenerationService;
  }

  public record RepositoryGenerationExclusions(
      List<String> globalLocaleTags,
      @JsonInclude(JsonInclude.Include.ALWAYS) List<String> overrideLocaleTags,
      List<String> effectiveLocaleTags) {}

  public record UpdateGenerationExclusionOverrideRequest(
      @JsonProperty(required = true) List<String> overrideLocaleTags) {}

  @GetMapping
  public List<String> getExcludedLocaleTags(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return repositoryGenerationService.getOverride(repositoryId).orElseGet(List::of);
  }

  @GetMapping("/override")
  public RepositoryGenerationExclusions getOverride(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return exclusions(repositoryGenerationService.getOverride(repositoryId).orElse(null));
  }

  @PutMapping("/override")
  public RepositoryGenerationExclusions updateOverride(
      @PathVariable Long repositoryId,
      @RequestBody UpdateGenerationExclusionOverrideRequest request)
      throws RepositoryWithIdNotFoundException {
    if (request.overrideLocaleTags() == null) {
      repositoryGenerationService.clearOverride(repositoryId);
      return exclusions(null);
    }
    return exclusions(updateExcludedLocaleTags(repositoryId, request.overrideLocaleTags()));
  }

  private RepositoryGenerationExclusions exclusions(List<String> override) {
    List<String> global = globalGenerationService.getExcludedLocaleTags();
    return new RepositoryGenerationExclusions(
        global, override, override == null ? global : override);
  }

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
