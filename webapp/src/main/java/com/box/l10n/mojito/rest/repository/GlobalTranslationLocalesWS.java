package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryPage;
import com.box.l10n.mojito.service.repository.RepositoryLocaleCreationException;
import com.box.l10n.mojito.service.repository.RepositoryTargetLocalesService;
import com.box.l10n.mojito.service.repository.RepositoryTargetLocalesService.ApplyGlobalLocalesResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import java.io.IOException;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/translation-locales")
public class GlobalTranslationLocalesWS {
  private final RepositoryTargetLocalesService service;

  public GlobalTranslationLocalesWS(RepositoryTargetLocalesService service) {
    this.service = service;
  }

  @GetMapping
  public List<String> getLocales() {
    return service.getGlobalLocaleTags();
  }

  @GetMapping("/history")
  public HistoryPage getHistory(@RequestParam(required = false) Long beforeId) {
    return service.getGlobalHistory(beforeId);
  }

  @PutMapping
  public List<String> updateLocales(@RequestBody List<String> tags)
      throws RepositoryLocaleCreationException {
    return service.updateGlobalLocaleTags(tags);
  }

  public record ApplyRequest(
      @JsonProperty(required = true) @JsonDeserialize(contentUsing = RepositoryIdDeserializer.class)
          List<Long> repositoryIds) {}

  /** Never coerce a fractional or string value into an ID for a bulk membership change. */
  public static class RepositoryIdDeserializer extends JsonDeserializer<Long> {
    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
      if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
        return context.reportInputMismatch(Long.class, "Repository IDs must be integer numbers");
      }
      return parser.getLongValue();
    }
  }

  @PostMapping("/apply")
  public ApplyGlobalLocalesResult applyLocales(@RequestBody ApplyRequest request)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    return service.applyGlobalLocaleTags(request.repositoryIds());
  }

  @ExceptionHandler({IllegalArgumentException.class, RepositoryLocaleCreationException.class})
  public ResponseEntity<String> invalidLocales(Exception exception) {
    return ResponseEntity.badRequest().body(exception.getMessage());
  }
}
