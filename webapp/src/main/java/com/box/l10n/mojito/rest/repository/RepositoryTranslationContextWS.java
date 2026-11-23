package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.RepositoryContext;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/repositories/{repositoryId}/translation-context")
public class RepositoryTranslationContextWS {

  private final AiTranslateAutomationConfigService configService;

  public RepositoryTranslationContextWS(AiTranslateAutomationConfigService configService) {
    this.configService = configService;
  }

  @GetMapping
  public RepositoryContext getContext(@PathVariable Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return configService.getRepositoryContext(repositoryId);
  }

  @PutMapping
  public RepositoryContext updateContext(
      @PathVariable Long repositoryId, @RequestBody UpdateContextRequest request)
      throws RepositoryWithIdNotFoundException {
    try {
      return configService.updateRepositoryContext(repositoryId, request.overrideMode());
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
    }
  }

  public record UpdateContextRequest(@JsonProperty(required = true) String overrideMode) {}
}
