package com.box.l10n.mojito.service.oaitranslate;

import static com.box.l10n.mojito.service.oaitranslate.WhitespaceUtils.restoreLeadingAndTrailingWhitespace;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.Test;

public class WhitespaceUtilsTest {

  @Test
  public void testRestoreLeadingAndTrailingWhitespace() {
    assertEquals("bar", restoreLeadingAndTrailingWhitespace("foo", "bar"));
    assertEquals("  bar", restoreLeadingAndTrailingWhitespace("  foo", "bar"));
    assertEquals("bar  ", restoreLeadingAndTrailingWhitespace("foo  ", "bar"));
    assertEquals("  bar  ", restoreLeadingAndTrailingWhitespace("  foo  ", "bar"));
    assertEquals("    bar", restoreLeadingAndTrailingWhitespace("    ", "bar"));
    assertEquals("bar", restoreLeadingAndTrailingWhitespace("", "bar"));
    assertEquals("    ", restoreLeadingAndTrailingWhitespace("  foo  ", ""));
    assertEquals("\t bar\n", restoreLeadingAndTrailingWhitespace("\t foo\n", "bar"));
  }

  @Test
  public void normalizesExistingBoundaryWhitespace() {
    assertNormalized("Fold the paper", "Pliez le papier", "Pliez le papier");
    assertNormalized("Fold the paper", "  Pliez le papier  ", "Pliez le papier");
    assertNormalized(" Fold the paper ", " Pliez le papier ", " Pliez le papier ");
    assertNormalized(" Fold the paper ", "   Pliez le papier  ", " Pliez le papier ");
    assertNormalized("  Fold the paper", " Pliez le papier ", "  Pliez le papier");
    assertNormalized("Fold the paper  ", " Pliez le papier ", "Pliez le papier  ");
    assertNormalized(" Fold  the paper ", " Pliez  le papier ", " Pliez  le papier ");
  }

  @Test
  public void restoresExactTabsAndNewlines() {
    assertNormalized("\t Fold the paper\r\n", "\nPliez le papier\t", "\t Pliez le papier\r\n");
    assertNormalized(
        "\u2003Fold the paper\u2002", "  Pliez le papier\n", "\u2003Pliez le papier\u2002");
  }

  @Test
  public void keepsWhitespaceOnlyTargetsBlank() {
    assertNormalized("Fold the paper", " \t\n", "");
    assertNormalized(" Fold the paper\n", " \t\n", " \n");
    assertNormalized("\t \n", " \r\n", "\t \n");
    assertNormalized("", " \t", "");
  }

  @Test
  public void preservesNonBreakingSpaces() {
    assertNormalized(
        "Fold the paper", "\u00a0Pliez le papier\u202f", "\u00a0Pliez le papier\u202f");
  }

  @Test
  public void preservesNullHandling() {
    assertNull(restoreLeadingAndTrailingWhitespace("Fold the paper", null));
    assertEquals(
        " Pliez le papier ", restoreLeadingAndTrailingWhitespace(null, " Pliez le papier "));
  }

  private void assertNormalized(String source, String target, String expected) {
    String restored = restoreLeadingAndTrailingWhitespace(source, target);
    assertEquals(expected, restored);
    assertEquals(restored, restoreLeadingAndTrailingWhitespace(source, restored));
  }
}
