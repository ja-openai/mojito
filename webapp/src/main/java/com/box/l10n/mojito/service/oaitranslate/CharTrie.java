package com.box.l10n.mojito.service.oaitranslate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class CharTrie<T extends CharTrie.Term> {

  private final Node<T> root = new Node<>(null, new ArrayList<>(), new HashMap<>());

  boolean caseSensitive;

  public CharTrie(boolean caseSensitive) {
    this.caseSensitive = caseSensitive;
  }

  public void addTerm(T term) {
    // Locale not specified for simplicity — toLowerCase() may behave incorrectly in languages like
    // Turkish
    // This is fine as long as source strings are in English.
    String source = caseSensitive ? term.text() : term.text().toLowerCase();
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
  void forEachPrefixMatch(String text, PrefixMatchConsumer<T> consumer) {
    String originalText = text;
    if (!caseSensitive) {
      text = text.toLowerCase();
    }

    for (int i = 0; i < text.length(); i++) {
      Node<T> cur = root;
      for (int j = i; j < text.length(); j++) {
        cur = cur.child().get(text.charAt(j));
        if (cur == null) break;
        if (!cur.terms().isEmpty() && isStartBoundary(originalText, i)) {
          for (T term : cur.terms()) {
            consumer.accept(term, i, j + 1);
          }
        }
      }
    }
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
