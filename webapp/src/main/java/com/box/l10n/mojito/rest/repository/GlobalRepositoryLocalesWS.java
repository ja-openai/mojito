package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.repository.GlobalGenerationService;
import com.box.l10n.mojito.service.repository.RepositoryLocaleCreationException;
import com.box.l10n.mojito.service.repository.RepositoryTargetLocalesService;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class GlobalRepositoryLocalesWS {

  private final RepositoryTargetLocalesService repositoryTargetLocalesService;
  private final GlobalGenerationService globalGenerationService;

  public GlobalRepositoryLocalesWS(
      RepositoryTargetLocalesService repositoryTargetLocalesService,
      GlobalGenerationService globalGenerationService) {
    this.repositoryTargetLocalesService = repositoryTargetLocalesService;
    this.globalGenerationService = globalGenerationService;
  }

  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record GlobalRepositoryLocales(
      List<String> targetLocaleTags, List<String> generationExcludedLocaleTags) {}

  @PatchMapping("/api/global-settings/repository-locales")
  @Transactional(rollbackFor = RepositoryLocaleCreationException.class)
  public GlobalRepositoryLocales update(@RequestBody GlobalRepositoryLocales changes)
      throws RepositoryLocaleCreationException {
    List<String> targets = changes.targetLocaleTags();
    if (targets != null) {
      targets = repositoryTargetLocalesService.updateGlobalLocaleTags(targets);
    }
    List<String> exclusions = changes.generationExcludedLocaleTags();
    if (exclusions != null) {
      exclusions = globalGenerationService.updateExcludedLocaleTags(exclusions);
    }
    return new GlobalRepositoryLocales(targets, exclusions);
  }

  @ExceptionHandler({IllegalArgumentException.class, RepositoryLocaleCreationException.class})
  public ResponseEntity<String> invalidLocales(Exception exception) {
    return ResponseEntity.badRequest().body(exception.getMessage());
  }
}
