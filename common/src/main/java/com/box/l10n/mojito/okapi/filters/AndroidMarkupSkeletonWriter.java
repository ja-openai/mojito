package com.box.l10n.mojito.okapi.filters;

import net.sf.okapi.common.LocaleId;
import net.sf.okapi.common.encoder.EncoderContext;
import net.sf.okapi.common.resource.ITextUnit;
import net.sf.okapi.common.resource.TextContainer;
import net.sf.okapi.common.resource.TextFragment;
import net.sf.okapi.filters.xml.XMLSkeletonWriter;

class AndroidMarkupSkeletonWriter extends XMLSkeletonWriter {
  AndroidMarkupSkeletonWriter(boolean useDisplayTextForCodes) {
    super(useDisplayTextForCodes);
  }

  @Override
  protected String getContent(ITextUnit unit, LocaleId locale, EncoderContext context) {
    TextContainer target = locale == null ? null : unit.getTarget(locale);
    if (target == null
        || target.getAnnotation(AndroidSourceMarkupAnnotation.class) == null
        || target.hasBeenSegmented()
        || !target.contentIsOneSegment()) {
      return super.getContent(unit, locale, context);
    }

    // Okapi normally encodes text around inline codes one character at a time. Android
    // escaping and forced anchor markup both need the complete run of literal text.
    AndroidXMLEncoder encoder = (AndroidXMLEncoder) encoderManager.getEncoder();
    TextFragment fragment = target.getFirstContent();
    String coded = fragment.getCodedText();
    boolean quoted =
        encoder.oldEscaping
            && coded.length() >= 2
            && coded.startsWith("\"")
            && coded.endsWith("\"");
    StringBuilder xml = new StringBuilder();
    if (quoted) {
      xml.append('"');
    }
    int start = quoted ? 1 : 0;
    int end = quoted ? coded.length() - 1 : coded.length();
    for (int i = start; i < end; i++) {
      if (TextFragment.isMarker(coded.charAt(i))) {
        xml.append(encoder.encodeLiteralText(coded.substring(start, i), context, quoted));
        xml.append(expandCodeContent(fragment.getCode(coded.charAt(++i)), locale, context));
        start = i + 1;
      }
    }
    xml.append(encoder.encodeLiteralText(coded.substring(start, end), context, quoted));
    if (quoted) {
      xml.append('"');
    }
    return xml.toString();
  }
}
