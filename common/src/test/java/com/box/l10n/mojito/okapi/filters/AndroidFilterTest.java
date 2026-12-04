package com.box.l10n.mojito.okapi.filters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.box.l10n.mojito.fileformat.LocalizationParseException;
import com.box.l10n.mojito.okapi.RawDocument;
import com.box.l10n.mojito.okapi.TextUnitUtils;
import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import net.sf.okapi.common.Event;
import net.sf.okapi.common.EventType;
import net.sf.okapi.common.LocaleId;
import net.sf.okapi.common.resource.Code;
import net.sf.okapi.common.resource.TextFragment;
import net.sf.okapi.common.resource.TextUnit;
import net.sf.okapi.common.skeleton.GenericSkeleton;
import org.junit.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * @author jeanaurambault
 */
public class AndroidFilterTest {

  static Logger logger = LoggerFactory.getLogger(AndroidFilterTest.class);

  @Test
  public void preservesNativeAnnotationsAndFormattedBoldInLocalizedXml() {
    String source =
        "<resources><string name=\"review\">"
            + "<annotation tag=\"details\">Review details</annotation> or <b>remove %1$s</b>."
            + "</string></resources>";
    String target =
        "<b>Supprimer %1$s</b> ou <annotation tag=\"details\">consulter les détails</annotation>.";

    assertEquals(
        "<resources><string name=\"review\">" + target + "</string></resources>",
        localizeMarkup(source, target));
  }

  @Test
  public void preservesNativeBoldWithoutAnnotations() {
    assertEquals(
        "<resources><string name=\"item\"><b>Supprimer %1$s</b></string></resources>",
        localizeMarkup(
            "<resources><string name=\"item\"><b>Remove %1$s</b></string></resources>",
            "<b>Supprimer %1$s</b>"));
  }

  @Test
  public void preservesNativeBoldInAQuotedResource() {
    assertEquals(
        "<resources><string name=\"item\"><b>Bonjour</b></string></resources>",
        localizeMarkup(
            "<resources><string name=\"item\">\"<b>Hello</b>\"</string></resources>",
            "<b>Bonjour</b>"));
  }

  @Test
  public void keepsIntentionallyEscapedFormattedHtmlAsText() {
    assertEquals(
        "<resources><string name=\"item\">&lt;b>Supprimer %1$s&lt;/b></string></resources>",
        localizeMarkup(
            "<resources><string name=\"item\">&lt;b>Remove %1$s&lt;/b></string></resources>",
            "<b>Supprimer %1$s</b>"));
  }

  @Test
  public void escapesTextAroundAndInsideNativeSpans() throws Exception {
    Element result =
        localizedResource(
            "Before <b>name %1$s</b> after", "l'avant <b>\"nom\"\n%1$s</b> & l'après\r");
    assertEquals("l\\'avant \\\"nom\\\"\\n%1$s & l\\'après\\r", result.getTextContent());
    assertEquals("\\\"nom\\\"\\n%1$s", result.getElementsByTagName("b").item(0).getTextContent());
  }

  @Test
  public void preservesForcedAnchorsWithChangedHrefAlongsideNativeSpans() throws Exception {
    String source = "<b>Visit</b> <a href=\"https://example.com/en\">home</a>";
    String target = "<b>Voir</b> <a href=\"https://example.com/fr?a=1&b=2\">accueil</a>";
    Element result = localizedResource(source, target, "unescapeAnchorTags=true");
    assertEquals("Voir", result.getElementsByTagName("b").item(0).getTextContent());
    Element link = (Element) result.getElementsByTagName("a").item(0);
    assertNotNull(link);
    assertEquals("https://example.com/fr?a=1&b=2", link.getAttribute("href"));
    assertEquals("accueil", link.getTextContent());
  }

  @Test
  public void distinguishesNativeAndEscapedOccurrencesOfIdenticalTags() throws Exception {
    for (boolean nativeFirst : List.of(false, true)) {
      String nativeTag = "<b>source</b>";
      String literal = "&lt;b>source&lt;/b>";
      String source = nativeFirst ? nativeTag + " " + literal : literal + " " + nativeTag;
      Element result = localizedResource(source, "<b>premier</b> <b>second</b> <i>ajout</i>");
      assertEquals(1, result.getElementsByTagName("b").getLength());
      assertEquals(
          nativeFirst ? "premier" : "second",
          result.getElementsByTagName("b").item(0).getTextContent());
      assertEquals(
          nativeFirst ? "premier <b>second</b> <i>ajout</i>" : "<b>premier</b> second <i>ajout</i>",
          result.getTextContent());
      assertEquals(0, result.getElementsByTagName("i").getLength());
    }
  }

