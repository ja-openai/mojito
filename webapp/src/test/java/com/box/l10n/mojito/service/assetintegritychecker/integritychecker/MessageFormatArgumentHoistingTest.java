package com.box.l10n.mojito.service.assetintegritychecker.integritychecker;

import static org.junit.Assert.assertThrows;

import org.junit.Test;

public class MessageFormatArgumentHoistingTest {

  private static final String SOURCE =
      "{count, plural, one {<strong>{recipe}</strong> cooks for {minutes, number} minutes.} "
          + "other {<strong>{recipe}</strong> cook for {minutes, number} minutes.}}";
  private static final String TARGET =
      "<strong>{recipe}</strong> {count, plural, one {cooks} few {cook} other {cook}} "
          + "for {minutes, number} minutes.";
  private final MessageFormatIntegrityChecker checker = new MessageFormatIntegrityChecker();

  @Test
  public void acceptsHoistedArgumentsWithAdditionalPluralCategories() {
    checker.check(SOURCE, TARGET);
  }

  @Test
  public void acceptsArgumentsDistributedIntoEveryBranch() {
    checker.check(TARGET, SOURCE);
  }

  @Test
  public void acceptsHoistingInsideNestedSelectWithoutMovingAcrossItsPaths() {
    checker.check(
        "{mode, select, cook {" + SOURCE + "} other {Fold {sheet}.}}",
        "{mode, select, cook {" + TARGET + "} other {Fold {sheet}.}}");
  }

  @Test
  public void acceptsUniformGenericSelectHoisting() {
    checker.check(
        "{mode, select, cook {Cook {recipe}.} fold {Fold {recipe}.} other {Read {recipe}.}}",
        "{recipe}: {mode, select, cook {Cook.} fold {Fold.} other {Read.}}");
  }

  @Test
  public void acceptsHoistingThroughNestedBranchesAndReorderedSiblingSelectors() {
    checker.check(
        "{mode, select, cook {"
            + SOURCE
            + "} other {"
            + SOURCE
            + "}} "
            + "{fold, select, flat {Fold flat.} other {Fold again.}}",
        "{fold, select, flat {Fold flat.} other {Fold again.}} {recipe} {minutes, number} "
            + "{mode, select, cook {{count, plural, one {Cook.} other {Cook.}}} "
            + "other {{count, plural, one {Cook.} few {Cook.} other {Cook.}}}}");
  }

  @Test
  public void rejectsMissingArgumentInOneBranch() {
    reject(SOURCE, "{recipe} {count, plural, one {{minutes, number}} other {Cook.}}");
  }

  @Test
  public void rejectsExtraArgumentInOneBranch() {
    reject(SOURCE, TARGET.replace("few {cook}", "few {cook {sheet}}"));
  }

  @Test
  public void rejectsChangedArgumentTypeInOneBranch() {
    reject(SOURCE, "{recipe} {count, plural, one {{minutes, number}} other {{minutes, date}}}");
  }

  @Test
  public void rejectsChangedFormatStyleDuringHoisting() {
    reject(SOURCE, TARGET.replace("{minutes, number}", "{minutes, number, percent}"));
  }

  @Test
  public void preservesLiteralWhitespaceInCustomNumberStyles() {
    for (String style : new String[] {"#,##0 ", " #,##0"}) {
      String source = SOURCE.replace("{minutes, number}", "{minutes, number," + style + "}");
      String target = TARGET.replace("{minutes, number}", "{minutes, number," + style + "}");
      checker.check(source, target);
      reject(source, TARGET.replace("{minutes, number}", "{minutes, number,#,##0}"));
    }
  }

  @Test
  public void formattedPluralControlArgumentsKeepLegacyRejection() {
    for (String type : new String[] {"plural", "selectordinal"}) {
      for (String format :
          new String[] {"number,0", "date,yyyy", "time,HH:mm", "spellout", "number"}) {
        String argument = "{count," + format + "}";
        reject(
            SOURCE.replace("plural", type).replace("{minutes, number}", argument),
            TARGET.replace("plural", type).replace("{minutes, number}", argument));
      }
    }
  }

  @Test
  public void retainsPluralNumberRequirements() {
    String source = SOURCE.replace(" minutes.", " minutes for # portions.");
    String target =
        TARGET.replace(
            "one {cooks} few {cook} other {cook}",
            "one {cooks # portions} few {cook # portions} other {cook # portions}");
    checker.check(source, target);
    checker.check(
        source.replace("plural,", "plural, offset:2"),
        target.replace("plural,", "plural, offset:2"));
    reject(source, target.replace("other {cook # portions}", "other {cook portions}"));
    reject(
        source.replace("plural,", "plural, offset:2"),
        target.replace("plural,", "plural, offset:3"));
  }

  @Test
  public void retainsRepeatedSiblingSelectorAndArgumentCounts() {
    checker.check(SOURCE + " " + SOURCE, TARGET + " " + TARGET);
    reject(SOURCE + " " + SOURCE, TARGET + " " + TARGET.replace("{recipe}", ""));
    reject(SOURCE + " " + SOURCE, TARGET + " {recipe} {minutes, number}");
  }

