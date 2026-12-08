package com.box.l10n.mojito.service.translation;

import com.box.l10n.mojito.service.tm.search.MessageFormatDetector;
import com.box.l10n.mojito.translationintegrity.TranslationIntegrityEvaluation;
import com.box.l10n.mojito.translationintegrity.messageformat.IcuTranslationIntegrityEvaluator;
import com.box.l10n.mojito.translationintegrity.messageformat.Mf2TranslationIntegrityEvaluator;
import com.ibm.icu.text.MessagePattern;
import java.util.regex.Pattern;

/**
 * Read-only checks for generated translations and suggested edits in recognized message formats.
 */
public final class MessageFormatCandidateValidation {
  private static final Pattern ICU_SELECTOR =
      Pattern.compile("\\{[^{}]+,\\s*(?:plural|selectordinal|select)\\s*,");

  private MessageFormatCandidateValidation() {}

  public static TranslationIntegrityEvaluation evaluate(
      String source, String messageFormat, String target, String locale) {
    if (MessageFormatDetector.MF2.equals(MessageFormatDetector.normalize(messageFormat))
        || MessageFormatDetector.MF2.equals(MessageFormatDetector.detect(source))) {
      return Mf2TranslationIntegrityEvaluator.evaluate(source, target, locale);
    }
    // Plain text and other source formats must not acquire ICU syntax requirements.
    if (source != null) {
      try {
        MessagePattern pattern = new MessagePattern(source);
        for (int i = 0; i < pattern.countParts(); i++) {
          if (pattern.getPartType(i) == MessagePattern.Part.Type.ARG_START) {
            return IcuTranslationIntegrityEvaluator.evaluate(source, target, locale);
          }
        }
      } catch (IllegalArgumentException e) {
        if (ICU_SELECTOR.matcher(source).find()) {
          return IcuTranslationIntegrityEvaluator.evaluate(source, target, locale);
        }
      }
    }
    return TranslationIntegrityEvaluation.pass();
  }
}
