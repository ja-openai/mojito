package com.box.l10n.mojito.service.texttranslation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.Test;

public class TextTranslationServiceTest {

  private final TextTranslationService textTranslationService = new TextTranslationService();

  @Test
  public void translatesSourceTextForTargetLocale() {
    assertThat(textTranslationService.translate("Hello world", "fr")).isEqualTo("[fr] Hello world");
  }

  @Test
  public void preservesSourceText() {
    assertThat(textTranslationService.translate("  Hello world  ", "ja"))
        .isEqualTo("[ja]   Hello world  ");
  }
}
