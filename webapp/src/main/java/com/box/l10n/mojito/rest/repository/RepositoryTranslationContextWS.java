package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Status;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.RecommendationPreference;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.RepositoryContext;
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

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record RepositoryTranslationContext(
      String overrideMode,
      String defaultMode,
      Mode recommendationMode,
      String configuredTranslateType,
      String configuredRelatedStringsType,
      Status recommendationStatus,
      String recommendedTranslateType,
      String recommendedRelatedStringsType,
      String effectiveTranslateType,
      String effectiveRelatedStringsType,
      Mode defaultRecommendationMode,
      Mode effectiveRecommendationMode) {
    RepositoryTranslationContext(RepositoryContext context) {
      this(
          context.overrideMode(),
          context.defaultMode(),
          context.recommendationMode(),
          context.configuredTranslateType(),
          context.configuredRelatedStringsType(),
          context.recommendationStatus(),
          context.recommendedTranslateType(),
          context.recommendedRelatedStringsType(),
          context.effectiveTranslateType(),
          context.effectiveRelatedStringsType(),
          context.defaultRecommendationMode(),
          context.effectiveRecommendationMode());
    }
  }

  public record UpdateRepositoryTranslationContextRequest(
      @JsonProperty(required = true) String overrideMode,
      Mode recommendationMode,
      String configuredTranslateType,
      String configuredRelatedStringsType) {}

  @GetMapping
  public RepositoryTranslationContext getTranslationContext(@PathVariable long repositoryId)
      throws RepositoryWithIdNotFoundException {
    return new RepositoryTranslationContext(
        aiTranslateAutomationConfigService.getRepositoryContext(repositoryId));
  }

  @PutMapping
  public RepositoryTranslationContext updateTranslationContext(
      @PathVariable long repositoryId,
      @RequestBody UpdateRepositoryTranslationContextRequest request)
      throws RepositoryWithIdNotFoundException {
    try {
      return new RepositoryTranslationContext(
          aiTranslateAutomationConfigService.updateRepositoryContextOverride(
              repositoryId,
              request.overrideMode(),
              RecommendationPreference.from(
                  request.recommendationMode(),
                  request.configuredTranslateType(),
                  request.configuredRelatedStringsType())));
    } catch (IllegalArgumentException ex) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
    }
  }
}
