package com.box.l10n.mojito.fileformat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Test;

public class MdxTranslationEvalBridgeTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String SOURCE =
      "import Map from './Map';\n\n"
          + "{/* mojito-id: z.title */}\n# A room\n\n<Map />\n\n"
          + "{/* mojito-id: a.body */}\nUse `roomctl` or [help](https://example.com/help).\n";

  @Test
  public void exportsProductionOrderAndBlockRoles() {
    ObjectNode input = JSON.createObjectNode().put("command", "extract");
    input
        .putArray("documents")
        .addObject()
        .put("id", "rooms")
        .put("path", "rooms.mdx")
        .put("content", SOURCE);
    var result = MdxTranslationEvalBridge.evaluate(input);
    assertTrue(result.path("valid").asBoolean());
    var document = result.path("documents").get(0);
    assertEquals("z.title", document.path("units").get(0).path("name").asText());
    assertEquals("heading", document.path("units").get(0).path("type").asText());
    assertTrue(document.path("units").get(0).path("description").isNull());
    assertEquals(2, document.path("slots").size());
  }

  @Test
  public void rejectsFixturesWithImplicitIdsAtExtraction() {
    ObjectNode input = JSON.createObjectNode().put("command", "extract");
    input
        .putArray("documents")
        .addObject()
        .put("id", "rooms")
        .put("path", "rooms.mdx")
        .put("content", "# A room\n");
    var result = MdxTranslationEvalBridge.evaluate(input);
    assertFalse(result.path("valid").asBoolean());
    assertTrue(result.path("error").asText().contains("explicit mojito-id"));
  }

  @Test
  public void reconstructsCandidatesButRejectsProtectedTokensAndMissingUnits() {
    ObjectNode input = JSON.createObjectNode().put("command", "render").put("source", SOURCE);
    ObjectNode targets = input.putObject("targets");
    targets.put("z.title", "Une salle");
    assertFalse(MdxTranslationEvalBridge.evaluate(input).path("valid").asBoolean());
    targets.put("a.body", "Utilisez `roomctl` ou [l'aide](https://example.com/help).");
    var valid = MdxTranslationEvalBridge.evaluate(input);
    assertTrue(valid.path("valid").asBoolean());
    assertTrue(valid.path("content").asText().contains("import Map from './Map';"));
    targets.put("a.body", "Utilisez `other` ou [l'aide](https://example.com/help).");
    assertFalse(MdxTranslationEvalBridge.evaluate(input).path("valid").asBoolean());
  }

  @Test
  public void wholeDocumentValidationPreservesTemplateAndIds() {
    ObjectNode input =
        JSON.createObjectNode().put("command", "validate_document").put("source", SOURCE);
    String candidate = SOURCE.replace("A room", "Une salle");
    input.put("candidate", candidate);
    assertTrue(MdxTranslationEvalBridge.evaluate(input).path("valid").asBoolean());
    input.put("candidate", candidate.replace("./Map", "./Other"));
    assertFalse(MdxTranslationEvalBridge.evaluate(input).path("valid").asBoolean());
    input.put("candidate", candidate.replace("z.title", "changed.title"));
    assertFalse(MdxTranslationEvalBridge.evaluate(input).path("valid").asBoolean());
    input.put("candidate", candidate + "\n");
    assertFalse(MdxTranslationEvalBridge.evaluate(input).path("valid").asBoolean());
  }
}
