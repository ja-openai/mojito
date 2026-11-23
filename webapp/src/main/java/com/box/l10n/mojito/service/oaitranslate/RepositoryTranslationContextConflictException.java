package com.box.l10n.mojito.service.oaitranslate;

public class RepositoryTranslationContextConflictException extends RuntimeException {

  public RepositoryTranslationContextConflictException() {
    super(
        "Repository translation context changed. Reload settings and edit context in Repository settings.");
  }
}
