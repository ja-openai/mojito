package com.box.l10n.mojito.service.texttranslation;

import org.springframework.stereotype.Service;

@Service
public class TextTranslationService {

  public String translate(String source, String targetLocale) {
    return "[" + targetLocale + "] " + source;
  }
}