  @Test
  public void rejectsChangedSelectorTypeAndOffset() {
    reject(SOURCE, TARGET.replace("plural,", "selectordinal,"));
    reject(SOURCE, TARGET.replace("plural,", "plural, offset:1"));
  }

  @Test
  public void rejectsDroppedAndAddedGenericSelectBranches() {
    String source =
        "{mode, select, cook {Cook {recipe}.} fold {Fold {recipe}.} other {Read {recipe}.}}";
    reject(source, "{recipe}: {mode, select, cook {Cook.} other {Read.}}");
    reject(
        source, "{recipe}: {mode, select, cook {Cook.} fold {Fold.} bake {Bake.} other {Read.}}");
  }

  @Test
  public void rejectsDroppedExactPluralSelector() {
    reject(
        SOURCE.replace("one {", "=0 {Read {recipe} for {minutes, number} minutes.} one {"), TARGET);
  }

  @Test
  public void addedExactSelectorCannotOverrideDifferentCategoryArguments() {
    for (String type : new String[] {"plural", "selectordinal"}) {
      String source =
          "{count, "
              + type
              + ", one {Cook {recipe} with {seasoning}.} "
              + "other {Cook {ingredients} with {seasoning}.}}";
      String target =
          "{seasoning}: {count, "
              + type
              + ", =1 {Cook {ingredients}.} "
              + "one {Cook {recipe}.} other {Cook {ingredients}.}}";
      reject(source, target);
    }
  }

  @Test
  public void addedExactSelectorsRemainValidWithUniformCategoryContracts() {
    for (String type : new String[] {"plural", "selectordinal"}) {
      checker.check(
          SOURCE.replace("plural", type),
          TARGET.replace("plural", type).replace("one {cooks}", "=1 {cooks} one {cooks}"));
    }
  }

  @Test
  public void nonuniformSourceCategoryContractsKeepLegacyRejection() {
    for (String type : new String[] {"plural", "selectordinal"}) {
      String source =
          "{count, "
              + type
              + ", one {Cook {recipe} with {seasoning}.} "
              + "other {Cook {ingredients} with {seasoning}.}}";
      String target =
          "{seasoning}: {count, "
              + type
              + ", one {Cook {recipe}.} "
              + "few {Cook {ingredients}.} other {Cook {ingredients}.}}";
      reject(source, target);
    }
  }

  @Test
  public void existingExactSelectorRetainsItsIndependentArguments() {
    checker.check(
        "{count, plural, =1 {Cook {recipe} with {seasoning}.} "
            + "one {Cook {ingredients} with {seasoning}.} "
            + "other {Cook {ingredients} with {seasoning}.}}",
        "{seasoning}: {count, plural, =1 {Cook {recipe}.} "
            + "one {Cook {ingredients}.} other {Cook {ingredients}.}}");
  }

  @Test
  public void rejectsArgumentsSwappedBetweenNestedSelectorPaths() {
    String source = SOURCE + " {mode, select, cook {{oven}} other {{sheet}}}";
    String target = TARGET + " {mode, select, cook {{sheet}} other {{oven}}}";
    checker.check(source, TARGET + " {mode, select, cook {{oven}} other {{sheet}}}");
    // A global argument set is identical, but each mode needs a different argument.
    reject(source, target);
  }

  @Test
  public void rejectsExtraRepeatedArgument() {
    reject(SOURCE, TARGET + " {recipe}");
  }

  @Test
  public void rejectsQuotedArgumentThatNoLongerSubstitutes() {
    reject(SOURCE, TARGET.replace("{recipe}", "'{recipe}'"));
  }

  @Test
  public void rejectsHoistingConditionalArgumentOntoOtherPaths() {
    reject(
        "{count, plural, one {{recipe} cooks.} other {Cook.}}",
        "{recipe} {count, plural, one {cooks.} other {cook.}}");
  }

  @Test
  public void unsupportedChoiceAndExcessiveNestingKeepLegacyRejection() {
    reject(
        SOURCE + " {fold,choice,0#Fold flat|1#Fold again}",
        TARGET + " {fold,choice,0#Fold flat|1#Fold again}");
    String source = SOURCE;
    String target = "{count, plural, one {Cook.} other {Cook.}}";
    for (int i = 0; i < 34; i++) {
      source = "{mode, select, other {" + source + "}}";
      target = "{mode, select, other {" + target + "}}";
    }
    reject(source, "{recipe} {minutes, number} " + target);
  }

  @Test(timeout = 2000)
  public void supportedNestingDoesNotMultiplyBranchComparisons() {
    String source = SOURCE;
    String target = "{count, plural, one {Cook.} other {Cook.}}";
    for (int i = 0; i < 31; i++) {
      source = "{mode, select, other {" + source + "}}";
      target = "{mode, select, other {" + target + "}}";
    }
    checker.check(source, "{recipe} {minutes, number} " + target);
  }

  private void reject(String source, String target) {
    assertThrows(MessageFormatIntegrityCheckerException.class, () -> checker.check(source, target));
  }
}
