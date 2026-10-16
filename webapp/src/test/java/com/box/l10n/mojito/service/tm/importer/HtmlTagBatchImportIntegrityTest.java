package com.box.l10n.mojito.service.tm.importer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.entity.TMTextUnitVariantComment;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.HtmlTagIntegrityChecker;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerFactory;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.MessageFormatIntegrityChecker;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.PluralIntegrityCheckerRelaxer;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.TextUnitIntegrityChecker;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService.IntegrityChecksType;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class HtmlTagBatchImportIntegrityTest {

  private static final String SOURCE =
      "<section data-layout=\"compact\"><input ui:locked>"
          + "<link ui:label=\"instructions\">Fold the paper<br ui:break>along the dotted line</link>"
          + "<img src=\"diagram.svg\"></section>";
  private static final String TARGET =
      "<section data-layout=\"compact\"><input ui:locked>"
          + "<link ui:label=\"instructions\">Pliez le papier<br ui:break>le long des pointillés</link>"
          + "<img src=\"diagram.svg\"></section>";

  @Test
  public void validMarkupKeepsTextAndRequestedReviewStatus() {
    TextUnitForBatchMatcherImport candidate = checkImport(TARGET);

    assertTrue(candidate.isIncludedInLocalizedFile());
    assertEquals(Status.REVIEW_NEEDED, candidate.getStatus());
    assertEquals(TARGET, candidate.getContent());
    assertTrue(candidate.getTmTextUnitVariantComments().isEmpty());
  }

  @Test
  public void missingRichTextClosingTagExcludesImport() {
    assertRejected(TARGET.replace("</link>", ""), "Target is missing 1 tag(s) '</link>'");
  }

  @Test
  public void crossedRichTextTagsExcludeImport() {
    String target =
        TARGET
            .replace("</link>", "</section>")
            .replace("<img src=\"diagram.svg\"></section>", "<img src=\"diagram.svg\"></link>");

    assertRejected(target, "HTML tags in target are not in valid order");
  }

  @Test
  public void removedNamespacedVoidAttributeExcludesImport() {
    assertRejected(
        TARGET.replace("<input ui:locked>", "<input>"),
        "Target is missing 1 tag(s) '<input ui:locked>'");
  }

  @Test
  public void changedHyphenatedAttributeExcludesImport() {
    assertRejected(
        TARGET.replace("data-layout=\"compact\"", "data-layout=\"wide\""),
        "Target is missing 1 tag(s) '<section data-layout=\"compact\">'");
  }

  @Test
  public void hoistedPluralArgumentsPassBothConfiguredCheckers() {
    String source =
        "{folds, plural, one {<strong>{paper}</strong> has {width, number} cm left.} "
            + "other {<strong>{paper}</strong> have {width, number} cm left.}}";
    String target =
        "<strong>{paper}</strong> {folds, plural, one {has} few {have} other {have}} "
            + "{width, number} cm left.";
    TextUnitForBatchMatcherImport candidate =
        checkImport(
            source,
            target,
            Set.of(new HtmlTagIntegrityChecker(), new MessageFormatIntegrityChecker()));

    assertTrue(candidate.isIncludedInLocalizedFile());
    assertEquals(Status.REVIEW_NEEDED, candidate.getStatus());
    assertEquals(target, candidate.getContent());
    assertTrue(candidate.getTmTextUnitVariantComments().isEmpty());
  }

  @Test
  public void hoistedMarkupCannotHideMissingArgumentInOnePluralBranch() {
    String source =
        "{folds, plural, one {<strong>{paper}</strong> has {width, number} cm left.} "
            + "other {<strong>{paper}</strong> have {width, number} cm left.}}";
    String target =
        "<strong>{paper}</strong> {folds, plural, one {has {width, number} cm left.} "
            + "other {Fold again.}}";
    TextUnitForBatchMatcherImport candidate =
        checkImport(
            source,
            target,
            Set.of(new HtmlTagIntegrityChecker(), new MessageFormatIntegrityChecker()));

    assertFalse(candidate.isIncludedInLocalizedFile());
    assertEquals(Status.TRANSLATION_NEEDED, candidate.getStatus());
    assertEquals(target, candidate.getContent());
    assertEquals(1, candidate.getTmTextUnitVariantComments().size());
    assertTrue(
        candidate
            .getTmTextUnitVariantComments()
            .get(0)
            .getContent()
            .contains("top level placeholders"));
  }

  private void assertRejected(String target, String diagnostic) {
    TextUnitForBatchMatcherImport candidate = checkImport(target);

    assertFalse(candidate.isIncludedInLocalizedFile());
    assertEquals(Status.TRANSLATION_NEEDED, candidate.getStatus());
    assertEquals(target, candidate.getContent());
    assertEquals(1, candidate.getTmTextUnitVariantComments().size());
    TMTextUnitVariantComment comment = candidate.getTmTextUnitVariantComments().get(0);
    assertEquals(TMTextUnitVariantComment.Type.INTEGRITY_CHECK, comment.getType());
    assertEquals(TMTextUnitVariantComment.Severity.ERROR, comment.getSeverity());
    assertTrue(comment.getContent().contains(diagnostic));
  }

  private TextUnitForBatchMatcherImport checkImport(String target) {
    return checkImport(SOURCE, target, Set.of(new HtmlTagIntegrityChecker()));
  }

  private TextUnitForBatchMatcherImport checkImport(
      String source, String target, Set<TextUnitIntegrityChecker> checkers) {
    var importer = new TextUnitBatchImporterService();
    importer.integrityCheckerFactory = mock(IntegrityCheckerFactory.class);
    importer.pluralIntegrityCheckerRelaxer = new PluralIntegrityCheckerRelaxer();
    var asset = new Asset();
    when(importer.integrityCheckerFactory.getTextUnitCheckers(asset)).thenReturn(checkers);
    var current = new TextUnitDTO();
    current.setSource(source);
    current.setTargetLocale("fr");
    var candidate = new TextUnitForBatchMatcherImport();
    candidate.setCurrentTextUnit(current);
    candidate.setContent(target);
    candidate.setStatus(Status.REVIEW_NEEDED);

    importer.applyIntegrityChecks(
        asset, List.of(candidate), IntegrityChecksType.ALWAYS_USE_INTEGRITY_CHECKER_STATUS, "fr");
    return candidate;
  }
}
