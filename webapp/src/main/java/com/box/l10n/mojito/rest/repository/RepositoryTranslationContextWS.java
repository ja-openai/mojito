package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateDefaults;
import com.fasterxml.jackson.annotation.JsonInclude;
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

  private final AiTranslateAutomationConfigService aiTranslateAutomationConfigService;

  public RepositoryTranslationContextWS(
      AiTranslateAutomationConfigService aiTranslateAutomationConfigService) {
    this.aiTranslateAutomationConfigService = aiTranslateAutomationConfigService;
  }

  public record RepositoryTranslationContext(
      @JsonInclude(JsonInclude.Include.ALWAYS) String overrideMode, String defaultMode) {}

  public record UpdateRepositoryTranslationContextRequest(
      @JsonProperty(required = true) String overrideMode) {}

  @GetMapping
  public RepositoryTranslationContext getTranslationContext(@PathVariable long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return new RepositoryTranslationContext(
        aiTranslateAutomationConfigService.getRepositoryContextOverride(repositoryId),
        AiTranslateDefaults.RELATED_STRINGS_TYPE);
  }

  @PutMapping
  public RepositoryTranslationContext updateTranslationContext(
      @PathVariable long repositoryId,
      @RequestBody UpdateRepositoryTranslationContextRequest request)
      throws RepositoryWithIdNotFoundException {
    try {
      return new RepositoryTranslationContext(
          aiTranslateAutomationConfigService.updateRepositoryContextOverride(
              repositoryId, request.overrideMode()),
          AiTranslateDefaults.RELATED_STRINGS_TYPE);
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
    }
  }
}
