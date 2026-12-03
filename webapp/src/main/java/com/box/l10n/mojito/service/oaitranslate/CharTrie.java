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
    return findMatches(text, false);
  }

  List<Match<T>> findGlossaryMatches(String text) {
    return findMatches(text, true);
  }

  private List<Match<T>> findMatches(String text, boolean includeSimplePlurals) {
    List<Match<T>> matches = new ArrayList<>();
    String originalText = text;
    if (!caseSensitive) {
      text = text.toLowerCase();
    }

    for (int i = 0; i < text.length(); i++) {
      Node<T> cur = root;
      for (int j = i; j < text.length(); j++) {
        cur = cur.child().get(text.charAt(j));
        if (cur == null) break;
        if (!cur.terms().isEmpty()) {
          boolean exact = isBoundaryMatch(originalText, i, j + 1);
          boolean plural =
              !exact && includeSimplePlurals && isEnglishPluralMatch(originalText, i, j + 1);
          if (!exact && !plural) {
            continue;
          }
          int endIndex = j + (plural ? 2 : 1);
          String matchedText = originalText.substring(i, endIndex);
          for (T term : cur.terms()) {
            matches.add(new Match<>(term, i, endIndex, matchedText));
          }
        }
      }
    }
    return matches;
  }

  private boolean isEnglishPluralMatch(String text, int startIndex, int endIndex) {
    if (endIndex >= text.length()
        || (text.charAt(endIndex) != 's' && text.charAt(endIndex) != 'S')
        || !isBoundaryMatch(text, startIndex, endIndex + 1)) {
      return false;
    }
    // Deliberately oversimplified quick win: pretend a final English "s" is a plural.
    // Skip ss/us/is, but this is not morphology: e.g. news can still match new.
    char last = Character.toLowerCase(text.charAt(endIndex - 1));
    if (last == 's' || last == 'u' || last == 'i') {
      return false;
    }
    int wordStart = endIndex;
    while (wordStart > startIndex && Character.isLetterOrDigit(text.charAt(wordStart - 1))) {
      char c = text.charAt(--wordStart);
      if (!(c >= 'a' && c <= 'z') && !(c >= 'A' && c <= 'Z')) {
        return false;
      }
    }
    return endIndex - wordStart >= 2;
  }

  private boolean isBoundaryMatch(String text, int startIndex, int endIndex) {
    return isStartBoundary(text, startIndex) && isEndBoundary(text, endIndex);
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

  private boolean isEndBoundary(String text, int endIndex) {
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

  private record Node<T>(Character c, List<T> terms, Map<Character, Node<T>> child) {}
}
