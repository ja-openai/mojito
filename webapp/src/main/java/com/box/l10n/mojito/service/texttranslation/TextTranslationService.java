package com.box.l10n.mojito.service.texttranslation;

import org.springframework.stereotype.Service;

@Service
public class TextTranslationService {

  public String translate(String source, String targetLocale) {
    if (source.startsWith("[slow]")) {
      try {
        Thread.sleep(12_000);
      } catch (InterruptedException exception) {
        Thread.currentThread().interrupt();
        throw new IllegalStateException("Text translation was interrupted", exception);
      }
      source = source.substring("[slow]".length()).stripLeading();
    }

    return "[" + targetLocale + "] " + source;
  }
}
