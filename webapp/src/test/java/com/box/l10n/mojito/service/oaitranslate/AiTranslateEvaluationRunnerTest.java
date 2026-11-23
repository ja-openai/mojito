package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.box.l10n.mojito.openai.OpenAIClient.ResponsesRequest;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AiTranslateEvaluationRunnerTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test
  public void plansActualProductionGroupingAndFrozenRequestRoundTrips() throws Exception {
    ObjectNode plan = plan("NONE,ASSET", 10, false, false, "First", "Second");
    assertThat(plan.path("jobs")).hasSize(3);
    assertThat(plan.path("jobs").get(0).path("selected")).hasSize(1);
    assertThat(plan.path("jobs").get(2).path("selected")).hasSize(2);
    for (JsonNode job : plan.path("jobs")) {
      ResponsesRequest restored = AiTranslateEvaluationRunner.decodeRequest(job.path("request"));
      assertThat((JsonNode) AiTranslateEvaluationRunner.WIRE.valueToTree(restored))
          .isEqualTo(job.path("request"));
      assertThat(restored.instructions())
          .contains(AiTranslateType.TARGET_ONLY_DOCUMENT_V1.getPrompt());
      assertThat(job.path("request").toString()).doesNotContain("Evaluator-only marker");
    }
    assertThat(plan.path("jobs").get(0).path("rubric").toString())
        .contains("Evaluator-only marker");
    assertThat(plan.path("explicitOutputTokenCap").asBoolean()).isFalse();
  }

  @Test
  public void comparesProductionGenerationTypesAtEachContextMode() throws Exception {
    ObjectNode plan =
        planForTypes(
            "NONE,ASSET",
            "TARGET_ONLY_NEW,TARGET_ONLY_DOCUMENT_V1",
            8,
            false,
            false,
            "First",
            "Second");
    assertThat(plan.path("jobs")).hasSize(7);
    for (JsonNode job : plan.path("jobs")) {
      boolean document =
          job.path("generationType").asText().equals("TARGET_ONLY_DOCUMENT_V1")
              && job.path("mode").asText().equals("ASSET");
      var request = AiTranslateEvaluationRunner.decodeRequest(job.path("request"));
      JsonNode payload =
          AiTranslateEvaluationRunner.JSON.readTree(
              ((ResponsesRequest.InputMessage.Text) request.input().getFirst().content().getFirst())
                  .text());
      assertThat(payload.has("document")).isEqualTo(document);
      assertThat(job.path("requestShape").asText()).isEqualTo(document ? "document" : "text_units");
      assertThat(request.instructions())
          .contains(AiTranslateType.valueOf(job.path("generationType").asText()).getPrompt());
    }
    Path output = savePlan(plan);
    AiTranslateEvaluationRunner.run(output, (request, timeout) -> response(request, false));
    ObjectNode summary = AiTranslateEvaluationRunner.summarize(output);
    assertThat(summary.path("trials")).hasSize(4);
    assertThat(summary.path("acceptedSelectedOutputs").asInt()).isEqualTo(8);
    assertThat(Files.readString(output.resolve("report.md")))
        .contains(
            "TARGET_ONLY_NEW | ASSET | text_units", "TARGET_ONLY_DOCUMENT_V1 | ASSET | document");
  }

  @Test
  public void requestDecoderPreservesImageContentAndSchemaType() {
    ResponsesRequest original =
        ResponsesRequest.builder()
            .model("example-model")
            .instructions("Translate")
            .reasoningEffort("medium")
            .textVerbosity("low")
            .addUserText("Example")
            .addUserImageUrl("data:image/png;base64,AA==")
            .addUserImageFileId("example-file")
            .addJsonSchema(AiTranslateType.CompletionMultiTextUnitOutput.class)
            .serviceTier("default")
            .build();
    JsonNode wire = AiTranslateEvaluationRunner.WIRE.valueToTree(original);
    assertThat(
            (JsonNode)
                AiTranslateEvaluationRunner.WIRE.valueToTree(
                    AiTranslateEvaluationRunner.decodeRequest(wire)))
        .isEqualTo(wire);
    ObjectNode changed = wire.deepCopy();
    changed.put("unsupported_request_field", true);
    assertThatThrownBy(() -> AiTranslateEvaluationRunner.decodeRequest(changed))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("round-trip");
  }

  @Test
  public void runsWithStubbedTransportAndReusesExactCompletedOutcomes() throws Exception {
    Path output = savePlan(plan("ASSET", 3, false, false, "First", "Second"));
    AtomicInteger calls = new AtomicInteger();
    AiTranslateEvaluationRunner.Transport transport =
        (request, timeout) -> {
          calls.incrementAndGet();
          assertThat(timeout.toSeconds()).isEqualTo(60);
          return response(request, false);
        };
    AiTranslateEvaluationRunner.run(output, transport);
    AiTranslateEvaluationRunner.run(output, transport);
    ObjectNode summary = AiTranslateEvaluationRunner.summarize(output);
    assertThat(calls.get()).isEqualTo(1);
    assertThat(summary.path("actualCallsIncludingRepair").asInt()).isEqualTo(1);
    assertThat(summary.path("acceptedSelectedOutputs").asInt()).isEqualTo(2);
    assertThat(summary.path("expectedSelectedOutputs").asInt()).isEqualTo(2);
    assertThat(summary.path("reportedInputTokens").asInt()).isEqualTo(12);
    assertThat(summary.path("reportedOutputTokens").asInt()).isEqualTo(4);
    assertThat(Files.readString(output.resolve("report.md"))).contains("not a quality score");
  }

  @Test
  public void transportFailureAndInterruptedCallAreNeverSilentlyRepeated() throws Exception {
    Path failed = savePlan(plan("ASSET", 2, false, false, "First"));
    AtomicInteger calls = new AtomicInteger();
    AiTranslateEvaluationRunner.run(
        failed,
        (request, timeout) -> {
          calls.incrementAndGet();
          throw new IOException("synthetic failure");
        });
    AiTranslateEvaluationRunner.run(
        failed,
        (request, timeout) -> {
          throw new AssertionError("must not retry");
        });
    assertThat(calls.get()).isEqualTo(1);
    assertThat(
            AiTranslateEvaluationRunner.summarize(failed).path("failedOrMissingRequests").asInt())
        .isEqualTo(1);

    Path interrupted = savePlan(plan("ASSET", 2, false, false, "Second"));
    assertThatThrownBy(
            () ->
                AiTranslateEvaluationRunner.run(
                    interrupted,
                    (request, timeout) -> {
                      throw new AssertionError("simulated process interruption");
                    }))
        .isInstanceOf(AssertionError.class);
    AiTranslateEvaluationRunner.run(
        interrupted,
        (request, timeout) -> {
          throw new AssertionError("must retain uncertain call");
        });
    JsonNode result =
        AiTranslateEvaluationRunner.read(interrupted.resolve("results/job-00001.json"));
    assertThat(result.path("status").asText()).isEqualTo("running");
    assertThat(result.path("calls")).hasSize(1);
  }

  @Test
  public void malformedOutputUsesProductionMembershipGate() throws Exception {
    Path output = savePlan(plan("ASSET", 2, false, false, "First", "Second"));
    AiTranslateEvaluationRunner.run(output, (request, timeout) -> response(request, true));
    ObjectNode summary = AiTranslateEvaluationRunner.summarize(output);
    assertThat(summary.path("failedOrMissingRequests").asInt()).isEqualTo(1);
    assertThat(summary.path("acceptedSelectedOutputs").asInt()).isZero();
    assertThat(summary.path("expectedSelectedOutputs").asInt()).isEqualTo(2);
  }

  @Test
  public void detectsChangedPlanResponseAndCandidateArtifacts() throws Exception {
    Path output = savePlan(plan("ASSET", 2, false, false, "First"));
    AiTranslateEvaluationRunner.run(output, (request, timeout) -> response(request, false));
    Path resultFile = output.resolve("results/job-00001.json");
    ObjectNode original = (ObjectNode) AiTranslateEvaluationRunner.read(resultFile);
    ObjectNode changed = original.deepCopy();
    ((ObjectNode) changed.path("candidates").path("1")).put("target", "Changed saved target");
    AiTranslateEvaluationRunner.save(resultFile, changed);
    assertThatThrownBy(() -> AiTranslateEvaluationRunner.summarize(output))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("candidates differ");
    changed = original.deepCopy();
    ((ObjectNode) changed.path("calls").get(0).path("response")).put("model", "changed-model");
    AiTranslateEvaluationRunner.save(resultFile, changed);
    assertThatThrownBy(() -> AiTranslateEvaluationRunner.summarize(output))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("response hash");
    AiTranslateEvaluationRunner.save(resultFile, original);
    ObjectNode plan = (ObjectNode) AiTranslateEvaluationRunner.read(output.resolve("plan.json"));
    plan.put("maxRequests", 50);
    AiTranslateEvaluationRunner.save(output.resolve("plan.json"), plan);
    assertThatThrownBy(
            () ->
                AiTranslateEvaluationRunner.run(
                    output, (request, timeout) -> response(request, false)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("plan hash");
  }

  @Test
  public void repairUsesProductionBuilderAndCountsAgainstFrozenBudget() throws Exception {
    Path output = savePlan(plan("ASSET", 2, true, true, "Hello {name}"));
    AtomicInteger calls = new AtomicInteger();
    AiTranslateEvaluationRunner.run(
        output,
        (request, timeout) -> {
          int call = calls.incrementAndGet();
          if (call == 1) return targetResponse(1L, "Bonjour {surname}");
          assertThat(request.instructions()).contains("Repair only");
          return targetResponse(1L, "Bonjour {name}");
        });
    ObjectNode summary = AiTranslateEvaluationRunner.summarize(output);
    assertThat(calls.get()).isEqualTo(2);
    assertThat(summary.path("actualCallsIncludingRepair").asInt()).isEqualTo(2);
    assertThat(summary.path("acceptedSelectedOutputs").asInt()).isEqualTo(1);

    Path limited = savePlan(plan("ASSET", 1, true, true, "Hello {name}"));
    AtomicInteger limitedCalls = new AtomicInteger();
    AiTranslateEvaluationRunner.run(
        limited,
        (request, timeout) -> {
          limitedCalls.incrementAndGet();
          return targetResponse(1L, "Bonjour {surname}");
        });
    assertThat(limitedCalls.get()).isEqualTo(1);
    assertThat(
            AiTranslateEvaluationRunner.summarize(limited).path("failedOrMissingRequests").asInt())
        .isEqualTo(1);
  }

  @Test
  public void failedRepairPreservesOtherCandidatesInEitherOrderAndWithBudgetExhaustion()
      throws Exception {
    for (boolean failingFirst : new boolean[] {true, false}) {
      for (int budget : new int[] {1, 2}) {
        Path output =
            savePlan(
                plan(
                    "ASSET",
                    budget,
                    true,
                    true,
                    failingFirst ? "Hello {name}" : "Ready",
                    failingFirst ? "Ready" : "Hello {name}"));
        AtomicInteger calls = new AtomicInteger();
        AiTranslateEvaluationRunner.run(
            output,
            (request, timeout) -> {
              if (calls.incrementAndGet() > 1) throw new IOException("synthetic repair timeout");
              ArrayNode targets = AiTranslateEvaluationRunner.JSON.createArrayNode();
              targets
                  .addObject()
                  .put("tmTextUnitId", 1L)
                  .put("target", failingFirst ? "Bonjour {surname}" : "Prêt");
              targets
                  .addObject()
                  .put("tmTextUnitId", 2L)
                  .put("target", failingFirst ? "Prêt" : "Bonjour {surname}");
              return responseWithTargets(targets);
            });
        ObjectNode summary = AiTranslateEvaluationRunner.summarize(output);
        assertThat(calls.get()).isEqualTo(budget);
        assertThat(summary.path("acceptedSelectedOutputs").asInt()).isEqualTo(1);
        assertThat(summary.path("expectedSelectedOutputs").asInt()).isEqualTo(2);
        JsonNode result =
            AiTranslateEvaluationRunner.read(output.resolve("results/job-00001.json"));
        assertThat(result.path("status").asText()).isEqualTo("partial");
        assertThat(result.path("candidates")).hasSize(2);
        AiTranslateEvaluationRunner.run(
            output,
            (request, timeout) -> {
              throw new AssertionError("must retain repair outcome");
            });
      }
    }
  }

  @Test
  public void generationUsesTheProductionMapperAndPartialUsageStaysUnknown() throws Exception {
    ObjectNode plan = plan("ASSET", 2, false, false, "First");
    JsonNode job = plan.path("jobs").get(0);
    Path cases = Path.of(job.path("fixtureHashes").fieldNames().next());
    var scenario = AiTranslateEvaluationFixtures.load(cases).getFirst();
    var input =
        AiTranslateEvaluationFixtures.prepare(
            scenario, "fr", "ASSET", false, AiTranslateType.TARGET_ONLY_DOCUMENT_V1);
    var mapper = new com.box.l10n.mojito.json.ObjectMapper();
    AiTranslateService.configureObjectMapper(mapper);
    var generation = new AiTranslateGeneration(mapper);
    var settings =
        new AiTranslateService.GenerationSettings(
            "fr",
            "example-model",
            AiTranslateType.TARGET_ONLY_DOCUMENT_V1,
            "medium",
            "low",
            "default",
            "",
            "");
    JsonNode expected =
        AiTranslateEvaluationRunner.WIRE.valueToTree(
            generation
                .prepare(settings, input.units(), input.documents(), input.screenshotDataUrls())
                .getFirst()
                .request());
    assertThat(job.path("request")).isEqualTo(expected);
    Path output = savePlan(plan);
    AiTranslateEvaluationRunner.run(
        output,
        (request, timeout) -> {
          ObjectNode response =
              AiTranslateEvaluationRunner.WIRE.valueToTree(response(request, false));
          ((ObjectNode) response.path("usage")).remove("output_tokens");
          return AiTranslateEvaluationRunner.WIRE.convertValue(response, ResponsesResponse.class);
        });
    ObjectNode summary = AiTranslateEvaluationRunner.summarize(output);
    assertThat(summary.path("callsWithoutUsage").asInt()).isEqualTo(1);
    assertThat(summary.path("reportedInputTokens").asInt()).isEqualTo(12);
  }

  @Test
  public void refusesOversizedPlanAndCheckoutOrSymlinkOutputs() throws Exception {
    assertThatThrownBy(() -> plan("NONE,ASSET", 1, false, false, "First", "Second"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("max-requests");
    Path root = temporary.newFolder("checkout").toPath();
    assertThatThrownBy(
            () -> AiTranslateEvaluationRunner.externalPath(root, root.resolve("ignored/results")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("outside");
    Path alias = temporary.getRoot().toPath().resolve("alias");
    Files.createSymbolicLink(alias, root);
    assertThatThrownBy(
            () -> AiTranslateEvaluationRunner.externalPath(root, alias.resolve("results")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("outside");
    Path accepted = temporary.getRoot().toPath().resolve("outside/results");
    assertThat(AiTranslateEvaluationRunner.externalPath(root, accepted))
        .isEqualTo(accepted.toRealPath());
  }

  private ObjectNode plan(
      String modes, int budget, boolean validation, boolean repair, String... sources)
      throws Exception {
    return planForTypes(modes, "TARGET_ONLY_DOCUMENT_V1", budget, validation, repair, sources);
  }

  private ObjectNode planForTypes(
      String modes, String types, int budget, boolean validation, boolean repair, String... sources)
      throws Exception {
    ObjectNode fixture = AiTranslateEvaluationRunner.JSON.createObjectNode();
    fixture.putArray("locales").add("fr");
    ObjectNode scenario = fixture.putArray("cases").addObject();
    scenario.put("id", "synthetic-example");
    scenario.put("kind", "virtual");
    scenario.putArray("rubric").add("Evaluator-only marker");
    ArrayNode selected = scenario.putArray("selected_ids");
    ArrayNode units = scenario.putArray("units");
    for (int i = 0; i < sources.length; i++) {
      selected.add(i + 1);
      units
          .addObject()
          .put("id", i + 1)
          .put("source", sources[i])
          .put("position", i)
          .put("comment", "Synthetic fixture");
    }
    scenario.putObject("targets").putObject("fr");
    scenario.putObject("previous").putObject("fr");
    scenario.putObject("checks").putObject("fr");
    Path cases = temporary.newFile("cases-" + System.nanoTime() + ".json").toPath();
    AiTranslateEvaluationRunner.save(cases, fixture);
    Map<String, String> options = new LinkedHashMap<>();
    options.put("cases", cases.toString());
    options.put("model", "example-model");
    options.put("effort", "medium");
    options.put("modes", modes);
    options.put("types", types);
    options.put("max-requests", Integer.toString(budget));
    options.put("timeout-seconds", "60");
    options.put("validate-message-formats", Boolean.toString(validation));
    options.put("repair", Boolean.toString(repair));
    return AiTranslateEvaluationRunner.plan(repositoryRoot(), options);
  }

  private Path savePlan(ObjectNode plan) throws Exception {
    Path output = temporary.newFolder().toPath();
    AiTranslateEvaluationRunner.save(output.resolve("plan.json"), plan);
    return output;
  }

  private static Path repositoryRoot() {
    Path root = Path.of("").toAbsolutePath();
    while (!Files.isDirectory(root.resolve("dev-tools/translation-eval"))) root = root.getParent();
    return root;
  }

  private static ResponsesResponse response(ResponsesRequest request, boolean omitLast)
      throws Exception {
    String text =
        ((ResponsesRequest.InputMessage.Text) request.input().getFirst().content().getFirst())
            .text();
    JsonNode input = AiTranslateEvaluationRunner.JSON.readTree(text);
    ArrayNode targets = AiTranslateEvaluationRunner.JSON.createArrayNode();
    if (input.has("selectedTextUnitIds")) {
      for (JsonNode id : input.path("selectedTextUnitIds"))
        targets
            .addObject()
            .put("tmTextUnitId", id.asLong())
            .put("target", "Exemple " + id.asLong());
    } else {
      for (JsonNode unit : input.path("textUnitsToTranslate"))
        targets
            .addObject()
            .put("tmTextUnitId", unit.path("tmTextUnitId").asLong())
            .put("target", "Exemple " + unit.path("tmTextUnitId").asLong());
    }
    if (omitLast) targets.remove(targets.size() - 1);
    return responseWithTargets(targets);
  }

  private static ResponsesResponse targetResponse(long id, String target) {
    ArrayNode targets = AiTranslateEvaluationRunner.JSON.createArrayNode();
    targets.addObject().put("tmTextUnitId", id).put("target", target);
    return responseWithTargets(targets);
  }

  private static ResponsesResponse responseWithTargets(ArrayNode targets) {
    ObjectNode body = AiTranslateEvaluationRunner.JSON.createObjectNode();
    body.put("id", "example-response");
    body.put("status", "completed");
    body.put("model", "example-model");
    body.putObject("usage").put("input_tokens", 12).put("output_tokens", 4);
    ObjectNode message = body.putArray("output").addObject();
    message.put("type", "message");
    ObjectNode output = AiTranslateEvaluationRunner.JSON.createObjectNode();
    output.set("targets", targets);
    message
        .putArray("content")
        .addObject()
        .put("type", "output_text")
        .put("text", output.toString());
    return AiTranslateEvaluationRunner.WIRE.convertValue(body, ResponsesResponse.class);
  }
}
