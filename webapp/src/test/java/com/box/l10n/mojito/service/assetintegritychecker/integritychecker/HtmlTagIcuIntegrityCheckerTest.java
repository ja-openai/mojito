package com.box.l10n.mojito.service.assetintegritychecker.integritychecker;

import org.junit.Test;

public class HtmlTagIcuIntegrityCheckerTest {

  private final HtmlTagIntegrityChecker checker = new HtmlTagIntegrityChecker();

  private static final String SOURCE =
      "{count, plural, one {Print <strong>{label}</strong> once.}"
          + " other {Print <strong>{label}</strong> several times.}}";

  @Test
  public void acceptsAdditionalPluralCategoriesWithEquivalentMarkup() {
    checker.check(
        SOURCE,
        "{count, plural, one {Imprimez <strong>{label}</strong> une fois.}"
            + " many {Imprimez <strong>{label}</strong> plusieurs fois.}"
            + " other {Imprimez <strong>{label}</strong> plusieurs fois.}}");
  }

  @Test
  public void acceptsMarkupHoistedOutsidePluralBranches() {
    checker.check(
        SOURCE,
        "<strong>{label}</strong> : {count, plural, one {imprimez une fois.}"
            + " many {imprimez plusieurs fois.} other {imprimez plusieurs fois.}}");
  }

  @Test
  public void acceptsNestedSelectAndPluralBranches() {
    checker.check(
        "<section>{mode, select, compact {"
            + SOURCE
            + "} other {Read <strong>{label}</strong>.}}</section>",
        "<section>{mode, select, compact {{count, plural,"
            + " one {Imprimez <strong>{label}</strong>.}"
            + " many {Imprimez <strong>{label}</strong>.}"
            + " other {Imprimez <strong>{label}</strong>.}}}"
            + " other {Lisez <strong>{label}</strong>.}}</section>");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void rejectsMissingMarkupInOneBranchEvenWhenRawCountsMatch() {
    checker.check(
        SOURCE,
        "{count, plural, one {Imprimez <strong>{label}</strong>.}"
            + " many {Imprimez {label}.} other {Imprimez <strong>{label}</strong>.}}");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void rejectsExtraMarkupInOneBranch() {
    checker.check(
        SOURCE,
        "{count, plural, one {Imprimez <strong><strong>{label}</strong></strong>.}"
            + " many {Imprimez <strong>{label}</strong>.}"
            + " other {Imprimez <strong>{label}</strong>.}}");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void rejectsChangedAttributesInOneBranch() {
    checker.check(
        SOURCE.replace("<strong>", "<strong data-kind=\"label\">"),
        "{count, plural, one {Imprimez <strong data-kind=\"label\">{label}</strong>.}"
            + " many {Imprimez <strong data-kind=\"title\">{label}</strong>.}"
            + " other {Imprimez <strong data-kind=\"label\">{label}</strong>.}}");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void rejectsChangedTagInOneBranch() {
    checker.check(
        SOURCE,
        "{count, plural, one {Imprimez <strong>{label}</strong>.}"
            + " many {Imprimez <em>{label}</em>.} other {Imprimez <strong>{label}</strong>.}}");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void rejectsCrossedMarkupWithinOneBranch() {
    checker.check(
        "<section>" + SOURCE + "</section>",
        "<section>{count, plural, one {Imprimez <strong>{label}</section>.}"
            + " other {Imprimez <strong>{label}</strong>.}}</strong>");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void rejectsTagsBalancedOnlyAcrossDifferentBranches() {
    checker.check(
        SOURCE,
        "{count, plural, one {<strong><strong>{label}}" + " other {{label}</strong></strong>}}");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void rejectsMissingMarkupInNestedBranch() {
    checker.check(
        "{mode, select, compact {" + SOURCE + "} other {Read <strong>{label}</strong>.}}",
        "{mode, select, compact {{count, plural,"
            + " one {Imprimez <strong>{label}</strong>.}"
            + " many {Imprimez {label}.} other {Imprimez <strong>{label}</strong>.}}}"
            + " other {Lisez <strong>{label}</strong>.}}");
  }

  @Test
  public void preservesLegacyCountingForSourcesWithDifferentBranchMarkup() {
    checker.check(
        "{count, plural, one {<strong>One</strong>} other {<em>Many</em>}}",
        "{count, plural, one {<strong>Un</strong>} other {<em>Plusieurs</em>}}");
  }

  @Test
  public void usesOtherBranchMarkupForAdditionalPluralCategories() {
    checker.check(
        "{count, plural, one {<strong>One</strong>} other {<em>Many</em>}}",
        "{count, plural, one {<strong>Un</strong>} many {<em>Plusieurs</em>}"
            + " other {<em>Plusieurs</em>}}");
  }

  @Test
  public void acceptsMarkupHoistedOutsideSelectBranches() {
    checker.check(
        "{mode, select, compact {<strong>Compact</strong>} other {<strong>Full</strong>}}",
        "<strong>{mode, select, compact {Compact} other {Complet}}</strong>");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void hoistingCannotRemoveAnExactPluralSelector() {
    checker.check(
        "{count, plural, =0 {<strong>None</strong>} other {<strong>Some</strong>}}",
        "<strong>{count, plural, other {Plusieurs}}</strong>");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void hoistingCannotRenameAPluralArgument() {
    checker.check(
        SOURCE,
        "<strong>{label}</strong> : {total, plural, one {une fois} other {plusieurs fois}}");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void hoistingCannotReplaceASelectOption() {
    checker.check(
        "{mode, select, compact {<strong>Compact</strong>} other {<strong>Full</strong>}}",
        "<strong>{mode, select, expanded {Complet} other {Complet}}</strong>");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void uniformBranchesCannotChangeIcuSyntaxInsideAnAttribute() {
    checker.check(
        "<span title=\"{count, plural, one {item} other {item}}\">Label</span>",
        "<span title=\"{count, plural, one {item} few {item} other {item}}\">Libellé</span>");
  }

  @Test(expected = HtmlTagIntegrityCheckerException.class)
  public void retainsStrictCountingWhenBranchExpansionExceedsLimit() {
    StringBuilder source = new StringBuilder("{mode, select,");
    StringBuilder target = new StringBuilder("<strong>{mode, select,");
    for (int i = 0; i < 128; i++) {
      source.append(" option").append(i).append(" {<strong>").append(i).append("</strong>}");
      target.append(" option").append(i).append(" {").append(i).append("}");
    }
    source.append(" other {<strong>Default</strong>}}");
    target.append(" other {Par défaut}}</strong>");

    checker.check(source.toString(), target.toString());
  }
}
