package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesRequest;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesResponse;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateSourcePromptRuleService.ActiveSourcePromptRule;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput.TextUnit;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.Test;

public class AiTranslateGenerationTest {
  private static final String SCREENSHOT = "00000000-0000-0000-0000-000000000001";
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final AiTranslateGeneration aiTranslateGeneration =
      new AiTranslateGeneration(objectMapper);

  public AiTranslateGenerationTest() {
    AiTranslateService.configureObjectMapper(objectMapper);
  }

  @Test
  public void sharedAssetPlanCarriesBilingualReferencesAndOnlySelectedOutputs() {
    var first = unit(1, "Send", null);
    var second = unit(2, "Save", null);
    var document = document(List.of(first, second), true);
    var requests =
        aiTranslateGeneration.prepare(
            settings(AiTranslateType.TARGET_ONLY_DOCUMENT_V1),
            List.of(first, second),
            Map.of(1L, document, 2L, document),
            Map.of());

    assertThat(requests).hasSize(1);
    assertThat(requests.getFirst().selected()).containsExactly(first, second);
    JsonNode input = input(requests.getFirst().request());
    assertThat(input.get("selectedTextUnitIds")).hasSize(2);
    assertThat(input.at("/document/units/2/existingTarget/content").asText())
        .isEqualTo("Vos fichiers");
    assertThat(input.has("textUnitsToTranslate")).isFalse();
    assertThat(requests.getFirst().request().instructions()).contains("selectedTextUnitIds");
    assertThat(requests.getFirst().request().text().format().strict()).isTrue();
    var flatRequests =
        aiTranslateGeneration.prepare(
            settings(AiTranslateType.TARGET_ONLY_NEW),
            List.of(first, second),
            Map.of(1L, document, 2L, document),
            Map.of());
    assertThat(flatRequests).hasSize(2);
    assertThat(input(flatRequests.getFirst().request()).has("textUnitsToTranslate")).isTrue();
    assertThat(first.textUnit().getTarget()).isNull();
  }

  @Test
  public void sourceRulePluralAndCallerGuidanceSplitOtherwiseCompatibleUnits() {
    var normal = unit(1, "Send", SCREENSHOT);
    var plural = unit(2, "{count, plural, one {# file} other {# files}}", SCREENSHOT);
    var rules =
        List.of(
            new ActiveSourcePromptRule(
                1L, "Action tone", 0, "Send", "Use action language.", Pattern.compile("Send")));
    var matcher = new AiTranslateSourcePromptRuleService(null);
    normal =
        new AiTranslateGeneration.Unit(
            normal.textUnit(), normal.input(), matcher.matchPromptSuffixes("Send", rules));
    var requests =
        aiTranslateGeneration.prepare(
            settings(AiTranslateType.TARGET_ONLY_NEW),
            List.of(normal, plural),
            Map.of(),
            Map.of(SCREENSHOT, "data:image/png;base64,AA=="));

    assertThat(requests).hasSize(2);
    assertThat(requests.get(0).request().instructions())
        .contains("Locale guidance.", "Use action language.", "Caller guidance.");
    assertThat(requests.get(1).request().instructions())
        .contains("ICU/CLDR cardinal plural", "Caller guidance.");
    for (var request : requests) {
      assertThat(request.request().input()).hasSize(2);
      assertThat(request.request().input().get(1).content().getFirst())
          .isEqualTo(new ResponsesRequest.InputMessage.ImageUrl("data:image/png;base64,AA=="));
      assertThat(request.request().reasoning().effort()).isEqualTo("medium");
      assertThat(request.request().serviceTier()).isEqualTo("default");
    }
  }

  @Test
  public void sourceOnlyGroupingRetainsScreenshotAndSingleOutputBoundaries() {
    var first = unit(1, "Send", SCREENSHOT);
    var second = unit(2, "Save", SCREENSHOT);
    var third = unit(3, "Cancel", null);
    var units = List.of(first, second, third);
    assertThat(
            aiTranslateGeneration.prepare(
                settings(AiTranslateType.TARGET_ONLY_NEW), units, Map.of(), Map.of()))
        .extracting(request -> request.selected().size())
        .containsExactly(2, 1);
    assertThat(
            aiTranslateGeneration.prepare(
                settings(AiTranslateType.TARGET_ONLY), units, Map.of(), Map.of()))
        .extracting(request -> request.selected().size())
        .containsExactly(1, 1, 1);
  }