  @Test
  public void anUnpairedLiteralTagDoesNotInvalidateANativePair() throws Exception {
    Element result =
        localizedResource("Use &lt;b> for <b>bold</b>", "Utilisez <b> pour le <b>gras</b>");
    assertEquals("Utilisez <b> pour le gras", result.getTextContent());
    assertEquals("gras", result.getElementsByTagName("b").item(0).getTextContent());
  }

  @Test
  public void tracksEscapedAndroidAttributeQuotesBeforeTheSameNativeTag() throws Exception {
    String source =
        "&lt;annotation tag=\\\"label\\\">one&lt;/annotation> <annotation tag=\"label\">two</annotation>";
    Element result =
        localizedResource(
            source,
            "<annotation tag=\"label\">un</annotation> <annotation tag=\"label\">deux</annotation>");
    assertEquals(1, result.getElementsByTagName("annotation").getLength());
    assertEquals("deux", result.getElementsByTagName("annotation").item(0).getTextContent());
  }

  @Test
  public void changedAutoAnchorRemainsTextEvenWithNativeFormatting() throws Exception {
    Element result =
        localizedResource(
            "<a href=\"/one\">Open</a> <b>now</b>",
            "<a href=\"/two\">Ouvrir</a> <b>vite</b> <i>ajout</i>",
            "unescapeAnchorTags=auto");
    assertEquals("vite", result.getElementsByTagName("b").item(0).getTextContent());
    assertEquals(0, result.getElementsByTagName("a").getLength());
    assertEquals(0, result.getElementsByTagName("i").getLength());
  }

  @Test
  public void keepsOldQuotedStringEscapingAroundNativeSpans() throws Exception {
    Element result =
        localizedResource("<b>one</b>", "\"l'avant <b>l'après</b>\"", "oldEscaping=true");
    assertEquals("\"l'avant l'après\"", result.getTextContent());
  }

  private Element localizedResource(String source, String target, String... options)
      throws Exception {
    String xml =
        localizeMarkup(
            "<resources><string name=\"item\">" + source + "</string></resources>",
            target,
            options);
    return (Element)
        DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(new InputSource(new StringReader(xml)))
            .getElementsByTagName("string")
            .item(0);
  }

  private String localizeMarkup(String source, String target) {
    return localizeMarkup(source, target, new String[0]);
  }

  private String localizeMarkup(String source, String target, String... options) {
    AndroidFilter filter = new AndroidFilter();
    filter.textUnitUtils = new TextUnitUtils();
    filter.unescapeUtils = new UnescapeUtils();
    filter
        .getParameters()
        .load(
            AndroidFilter.class.getResource(AndroidFilter.ANDROIDSTRINGS_CONFIG_FILE_NAME), false);
    RawDocument document = new RawDocument(source, LocaleId.ENGLISH);
    document.setTargetLocale(LocaleId.FRENCH);
    document.setAnnotation(new FilterOptions(List.of(options)));
    ByteArrayOutputStream output = new ByteArrayOutputStream();
    try (filter;
        var writer = filter.createFilterWriter()) {
      writer.setOptions(LocaleId.FRENCH, "UTF-8");
      writer.setOutput(output);
      filter.open(document);
      filter.androidXMLEncoder.unescapeUtils = filter.unescapeUtils;
      while (filter.hasNext()) {
        Event event = filter.next();
        if (event.isTextUnit()) {
          var textUnit = event.getTextUnit();
          textUnit.setTarget(
              LocaleId.FRENCH, filter.textUnitUtils.createTargetTextContainer(textUnit, target));
        }
        writer.handleEvent(event);
      }
    }
    return output.toString(StandardCharsets.UTF_8);
  }

  @Test
  public void testUnescapeAnchorTagsOptionUpdatesExistingEncoder() {
    AndroidFilter filter = new AndroidFilter();
    AndroidXMLEncoder encoder = filter.getXMLEncoder();
    encoder.unescapeUtils = new UnescapeUtils();
    RawDocument rawDocument = new RawDocument("", LocaleId.ENGLISH);
    rawDocument.setAnnotation(new FilterOptions(List.of("unescapeAnchorTags=true")));

    filter.applyFilterOptions(rawDocument);

    assertEquals(
        "<a href=\"https://example.com\">Link</a>",
        encoder.escapeCommon("&lt;a href=\\\"https://example.com\\\"&gt;Link&lt;/a&gt;"));
  }

