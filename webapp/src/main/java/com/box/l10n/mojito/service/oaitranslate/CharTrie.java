package com.box.l10n.mojito.service.oaitranslate;

import com.google.common.base.CharMatcher;
import com.ibm.icu.text.CaseMap;
import com.ibm.icu.text.Edits;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class CharTrie<T extends CharTrie.Term> {

  private final Node<T> root = new Node<>(null, new ArrayList<>(), new HashMap<>());

  boolean caseSensitive;

  public CharTrie(boolean caseSensitive) {
    this.caseSensitive = caseSensitive;
  }

  public void addTerm(T term) {
    String source = term.text();
    if (!caseSensitive) {
      source =
          CharMatcher.ascii().matchesAllOf(source)
              ? source.toLowerCase()
              : CaseMap.toLower().apply(Locale.getDefault(), source);
    }
    Node<T> cur = root;
    for (char c : source.toCharArray()) {
      cur = cur.child().computeIfAbsent(c, k -> new Node<>(c, new ArrayList<>(), new HashMap<>()));
    }
    cur.terms().add(term);
  }

  public Set<T> findTerms(String text) {
    Set<T> terms = new HashSet<>();
    for (Match<T> match : findMatches(text)) {
      terms.add(match.term());
    }
    return terms;
  }

  public List<Match<T>> findMatches(String text) {
    List<Match<T>> matches = new ArrayList<>();
    forEachPrefixMatch(
        text,
        (term, start, end) -> {
          if (isEndBoundary(text, end)) {
            matches.add(new Match<>(term, start, end, text.substring(start, end)));
          }
        });
    return matches;
  }

  /** Visits indexed terms at a start boundary, with offsets into the original text. */
  void forEachPrefixMatch(String originalText, PrefixMatchConsumer<T> consumer) {
    CharSequence text = originalText;
    int[] sourceOffsets = null;
    if (!caseSensitive) {
      if (CharMatcher.ascii().matchesAllOf(originalText)) {
        text = originalText.toLowerCase();
      } else {
        Edits edits = new Edits();
        text =
            CaseMap.toLower()
                .apply(
                    Locale.getDefault(),
                    originalText,
                    new StringBuilder(originalText.length()),
                    edits);
        sourceOffsets = sourceOffsets(edits, text.length());
      }
    }

    for (int i = 0; i < text.length(); i++) {
      int start = sourceOffsets == null ? i : sourceOffsets[i];
      if (start < 0) continue;
      Node<T> cur = root;
      for (int j = i; j < text.length(); j++) {
        cur = cur.child().get(text.charAt(j));
        if (cur == null) break;
        if (!cur.terms().isEmpty()) {
          int end = sourceOffsets == null ? j + 1 : sourceOffsets[j + 1];
          if (end < 0 || !isStartBoundary(originalText, start)) continue;
          for (T term : cur.terms()) {
            consumer.accept(term, start, end);
          }
        }
      }
    }
  }

  private static int[] sourceOffsets(Edits edits, int length) {
    Edits.Iterator changes = edits.getFineChangesIterator();
    while (changes.next()) {
      if (changes.oldLength() == changes.newLength()) continue;
      int[] offsets = new int[length + 1];
      Edits.Iterator positions = edits.getFineIterator();
      for (int i = 0; i <= length; i++) {
        int source = positions.sourceIndexFromDestinationIndex(i);
        // An offset inside an expansion has no corresponding boundary in the source.
        offsets[i] = positions.destinationIndexFromSourceIndex(source) == i ? source : -1;
      }
      return offsets;
    }
    return null;
  }

  private boolean isStartBoundary(String text, int startIndex) {
    if (startIndex <= 0) {
      return true;
    }
    int firstCodePoint = text.codePointAt(startIndex);
    if (!Character.isLetterOrDigit(firstCodePoint)) {
      return true;
    }
    int previousCodePoint = text.codePointBefore(startIndex);
    return !Character.isLetterOrDigit(previousCodePoint);
  }

  static boolean isEndBoundary(String text, int endIndex) {
    if (endIndex >= text.length()) {
      return true;
    }
    int lastCodePoint = text.codePointBefore(endIndex);
    if (!Character.isLetterOrDigit(lastCodePoint)) {
      return true;
    }
    int nextCodePoint = text.codePointAt(endIndex);
    return !Character.isLetterOrDigit(nextCodePoint);
  }

  public interface Term {
    String text();
  }

  public record Match<T>(T term, int startIndex, int endIndex, String matchedText) {}

  @FunctionalInterface
  interface PrefixMatchConsumer<T> {
    void accept(T term, int start, int end);
  }

  private record Node<T>(Character c, List<T> terms, Map<Character, Node<T>> child) {}
}
