package com.box.l10n.mojito.rest.repository;

import com.box.l10n.mojito.service.repository.RepositoryLocaleCreationException;
import com.box.l10n.mojito.service.repository.RepositoryTargetLocalesService;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/translation-locales")
public class GlobalTranslationLocalesWS {
  private final RepositoryTargetLocalesService repositoryTargetLocalesService;

  public GlobalTranslationLocalesWS(RepositoryTargetLocalesService repositoryTargetLocalesService) {
    this.repositoryTargetLocalesService = repositoryTargetLocalesService;
  }

  @GetMapping
  public List<String> getLocales() {
    return repositoryTargetLocalesService.getGlobalLocaleTags();
  }

  @PutMapping
  public List<String> updateLocales(@RequestBody List<String> tags)
      throws RepositoryLocaleCreationException {
    return repositoryTargetLocalesService.updateGlobalLocaleTags(tags);
  }

  @ExceptionHandler({IllegalArgumentException.class, RepositoryLocaleCreationException.class})
  public ResponseEntity<String> invalidLocales(Exception exception) {
    return ResponseEntity.badRequest().body(exception.getMessage());
  }
}