  @Test
  public void testAutoDetectAnchorTagsOptionDoesNotEnableGlobalUnescaping() {
    AndroidFilter filter = new AndroidFilter();
    AndroidXMLEncoder encoder = filter.getXMLEncoder();
    RawDocument rawDocument = new RawDocument("", LocaleId.ENGLISH);
    rawDocument.setAnnotation(new FilterOptions(List.of("unescapeAnchorTags=auto")));

    filter.applyFilterOptions(rawDocument);

    assertTrue(filter.autoDetectAnchorTags);
    assertFalse(encoder.unescapeAnchorTags);
  }

  @Test
  public void testGeneratedResourceValidationOptionUsesDocumentPostProcessor() {
    AndroidFilter filter = new AndroidFilter();
    RawDocument rawDocument = new RawDocument("", LocaleId.ENGLISH);
    rawDocument.setAnnotation(new FilterOptions(List.of("validateGeneratedResources=true")));

    filter.applyFilterOptions(rawDocument);

    assertTrue(filter.validateGeneratedResources);
  }

  @Test
  public void testGeneratedResourceValidationAcceptsLocaleSpecificPluralDocument() {
    AndroidFilter.AndroidFilePostProcessor postProcessor =
        new AndroidFilter.AndroidFilePostProcessor(false, false, 2, false, false, false, true);
    String localized =
        """
        <resources>
          <plurals name="subscription_renewal">
            <item quantity="other">Diperbaharui pada %1$s/bulan untuk %2$d bulan pertama anda.</item>
          </plurals>
        </resources>
        """;

    assertEquals(localized, postProcessor.execute(localized));
  }

  @Test
  public void testGeneratedResourceValidationRejectsInvalidFinalDocument() {
    AndroidFilter.AndroidFilePostProcessor postProcessor =
        new AndroidFilter.AndroidFilePostProcessor(false, false, 2, false, false, false, true);
    String localized = "<resources><string name=\"offer\">L'offre</string></resources>";

    LocalizationParseException exception =
        assertThrows(LocalizationParseException.class, () -> postProcessor.execute(localized));

    assertEquals("UNESCAPED_APOSTROPHE", exception.code());
    assertTrue(exception.getMessage().startsWith("Generated Android resource validation failed:"));
  }

  @Test
  public void testAutoDetectAnchorTagsUsesSourceInlineCodes() {
    AndroidFilter filter = new AndroidFilter();
    filter.autoDetectAnchorTags = true;
    filter.textUnitUtils = new TextUnitUtils();
    filter.unescapeUtils = new UnescapeUtils();

    TextUnit realAnchor = new TextUnit();
    TextFragment realAnchorContent = new TextFragment();
    realAnchorContent
        .append(new Code(TextFragment.TagType.OPENING, "a", "<a href=\"https://example.com\">"))
        .append("Link")
        .append(new Code(TextFragment.TagType.CLOSING, "a", "</a>"));
    realAnchor.setSourceContent(realAnchorContent);
    realAnchor.setSkeleton(new GenericSkeleton());
    filter.processTextUnit(new Event(EventType.TEXT_UNIT, realAnchor));

    TextUnit escapedAnchor = new TextUnit();
    escapedAnchor.setSourceContent(new TextFragment("<a href=\"https://example.com\">Link</a>"));
    escapedAnchor.setSkeleton(new GenericSkeleton());
    filter.processTextUnit(new Event(EventType.TEXT_UNIT, escapedAnchor));

    assertNotNull(realAnchor.getAnnotation(AndroidSourceMarkupAnnotation.class));
    assertNull(escapedAnchor.getAnnotation(AndroidSourceMarkupAnnotation.class));
  }

  @Test
  public void testGetNoteFromXMLCommentsInSkeletonNoComment() {
    String skeleton = "no comments";
    AndroidFilter instance = new AndroidFilter();
    String expResult = null;
    String result = instance.getNoteFromXMLCommentsInSkeleton(skeleton);
    assertEquals(expResult, result);
  }