  @Test
  public void documentLimitsSplitSelectedMembershipWithoutDroppingUnits() {
    List<AiTranslateGeneration.Unit> selected = new ArrayList<>();
    for (int id = 1; id <= 65; id++) selected.add(unit(id, "Item " + id, null));
    var document = document(selected, false);
    Map<Long, AiTranslateDocumentContextProvider.Snapshot> contexts = new LinkedHashMap<>();
    for (var unit : selected) contexts.put(unit.input().tmTextUnitId(), document);
    var requests =
        aiTranslateGeneration.prepare(
            settings(AiTranslateType.TARGET_ONLY_DOCUMENT_V1), selected, contexts, Map.of());
    assertThat(requests).hasSize(2);
    assertThat(
            requests.stream()
                .flatMap(request -> request.selected().stream())
                .map(unit -> unit.input().tmTextUnitId())
                .toList())
        .containsExactlyElementsOf(
            selected.stream().map(unit -> unit.input().tmTextUnitId()).toList());
    assertThat(requests)
        .allSatisfy(request -> assertThat(request.selected()).hasSizeLessThanOrEqualTo(64));
  }

  @Test
  public void parserRejectsIncompleteResponsesUnexpectedIdsDuplicatesAndBlankTargets() {
    var source = unit(1, "Send", null).textUnit();
    assertThatThrownBy(
            () ->
                aiTranslateGeneration.parse(
                    AiTranslateType.TARGET_ONLY_NEW, List.of(source), response("incomplete", "{}")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("did not complete");
    for (String json :
        List.of(
            "{\"targets\":[{\"tmTextUnitId\":2,\"target\":\"Envoyer\"}]}",
            "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\"Envoyer\"},{\"tmTextUnitId\":1,\"target\":\"Envoyer\"}]}",
            "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\" \"}]}")) {
      assertThatThrownBy(
              () ->
                  aiTranslateGeneration.parse(
                      AiTranslateType.TARGET_ONLY_NEW,
                      List.of(source),
                      response("completed", json)))
          .isInstanceOf(RuntimeException.class);
    }
  }

  @Test
  public void candidateUsesProductionWhitespaceFixAndFormatPolicyWithoutChangingSource() {
    var source = unit(1, " Send {name} ", null).textUnit();
    source.setTarget("Old target");
    Object good =
        aiTranslateGeneration.parse(
            AiTranslateType.TARGET_ONLY_NEW,
            List.of(source),
            response(
                "completed", "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\"Envoyer {name}\"}]}"));
    var candidate =
        AiTranslateGeneration.candidate(AiTranslateType.TARGET_ONLY_NEW, source, good, "fr", true);
    assertThat(candidate.target()).isEqualTo(" Envoyer {name} ");
    assertThat(candidate.accepted()).isTrue();
    Object broken =
        aiTranslateGeneration.parse(
            AiTranslateType.TARGET_ONLY_NEW,
            List.of(source),
            response(
                "completed",
                "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\"Envoyer {surname}\"}]}"));
    var rejected =
        AiTranslateGeneration.candidate(
            AiTranslateType.TARGET_ONLY_NEW, source, broken, "fr", true);
    assertThat(rejected.accepted()).isFalse();
    assertThat(rejected.repairable()).isTrue();
    assertThat(rejected.evaluation().diagnostics())
        .anyMatch(diagnostic -> diagnostic.code().equals("unknown-argument"));
    assertThat(
            AiTranslateGeneration.candidate(
                    AiTranslateType.TARGET_ONLY_NEW, source, broken, "fr", false)
                .accepted())
        .isTrue();
    assertThat(source.getTarget()).isEqualTo("Old target");
    assertThat(source.getSource()).isEqualTo(" Send {name} ");
  }

  @Test
  public void repairKeepsDocumentAndImageButNarrowsSelectedMembership() {
    var first = unit(1, "Send {name}", SCREENSHOT);
    var second = unit(2, "Save", SCREENSHOT);
    var document = document(List.of(first, second), true);
    var original =
        aiTranslateGeneration
            .prepare(
                settings(AiTranslateType.TARGET_ONLY_DOCUMENT_V1),
                List.of(first, second),
                Map.of(1L, document, 2L, document),
                Map.of(SCREENSHOT, "data:image/png;base64,AA=="))
            .getFirst()
            .request();
    var evaluation = AiTranslateCandidateValidation.evaluate(first.textUnit(), "Envoyer", "fr");
    var repair =
        aiTranslateGeneration.buildRepairRequest(
            original,
            AiTranslateType.TARGET_ONLY_DOCUMENT_V1,
            first.textUnit(),
            "Envoyer",
            evaluation);
    assertThat(input(repair).get("selectedTextUnitIds")).hasSize(1);
    assertThat(input(repair).get("selectedTextUnitIds").get(0).asLong()).isEqualTo(1);
    assertThat(input(repair).get("document")).isEqualTo(input(original).get("document"));
    assertThat(repair.input().get(1)).isEqualTo(original.input().get(1));
    assertThat(repair.instructions()).contains(AiTranslateCandidateValidation.REPAIR_INSTRUCTION);
    assertThatThrownBy(
            () ->
                aiTranslateGeneration.buildRepairRequest(
                    original,
                    AiTranslateType.TARGET_ONLY_DOCUMENT_V1,
                    unit(42, "Unselected", null).textUnit(),
                    "Traduction",
                    evaluation))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private AiTranslateService.GenerationSettings settings(AiTranslateType type) {
    return new AiTranslateService.GenerationSettings(
        "fr",
        "example-model",
        type,
        "medium",
        "low",
        "default",
        "Locale guidance.",
        "Caller guidance.");
  }

  private AiTranslateGeneration.Unit unit(long id, String source, String screenshot) {
    TextUnitDTO dto = new TextUnitDTO();
    dto.setTmTextUnitId(id);
    dto.setSource(source);
    dto.setTargetLocale("fr");
    dto.setComment(screenshot == null ? null : "s:" + screenshot);
    return new AiTranslateGeneration.Unit(
        dto, new TextUnit(id, source, dto.getComment(), null, List.of(), List.of()), null);
  }

  private AiTranslateDocumentContextProvider.Snapshot document(
      List<AiTranslateGeneration.Unit> selected, boolean reference) {
    List<AiTranslateDocumentContextProvider.Unit> units = new ArrayList<>();
    for (var unit : selected)
      units.add(
          new AiTranslateDocumentContextProvider.Unit(
              unit.input().tmTextUnitId(),
              units.size(),
              "paragraph",
              unit.input().source(),
              unit.input().sourceDescription(),
              null,
              "missing",
              null,
              List.of(),
              false));
    if (reference)
      units.add(
          new AiTranslateDocumentContextProvider.Unit(
              999L,
              units.size(),
              "heading",
              "Your files",
              null,
              "Vos fichiers",
              "current",
              null,
              List.of(),
              false));
    return new AiTranslateDocumentContextProvider.Snapshot(
        50L, 500L, "EXPLICIT_ASSET", units, units.size(), true, null, null);
  }

  private JsonNode input(ResponsesRequest request) {
    return objectMapper.readValueUnchecked(
        ((ResponsesRequest.InputMessage.Text) request.input().getFirst().content().getFirst())
            .text(),
        JsonNode.class);
  }

  private ResponsesResponse response(String status, String json) {
    return new ResponsesResponse(
        "example-response",
        "response",
        1L,
        status,
        null,
        null,
        "example-model",
        List.of(
            new ResponsesResponse.Output(
                "message",
                "message",
                "completed",
                List.of(new ResponsesResponse.Content("output_text", json)),
                "assistant")),
        null,
        null);
  }
}
