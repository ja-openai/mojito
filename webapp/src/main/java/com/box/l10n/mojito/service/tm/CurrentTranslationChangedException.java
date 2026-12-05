package com.box.l10n.mojito.service.tm;

/** Another transaction changed the current translation after the caller read it. */
public class CurrentTranslationChangedException extends RuntimeException {
  CurrentTranslationChangedException() {
    super("The current translation changed.");
  }

  CurrentTranslationChangedException(Throwable cause) {
    super("The current translation changed.", cause);
  }
}