  @Test
  public void testGetNoteFromXMLCommentsInSkeletonComment() {
    String skeleton = "blalbala <!-- a comment --> blalba";
    AndroidFilter instance = new AndroidFilter();
    String expResult = "a comment";
    String result = instance.getNoteFromXMLCommentsInSkeleton(skeleton);
    assertEquals(expResult, result);
  }

  @Test
  public void testGetNoteFromXMLCommentsInSkeletonMultiline() {
    String skeleton = "blalbala <!-- line 1 -->\n<!-- line 2 -->\n<!-- line 3 --> blalba";
    AndroidFilter instance = new AndroidFilter();
    String expResult = "line 1 line 2 line 3";
    String result = instance.getNoteFromXMLCommentsInSkeleton(skeleton);
    assertEquals(expResult, result);
  }

  @Test
  public void testGetNoteFromXMLCommentsInSkeletonWithSkipTranslatable() {
    String skeleton =
        "<!-- comment for untranslatable -->\n"
            + "<string name=\"to_skip\" translatable=\"false\">To skip</string>\n"
            + "<!-- comment to extract -->\n"
            + "<string name=\"to_extract\">To extract</string>\n";
    AndroidFilter instance = new AndroidFilter();
    String expResult = "comment to extract";
    String result = instance.getNoteFromXMLCommentsInSkeleton(skeleton);
    assertEquals(expResult, result);
  }

  @Test
  public void testGetCldrPluralFormOfEvent() {
    AndroidFilter instance = new AndroidFilter();
    AndroidFilter.AndroidPluralsHolder androidPluralsHolder = instance.new AndroidPluralsHolder();
    TextUnit textUnit = new TextUnit();
    textUnit.setName("plural_asdf_somestring_one");
    Event event = new Event(EventType.TEXT_UNIT, textUnit);
    assertEquals("one", androidPluralsHolder.getCldrPluralFormOfEvent(event));
  }

  @Test
  public void testUnescaping() {
    testUnescaping("Nothing", "Nothing");
    testUnescaping("  does trim   ", "does trim");
    testUnescaping(
        "\"  does not trim in quote but remove them  \"",
        "  does not trim in quote but remove them  ");
    testUnescaping(" a \n b\n   c", "a b c");

    testUnescaping("process escaped line feed \\n", "process escaped line feed \n");
    testUnescaping("process escaped cariage return \\r", "process escaped cariage return \r");
    testUnescaping("unescape other character too \\a", "unescape other character too a");

    // this is cover by the global case but call them out since they should be escaped in android
    testUnescaping("unescape single quote \'", "unescape single quote '");
    testUnescaping("unescape double quote \\\"", "unescape double quote \"");
    testUnescaping("unescape at sign \\@", "unescape at sign @");
    testUnescaping("\\@ unescape starting at sign", "@ unescape starting at sign");
    testUnescaping("unescape question mark \\?", "unescape question mark ?");

    // those are cover by the XML parser, no need to process them even though called out in the doc
    testUnescaping("&apos;", "&apos;");
    testUnescaping("&quot;", "&quot;");
    testUnescaping("&lt;", "&lt;");

    // some html tag are supported
    testUnescaping("<i>bla</i>", "<i>bla</i>");

    // multi lines and spaces
    testUnescaping("\n line1   \n   line2 \n", "line1 line2");

    // unicode escape
    var str = "Unicode\\u00A0escape";
    testUnescaping("Unicode\\u00A0escape", "Unicode\u00A0escape");
  }

  void testUnescaping(String input, String expected) {
    AndroidFilter instance = new AndroidFilter();
    instance.unescapeUtils = new UnescapeUtils();
    String s = instance.unescape(input);
    logger.debug("> Input:\n{}\n> Expected:\n{}\n> Actual:\n{}\n>>>", input, expected, s);
    assertEquals(expected, s);
  }

