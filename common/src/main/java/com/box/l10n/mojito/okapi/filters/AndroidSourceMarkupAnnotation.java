package com.box.l10n.mojito.okapi.filters;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.sf.okapi.common.annotation.IAnnotation;
import net.sf.okapi.common.resource.Code;
import net.sf.okapi.common.resource.TextFragment;

/** Preserves native source markup without treating escaped HTML text as Android spans. */
public class AndroidSourceMarkupAnnotation implements IAnnotation {

  private record Span(Code opening, Code closing, boolean literal) {
    Span asLiteral() {
      return new Span(opening, closing, true);
    }
  }

  private final Pattern tags;
  private final Map<String, List<Span>> sourceOccurrences;

  private AndroidSourceMarkupAnnotation(Pattern tags, Map<String, List<Span>> sourceOccurrences) {
    this.tags = tags;
    this.sourceOccurrences = sourceOccurrences;
  }

  public static AndroidSourceMarkupAnnotation from(TextFragment source, boolean includeAnchors) {
    return from(source, includeAnchors, UnaryOperator.identity());
  }

  static AndroidSourceMarkupAnnotation from(
      TextFragment source, boolean includeAnchors, UnaryOperator<String> normalizeText) {
    if (!source.hasCode()) {
      return null;
    }
    Map<Integer, Code> closings = new HashMap<>();
    for (Code code : source.getCodes()) {
      if (code.getTagType() == TextFragment.TagType.CLOSING) {
        closings.put(code.getId(), code);
      }
    }
    Map<Integer, Span> nativeSpans = new HashMap<>();
    Map<String, Span> spellings = new LinkedHashMap<>();
    for (Code code : source.getCodes()) {
      if (code.getTagType() != TextFragment.TagType.OPENING
          || !closings.containsKey(code.getId())) {
        continue;
      }
      boolean preserve =
          switch (code.getType()) {
            case "b", "i", "u", "annotation" -> true;
            case "a" -> includeAnchors;
            case null, default -> false;
          };
      if (preserve) {
        Span span = new Span(code.clone(), closings.get(code.getId()).clone(), false);
        nativeSpans.put(code.getId(), span);
        spellings.put(code.getData(), span);
      }
    }
    if (nativeSpans.isEmpty()) {
      return null;
    }

    Pattern tags =
        Pattern.compile(
            spellings.values().stream()
                .flatMap(span -> Stream.of(span.opening().getData(), span.closing().getData()))
                .distinct()
                .map(Pattern::quote)
                .collect(Collectors.joining("|")));
    Map<String, List<Span>> occurrences = new HashMap<>();
    String coded = source.getCodedText();
    for (int cursor = 0; cursor < coded.length(); ) {
      if (TextFragment.isMarker(coded.charAt(cursor))) {
        Code code = source.getCode(coded.charAt(cursor + 1));
        Span span = nativeSpans.get(code.getId());
        if (span != null && code.getTagType() == TextFragment.TagType.OPENING) {
          occurrences.computeIfAbsent(code.getData(), ignored -> new ArrayList<>()).add(span);
        }
        cursor += 2;
      } else {
        int start = cursor++;
        while (cursor < coded.length() && !TextFragment.isMarker(coded.charAt(cursor))) {
          cursor++;
        }
        Matcher literalTags = tags.matcher(normalizeText.apply(coded.substring(start, cursor)));
        while (literalTags.find()) {
          Span span = spellings.get(literalTags.group());
          if (span != null) {
            occurrences
                .computeIfAbsent(literalTags.group(), ignored -> new ArrayList<>())
                .add(span.asLiteral());
          }
        }
      }
    }
    return new AndroidSourceMarkupAnnotation(tags, occurrences);
  }

  public TextFragment restoreCodes(String translation) {
    Map<String, Deque<Span>> remaining = new HashMap<>();
    sourceOccurrences.forEach((tag, spans) -> remaining.put(tag, new ArrayDeque<>(spans)));
    TextFragment restored = new TextFragment();
    Deque<Span> open = new ArrayDeque<>();
    Matcher targetTags = tags.matcher(translation);
    int cursor = 0;
    while (targetTags.find()) {
      String tag = targetTags.group();
      Deque<Span> occurrences = remaining.get(tag);
      Code nativeCode = null;
      if (occurrences != null) {
        Span span =
            occurrences.isEmpty()
                ? sourceOccurrences.get(tag).getFirst().asLiteral()
                : occurrences.removeFirst();
        open.push(span);
        nativeCode = span.literal() ? null : span.opening();
      } else if (!open.isEmpty() && open.peek().closing().getData().equals(tag)) {
        Span span = open.pop();
        nativeCode = span.literal() ? null : span.closing();
      }
      if (nativeCode != null) {
        restored.append(translation.substring(cursor, targetTags.start()));
        restored.append(nativeCode.clone());
        cursor = targetTags.end();
      }
    }
    if (open.stream().anyMatch(span -> !span.literal())) {
      return new TextFragment(translation);
    }
    restored.append(translation.substring(cursor));
    return restored;
  }
}