  @Test
  public void testPostProcessingKeepDescription() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, false, 2, false, false, false);
    String input =
        """
            <?xml version="1.0" encoding="UTF-8"?>
            <resources>
                <string name="pinterest2" description="a description">somestring to keep</string>
                <string name="pinterest">@#$untranslated$#@</string>
                <!--testing plural-->
                <plurals name="pins">
                    <item quantity="one">@#$untranslated$#@</item>
                    <item quantity="other">@#$untranslated$#@</item>
                </plurals>
                <plurals description="testing plural attr" name="pins2">
                    <item quantity="one">@#$untranslated$#@</item>
                    <item quantity="other">translated</item>
                </plurals>
                <plurals name="pins3">
                    <item quantity="one">pin fr</item>
                    <item quantity="other">pins fr</item>
                </plurals>
            </resources>
            """;
    String output = androidFilePostProcessor.execute(input);
    String expected =
        """
            <?xml version="1.0" encoding="UTF-8"?>
            <resources>
              <string description="a description" name="pinterest2">somestring to keep</string>
              <!--testing plural-->
              <plurals description="testing plural attr" name="pins2">
                <item quantity="other">translated</item>
              </plurals>
              <plurals name="pins3">
                <item quantity="one">pin fr</item>
                <item quantity="other">pins fr</item>
              </plurals>
            </resources>
            """;
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingRemoveDescription() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 2, false, false, false);
    String input =
        """
            <?xml version="1.0" encoding="UTF-8"?>
            <resources>
                <string name="pinterest2" description="a description">somestring to keep</string>
                <string name="pinterest">@#$untranslated$#@</string>
                <!--testing plural-->
                <plurals name="pins">
                    <item quantity="one">@#$untranslated$#@</item>
                    <item quantity="other">@#$untranslated$#@</item>
                </plurals>
                <plurals description="testing plural attr" name="pins2">
                    <item quantity="one">@#$untranslated$#@</item>
                    <item quantity="other">translated</item>
                </plurals>
                <plurals name="pins3">
                    <item quantity="one">pin fr</item>
                    <item quantity="other">pins fr</item>
                </plurals>
            </resources>
            """;
    String output = androidFilePostProcessor.execute(input);
    String expected =
        """
            <?xml version="1.0" encoding="UTF-8"?>
            <resources>
              <string name="pinterest2">somestring to keep</string>
              <!--testing plural-->
              <plurals name="pins2">
                <item quantity="other">translated</item>
              </plurals>
              <plurals name="pins3">
                <item quantity="one">pin fr</item>
                <item quantity="other">pins fr</item>
              </plurals>
            </resources>
            """;
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingKeepsAndroidAnchorContentInline() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 4, false, false, false);
    String input =
        """
            <resources>
                <string name="referral_invite_terms" description="Terms">S\\'apliquen els <a href="https://help.openai.com/en-us/articles/20001479">termes i condicions</a>.</string>
            </resources>
            """;

    String output = androidFilePostProcessor.execute(input);

    String expected =
        """
            <resources>
                <string name="referral_invite_terms">S\\'apliquen els <a href="https://help.openai.com/en-us/articles/20001479">termes i condicions</a>.</string>
            </resources>
            """;
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingKeepsOtherAndroidMixedContentMultiline() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 4, false, false, false);
    String input =
        """
            <resources>
                <string name="separator_date_and_time"><annotation font-weight="medium">%1$s</annotation> %2$s</string>
                <string name="formatted_title">Prefix <b>bold</b> suffix</string>
            </resources>
            """;

    String output = androidFilePostProcessor.execute(input);

    String expected =
        "<resources>\n"
            + "    <string name=\"separator_date_and_time\">\n"
            + "        <annotation font-weight=\"medium\">%1$s</annotation>\n"
            + "         %2$s\n"
            + "    </string>\n"
            + "    <string name=\"formatted_title\">\n"
            + "        Prefix \n"
            + "        <b>bold</b>\n"
            + "         suffix\n"
            + "    </string>\n"
            + "</resources>\n";
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingEmptyFile() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 2, false, false, false);
    String input = "";
    String output = androidFilePostProcessor.execute(input);
    String expected = "";
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingEmptyResourcesToEmptyFile() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(false, false, 2, false, true, true);
    String input =
        """
            <?xml version="1.0" encoding="UTF-8"?>
            <resources>
                <!-- translated elsewhere -->
            </resources>
            """;

    String output = androidFilePostProcessor.execute(input);
    assertEquals("", output);
  }

  @Test
  public void testPostProcessingNoProlog() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 2, false, false, false);
    String input =
        """
            <resources>
                <string name="pinterest2" description="a description">somestring to keep</string>
                <string name="pinterest">@#$untranslated$#@</string>
            </resources>
            """;
    String output = androidFilePostProcessor.execute(input);
    String expected =
        """
            <resources>
              <string name="pinterest2">somestring to keep</string>
            </resources>
            """;
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingRemoveTranslatableFalse() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 2, true, false, false);
    String input =
        """
            <?xml version="1.0" encoding="UTF-8"?>
            <resources>
                <string name="pinterest2" description="a description" translatable="false">somestring to keep</string>
                <string name="pinterest">@#$untranslated$#@</string>
                <!--testing plural-->
                <plurals name="pins">
                    <item quantity="one">@#$untranslated$#@</item>
                    <item quantity="other">@#$untranslated$#@</item>
                </plurals>
                <plurals description="testing plural attr" name="pins2">
                    <item quantity="one">@#$untranslated$#@</item>
                    <item quantity="other">translated</item>
                </plurals>
                <plurals name="pins3" translatable="false">
                    <item quantity="one">pin fr</item>
                    <item quantity="other">pins fr</item>
                </plurals>
            </resources>
            """;
    String output = androidFilePostProcessor.execute(input);
    String expected =
        """
             <?xml version="1.0" encoding="UTF-8"?>
             <resources>
               <!--testing plural-->
               <plurals name="pins2">
                 <item quantity="other">translated</item>
               </plurals>
             </resources>
             """;
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingRemoveMissingOther() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 2, true, false, false);
    String input =
        """
          <?xml version="1.0" encoding="UTF-8"?>
          <resources>
              <plurals name="pins">
                  <item quantity="one">pin fr</item>
              </plurals>
          </resources>
          """;
    String output = androidFilePostProcessor.execute(input);
    String expected =
        """
           <?xml version="1.0" encoding="UTF-8"?>
           <resources/>
           """;
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingRemoveMissingOtherUntranslated() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 2, true, false, false);
    String input =
        """
          <?xml version="1.0" encoding="UTF-8"?>
          <resources>
              <plurals name="pins">
                  <item quantity="one">pin fr</item>
                  <item quantity="other">@#$untranslated$#@</item>
              </plurals>
          </resources>
          """;
    String output = androidFilePostProcessor.execute(input);
    String expected =
        """
           <?xml version="1.0" encoding="UTF-8"?>
           <resources/>
           """;
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingStandaloneNo() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 2, true, false, false);
    String input =
        """
                <?xml version="1.0" encoding="UTF-8" standalone="no"?>
                <resources>
                    <string name="pinterest2" description="a description" translatable="false">somestring to keep</string>
                    <string name="pinterest">@#$untranslated$#@</string>
                    <!--testing plural-->
                    <plurals name="pins">
                        <item quantity="one">@#$untranslated$#@</item>
                        <item quantity="other">@#$untranslated$#@</item>
                    </plurals>
                    <plurals description="testing plural attr" name="pins2">
                        <item quantity="one">@#$untranslated$#@</item>
                        <item quantity="other">translated</item>
                    </plurals>
                    <plurals name="pins3" translatable="false">
                        <item quantity="one">pin fr</item>
                        <item quantity="other">pins fr</item>
                    </plurals>
                </resources>
                """;
    String output = androidFilePostProcessor.execute(input);
    String expected =
        """
                 <?xml version="1.0" encoding="UTF-8" standalone="no"?>
                 <resources>
                   <!--testing plural-->
                   <plurals name="pins2">
                     <item quantity="other">translated</item>
                   </plurals>
                 </resources>
                 """;
    assertEquals(expected, output);
  }

  @Test
  public void testPostProcessingStandaloneYes() {
    AndroidFilter.AndroidFilePostProcessor androidFilePostProcessor =
        new AndroidFilter.AndroidFilePostProcessor(true, true, 2, true, false, false);
    String input =
        """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <resources>
                    <string name="pinterest2" description="a description" translatable="false">somestring to keep</string>
                    <string name="pinterest">@#$untranslated$#@</string>
                    <!--testing plural-->
                    <plurals name="pins">
                        <item quantity="one">@#$untranslated$#@</item>
                        <item quantity="other">@#$untranslated$#@</item>
                    </plurals>
                    <plurals description="testing plural attr" name="pins2">
                        <item quantity="one">@#$untranslated$#@</item>
                        <item quantity="other">translated</item>
                    </plurals>
                    <plurals name="pins3" translatable="false">
                        <item quantity="one">pin fr</item>
                        <item quantity="other">pins fr</item>
                    </plurals>
                </resources>
                """;
    String output = androidFilePostProcessor.execute(input);
    String expected =
        """
                 <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                 <resources>
                   <!--testing plural-->
                   <plurals name="pins2">
                     <item quantity="other">translated</item>
                   </plurals>
                 </resources>
                 """;
    assertEquals(expected, output);
  }
}
