package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.openai.OpenAIClient;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesRequest;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesRequest.InputMessage;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesResponse;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Local, database-free evaluation through the production Java candidate-generation boundary. */
public final class AiTranslateEvaluationRunner {
  static final ObjectMapper JSON = new ObjectMapper();
  static final ObjectMapper WIRE = new ObjectMapper();
  private static final Set<String> MODES = Set.of("NONE", "USAGES", "ID_PREFIX", "ASSET");
  private static final String DEFAULT_TYPES = "TARGET_ONLY_NEW,TARGET_ONLY_DOCUMENT_V1";
  private static final AiTranslateGeneration GENERATION = new AiTranslateGeneration(JSON);

  static {
    AiTranslateService.configureObjectMapper(JSON);
    WIRE.setSerializationInclusion(JsonInclude.Include.NON_NULL);
    WIRE.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
  }

  private AiTranslateEvaluationRunner() {}

  @FunctionalInterface
  interface Transport {
    ResponsesResponse call(ResponsesRequest request, Duration timeout) throws Exception;
  }

  public static void main(String[] args) throws Exception {
    if (args.length == 0) {
      throw new IllegalArgumentException(
          "Use plan --cases PATH --out EXTERNAL_PATH --model MODEL --effort EFFORT, "
              + "run --out EXTERNAL_PATH, or summarize --out EXTERNAL_PATH");
    }
    Map<String, String> options = options(args);
    Path root = Path.of(options.getOrDefault("root", ".")).toRealPath();
    Path output = externalPath(root, Path.of(required(options, "out")));
    switch (args[0]) {
      case "plan" -> {
        ObjectNode plan = plan(root, options);
        if (Files.exists(output.resolve("plan.json"))) {
          if (!same(read(output.resolve("plan.json")), plan)) {
            throw new IllegalArgumentException(
                "Plan differs; choose a new external output directory");
          }
        } else {
          save(output.resolve("plan.json"), plan);
        }
        System.out.println("Frozen " + plan.path("jobs").size() + " production Java requests.");
      }
      case "run" -> {
        String key = System.getenv("OPENAI_API_KEY");
        if (key == null || key.isBlank()) {
          throw new IllegalStateException("OPENAI_API_KEY must be set in the environment");
        }
        OpenAIClient client = OpenAIClient.builder().apiKey(key).objectMapper(WIRE).build();
        run(
            output,
            (request, timeout) ->
                client
                    .getResponses(request, timeout)
                    .get(timeout.toMillis() + 5_000, TimeUnit.MILLISECONDS));
        summarize(output);
        System.out.println(
            "Java evaluation finished; inspect external summary.json and report.md.");
      }
      case "summarize" -> {
        summarize(output);
        System.out.println(
            "Recomputed external summary.json and report.md without provider calls.");
      }
      default -> throw new IllegalArgumentException("Unknown command");
    }
  }

  static ObjectNode plan(Path root, Map<String, String> options) throws Exception {
    String model = required(options, "model");
    String effort = required(options, "effort");
    int maxRequests = positive(options, "max-requests", 100, 10_000);
    int timeoutSeconds = positive(options, "timeout-seconds", 120, 600);
    int repetitions = positive(options, "repetitions", 1, 10);
    boolean validation = bool(options, "validate-message-formats", false);
    boolean repair = bool(options, "repair", false);
    if (repair && !validation) {
      throw new IllegalArgumentException("Repair requires --validate-message-formats true");
    }
    List<AiTranslateType> types =
        values(options.getOrDefault("types", DEFAULT_TYPES)).stream()
            .map(AiTranslateEvaluationRunner::generationType)
            .toList();
    List<String> modes = values(options.getOrDefault("modes", "NONE,USAGES,ASSET"));
    if (!MODES.containsAll(modes))
      throw new IllegalArgumentException("Unsupported production mode");
    Set<String> selectedCases = new LinkedHashSet<>(values(options.getOrDefault("case-ids", "")));
    Set<String> selectedLocales = new LinkedHashSet<>(values(options.getOrDefault("locales", "")));
    String screenshots = options.getOrDefault("screenshots", "off");
    List<Boolean> imageModes =
        switch (screenshots) {
          case "off" -> List.of(false);
          case "on" -> List.of(true);
          case "both" -> List.of(false, true);
          default -> throw new IllegalArgumentException("screenshots must be on, off, or both");
        };
    var scenarios = AiTranslateEvaluationFixtures.load(Path.of(required(options, "cases")));
    ObjectNode plan = JSON.createObjectNode();
    plan.put("version", 2);
    plan.put("generator", "Mojito AiTranslateGeneration");
    plan.put("runtimeHash", runtimeHash());
    plan.put("sourceRevision", gitRevision(root));
    plan.put("model", model);
    plan.put("effort", effort);
    plan.put("maxRequests", maxRequests);
    plan.put("timeoutSeconds", timeoutSeconds);
    plan.put("validateMessageFormats", validation);
    plan.put("repair", repair);
    plan.put("explicitOutputTokenCap", false);
    plan.put(
        "limitation",
        "Synthetic fixtures; candidate-only execution; no database extraction or TM import. Lexical"
            + " probes and structural validation are not independent bilingual quality"
            + " assessment.");
    ArrayNode jobs = plan.putArray("jobs");
    ArrayNode skipped = plan.putArray("notApplicable");
    Set<String> seenCases = new LinkedHashSet<>();
    Set<String> seenLocales = new LinkedHashSet<>();
    int trial = 0;
    for (var scenario : scenarios) {
      if (!selectedCases.isEmpty() && !selectedCases.contains(scenario.id())) continue;
      seenCases.add(scenario.id());
      for (String locale : scenario.locales()) {
        if (!selectedLocales.isEmpty() && !selectedLocales.contains(locale)) continue;
        seenLocales.add(locale);
        for (AiTranslateType type : types) {
          for (String mode : modes) {
            for (boolean images : imageModes) {
              var input =
                  AiTranslateEvaluationFixtures.prepare(scenario, locale, mode, images, type);
              if (images && input.screenshotDataUrls().isEmpty()) {
                skipped
                    .addObject()
                    .put("caseId", scenario.id())
                    .put("locale", locale)
                    .put("mode", mode)
                    .put("generationType", type.name())
                    .put("reason", "No fixture screenshot");
                continue;
              }
              var settings =
                  new AiTranslateService.GenerationSettings(
                      locale,
                      model,
                      type,
                      effort,
                      options.getOrDefault("verbosity", "low"),
                      options.getOrDefault("service-tier", "default"),
                      options.getOrDefault("locale-prompt-suffix", ""),
                      options.getOrDefault("request-prompt-suffix", ""));
              var requests =
                  GENERATION.prepare(
                      settings, input.units(), input.documents(), input.screenshotDataUrls());
              for (int repetition = 1; repetition <= repetitions; repetition++) {
                String trialId = "trial-" + (++trial);
                for (var request : requests) {
                  ObjectNode job = jobs.addObject();
                  job.put("id", String.format("job-%05d", jobs.size()));
                  job.put("trialId", trialId);
                  job.put("caseId", scenario.id());
                  job.put("locale", locale);
                  job.put("mode", mode);
                  job.put("generationType", type.name());
                  var userText =
                      (InputMessage.Text) request.request().input().getFirst().content().getFirst();
                  job.put(
                      "requestShape",
                      JSON.readTree(userText.text()).has("document") ? "document" : "text_units");
                  job.put("screenshots", images);
                  job.put("repetition", repetition);
                  job.put("groupId", request.groupId());
                  job.put("sourceCharCount", request.sourceCharCount());
                  JsonNode wire = WIRE.valueToTree(request.request());
                  decodeRequest(wire);
                  job.set("request", wire);
                  job.put("requestHash", hash(wire));
                  job.set(
                      "selected",
                      JSON.valueToTree(
                          request.selected().stream()
                              .map(AiTranslateGeneration.Unit::textUnit)
                              .toList()));
                  job.set("checks", input.checks());
                  job.set("rubric", JSON.valueToTree(input.rubric()));
                  job.set("fixtureHashes", JSON.valueToTree(input.fixtureHashes()));
                  job.set("validation", input.validation());
                }
              }
            }
          }
        }
      }
    }
    if (jobs.isEmpty()
        || (!selectedCases.isEmpty() && !seenCases.equals(selectedCases))
        || (!selectedLocales.isEmpty() && !seenLocales.equals(selectedLocales))) {
      throw new IllegalArgumentException("Unknown or empty case/locale selection");
    }
    if (jobs.size() > maxRequests) {
      throw new IllegalArgumentException(
          "Planned requests exceed --max-requests; reduce the matrix or set an explicit larger"
              + " bound");
    }
    plan.put("planHash", hash(plan));
    return plan;
  }

  static void run(Path output, Transport transport) throws Exception {
    try (FileChannel channel =
            FileChannel.open(
                output.resolve(".run.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        var lock = channel.tryLock()) {
      if (lock == null) throw new IllegalStateException("Another evaluation process owns this run");
      runLocked(output, transport);
    }
  }

  private static void runLocked(Path output, Transport transport) throws Exception {
    ObjectNode plan = checkedPlan(output);
    int used = 0;
    for (JsonNode job : plan.path("jobs")) {
      Path file = resultPath(output, job);
      if (Files.exists(file)) {
        ObjectNode result = (ObjectNode) read(file);
        verifyResult(plan, job, result);
        used += result.path("calls").size();
      }
    }
    int limit = plan.path("maxRequests").asInt();
    if (used > limit)
      throw new IllegalArgumentException("Saved calls exceed the frozen request budget");
    int[] budget = {used, limit};
    for (JsonNode job : plan.path("jobs")) {
      Path file = resultPath(output, job);
      if (Files.exists(file)) continue; // Includes failed/interrupted calls; never silently retry.
      ObjectNode result = JSON.createObjectNode();
      result.put("jobId", job.path("id").asText());
      result.put("planHash", plan.path("planHash").asText());
      result.put("status", "running");
      result.putArray("calls");
      save(file, result);
      try {
        ResponsesRequest request = decodeRequest(job.path("request"));
        List<TextUnitDTO> units = selected(job);
        ResponsesResponse response = call(plan, result, file, request, null, transport, budget);
        AiTranslateType type = generationType(job.path("generationType").asText());
        Object parsed = GENERATION.parse(type, units, response);
        ObjectNode candidates = result.putObject("candidates");
        ObjectNode unitErrors = result.putObject("unitErrors");
        int accepted = 0;
        for (TextUnitDTO unit : units) {
          AiTranslateGeneration.Candidate candidate = null;
          try {
            candidate =
                AiTranslateGeneration.candidate(
                    type,
                    unit,
                    parsed,
                    job.path("locale").asText(),
                    plan.path("validateMessageFormats").asBoolean());
            if (!candidate.accepted()
                && candidate.repairable()
                && plan.path("repair").asBoolean()) {
              ResponsesRequest repairRequest =
                  GENERATION.buildRepairRequest(
                      request, type, unit, candidate.target(), candidate.evaluation());
              ResponsesResponse repaired =
                  call(
                      plan, result, file, repairRequest, unit.getTmTextUnitId(), transport, budget);
              Object repairOutput = GENERATION.parse(type, List.of(unit), repaired);
              candidate =
                  AiTranslateGeneration.candidate(
                      type, unit, repairOutput, job.path("locale").asText(), true);
            }
          } catch (Exception exception) {
            unitErrors.put(
                String.valueOf(unit.getTmTextUnitId()), exception.getClass().getSimpleName());
          }
          if (candidate != null) {
            candidates.set(String.valueOf(unit.getTmTextUnitId()), JSON.valueToTree(candidate));
            if (candidate.accepted()) accepted++;
          }
        }
        result.put(
            "status",
            accepted == units.size() ? "completed" : accepted == 0 ? "rejected" : "partial");
      } catch (Exception exception) {
        result.put("status", "failed");
        // Provider exceptions may contain raw response text. Keep console/log output payload-free.
        result.put("errorType", exception.getClass().getSimpleName());
      }
      save(file, result);
      verifyResult(plan, job, result);
    }
  }

  private static ResponsesResponse call(
      JsonNode plan,
      ObjectNode result,
      Path file,
      ResponsesRequest request,
      Long repairFor,
      Transport transport,
      int[] budget)
      throws Exception {
    if (budget[0] >= budget[1]) throw new IllegalStateException("Frozen request budget exhausted");
    JsonNode wire = WIRE.valueToTree(request);
    ObjectNode call = ((ArrayNode) result.path("calls")).addObject();
    call.set("request", wire);
    call.put("requestHash", hash(wire));
    if (repairFor != null) call.put("repairFor", repairFor);
    call.put("status", "sending");
    call.put("startedAt", Instant.now().toString());
    budget[0]++;
    save(file, result); // An interrupted/unknown paid call is retained before it is sent.
    long start = System.nanoTime();
    try {
      ResponsesResponse response =
          transport.call(request, Duration.ofSeconds(plan.path("timeoutSeconds").asInt()));
      JsonNode raw = WIRE.valueToTree(response);
      call.set("response", raw);
      call.put("responseHash", hash(raw));
      call.put("status", "returned");
      return response;
    } catch (Exception exception) {
      call.put("status", "unknown");
      call.put("errorType", exception.getClass().getSimpleName());
      throw exception;
    } finally {
      call.put("durationMillis", (System.nanoTime() - start) / 1_000_000);
      save(file, result);
    }
  }

  static ObjectNode summarize(Path output) throws Exception {
    ObjectNode plan = checkedPlan(output);
    ObjectNode summary = JSON.createObjectNode();
    summary.put("planHash", plan.path("planHash").asText());
    summary.put(
        "qualityAssessment", "No human or model quality judgment; probes are diagnostics only");
    summary.put("explicitOutputTokenCap", false);
    ArrayNode trials = summary.putArray("trials");
    Map<String, ObjectNode> byTrial = new LinkedHashMap<>();
    Map<String, Map<Long, String>> trialTargets = new LinkedHashMap<>();
    Map<String, JsonNode> validation = new LinkedHashMap<>();
    Map<String, ArrayNode> reviewInputs = new LinkedHashMap<>();
    Map<String, JsonNode> rubrics = new LinkedHashMap<>();
    ArrayNode reviewPackets = JSON.createArrayNode();
    int calls = 0, failures = 0, expected = 0, accepted = 0;
    long inputTokens = 0, outputTokens = 0, milliseconds = 0;
    int callsWithoutUsage = 0;
    for (JsonNode job : plan.path("jobs")) {
      String trialId = job.path("trialId").asText();
      ObjectNode trial =
          byTrial.computeIfAbsent(
              trialId,
              key -> {
                ObjectNode created = trials.addObject();
                for (String field :
                    List.of(
                        "trialId",
                        "caseId",
                        "locale",
                        "generationType",
                        "mode",
                        "requestShape",
                        "screenshots",
                        "repetition")) created.set(field, job.path(field));
                created.putArray("units");
                return created;
              });
      trial.put("plannedRequests", trial.path("plannedRequests").asInt() + 1);
      validation.put(trialId, job.path("validation"));
      reviewInputs
          .computeIfAbsent(trialId, ignored -> JSON.createArrayNode())
          .add(job.path("request").path("input"));
      rubrics.put(trialId, job.path("rubric"));
      Map<Long, String> targets =
          trialTargets.computeIfAbsent(trialId, ignored -> new LinkedHashMap<>());
      ObjectNode result = null;
      if (Files.exists(resultPath(output, job))) {
        result = (ObjectNode) read(resultPath(output, job));
        verifyResult(plan, job, result);
        for (JsonNode call : result.path("calls")) {
          calls++;
          trial.put(
              "actualCallsIncludingRepair", trial.path("actualCallsIncludingRepair").asInt() + 1);
          milliseconds += call.path("durationMillis").asLong();
          trial.put(
              "sumRequestDurationMillis",
              trial.path("sumRequestDurationMillis").asLong()
                  + call.path("durationMillis").asLong());
          JsonNode usage = call.path("response").path("usage");
          if (!usage.hasNonNull("input_tokens") || !usage.hasNonNull("output_tokens")) {
            callsWithoutUsage++;
            trial.put("callsWithoutUsage", trial.path("callsWithoutUsage").asInt() + 1);
          }
          inputTokens += usage.path("input_tokens").asLong();
          outputTokens += usage.path("output_tokens").asLong();
          trial.put(
              "reportedInputTokens",
              trial.path("reportedInputTokens").asLong() + usage.path("input_tokens").asLong());
          trial.put(
              "reportedOutputTokens",
              trial.path("reportedOutputTokens").asLong() + usage.path("output_tokens").asLong());
        }
      }
      boolean complete =
          result != null
              && Set.of("completed", "rejected", "partial")
                  .contains(result.path("status").asText());
      if (result == null || !"completed".equals(result.path("status").asText())) failures++;
      for (TextUnitDTO selected : selected(job)) {
        expected++;
        ObjectNode unit = ((ArrayNode) trial.path("units")).addObject();
        unit.put("id", selected.getTmTextUnitId());
        unit.put("source", selected.getSource());
        JsonNode candidate =
            complete
                ? result.path("candidates").path(String.valueOf(selected.getTmTextUnitId()))
                : JSON.nullNode();
        boolean valid = false;
        if (!candidate.isNull() && !candidate.isMissingNode()) {
          var recomputed = candidate(job, plan, result, selected);
          valid = recomputed.accepted();
        }
        unit.put("accepted", valid);
        unit.put("executionStatus", result == null ? "missing" : result.path("status").asText());
        if (valid) {
          accepted++;
          String target = candidate.path("target").asText();
          targets.put(selected.getTmTextUnitId(), target);
          unit.put("target", target);
          unit.set(
              "probes",
              probes(job.path("checks").path(String.valueOf(selected.getTmTextUnitId())), target));
        }
      }
    }
    for (var entry : byTrial.entrySet()) {
      ObjectNode trial = entry.getValue();
      Map<Long, String> targets = trialTargets.get(entry.getKey());
      boolean applicable = "mdx".equals(validation.get(entry.getKey()).path("format").asText());
      trial.put("documentValidationApplicable", applicable);
      List<String> errors =
          !applicable
              ? List.of()
              : targets.size() == trial.path("units").size()
                  ? AiTranslateEvaluationFixtures.validateTargets(
                      validation.get(entry.getKey()), targets)
                  : List.of("Missing or rejected selected candidates");
      trial.set("documentValidationErrors", JSON.valueToTree(errors));
      ObjectNode packet = reviewPackets.addObject();
      packet.put("trialId", entry.getKey());
      for (String field :
          List.of(
              "caseId",
              "locale",
              "generationType",
              "mode",
              "requestShape",
              "screenshots",
              "repetition")) packet.set(field, trial.path(field));
      packet.set("units", trial.path("units"));
      packet.set("rubric", rubrics.get(entry.getKey()));
      packet.set("generationInputs", reviewInputs.get(entry.getKey()));
      packet.put(
          "warning",
          "Unblinded diagnostic candidate report; independent linguistic assessment remains"
              + " required");
    }
    summary.put("plannedRequests", plan.path("jobs").size());
    summary.put("actualCallsIncludingRepair", calls);
    summary.put("failedOrMissingRequests", failures);
    summary.put("expectedSelectedOutputs", expected);
    summary.put("acceptedSelectedOutputs", accepted);
    summary.put("reportedInputTokens", inputTokens);
    summary.put("reportedOutputTokens", outputTokens);
    summary.put("callsWithoutUsage", callsWithoutUsage);
    summary.put("sumRequestDurationMillis", milliseconds);
    save(output.resolve("summary.json"), summary);
    save(output.resolve("candidates-for-review.json"), reviewPackets);
    StringBuilder report =
        new StringBuilder("# Java production-path translation evaluation\n\n")
            .append(
                "Candidate-only run. No database extraction or translation import. Probe passes are"
                    + " not a quality score.\n\n")
            .append(
                "| Planned requests | Actual calls including repairs | Failed/missing requests |"
                    + " Accepted outputs / expected |\n")
            .append("| ---: | ---: | ---: | ---: |\n| ")
            .append(plan.path("jobs").size())
            .append(" | ")
            .append(calls)
            .append(" | ")
            .append(failures)
            .append(" | ")
            .append(accepted)
            .append(" / ")
            .append(expected)
            .append(" |\n\n")
            .append("Reported input/output tokens: ")
            .append(inputTokens)
            .append(" / ")
            .append(outputTokens)
            .append(". Calls without usage: ")
            .append(callsWithoutUsage)
            .append(
                ". No explicit output-token cap; summed request duration is not end-to-end"
                    + " latency.\n\n")
            .append(
                "| Case | Locale | Generation type | Context | Request shape | Screenshot | Calls |"
                    + " Input / output tokens | Accepted / expected | Document validation |\n"
                    + "| --- | --- | --- | --- | --- | --- | ---: | ---: | ---: | --- |\n");
    for (JsonNode trial : trials) {
      int valid = 0;
      for (JsonNode unit : trial.path("units")) if (unit.path("accepted").asBoolean()) valid++;
      report
          .append("| ")
          .append(markdown(trial.path("caseId").asText()))
          .append(" | ")
          .append(markdown(trial.path("locale").asText()))
          .append(" | ")
          .append(trial.path("generationType").asText())
          .append(" | ")
          .append(trial.path("mode").asText())
          .append(" | ")
          .append(trial.path("requestShape").asText())
          .append(" | ")
          .append(trial.path("screenshots").asBoolean())
          .append(" | ")
          .append(trial.path("actualCallsIncludingRepair").asInt())
          .append(" | ")
          .append(trial.path("reportedInputTokens").asLong())
          .append(" / ")
          .append(trial.path("reportedOutputTokens").asLong())
          .append(" | ")
          .append(valid)
          .append(" / ")
          .append(trial.path("units").size())
          .append(" | ")
          .append(
              !trial.path("documentValidationApplicable").asBoolean()
                  ? "not applicable"
                  : trial.path("documentValidationErrors").isEmpty()
                      ? "passed"
                      : "failed/unavailable")
          .append(" |\n");
    }
    appendCandidateComparison(report, trials);
    Files.writeString(output.resolve("report.md"), report, StandardCharsets.UTF_8);
    return summary;
  }

  private static void appendCandidateComparison(StringBuilder report, ArrayNode trials) {
    record SelectedUnit(
        String caseId,
        String locale,
        String mode,
        boolean screenshots,
        int repetition,
        long id,
        String source) {}
    Map<SelectedUnit, Map<String, String>> targets = new LinkedHashMap<>();
    Set<String> types = new LinkedHashSet<>();
    for (JsonNode trial : trials) {
      String type = trial.path("generationType").asText();
      types.add(type);
      for (JsonNode unit : trial.path("units")) {
        var key =
            new SelectedUnit(
                trial.path("caseId").asText(),
                trial.path("locale").asText(),
                trial.path("mode").asText(),
                trial.path("screenshots").asBoolean(),
                trial.path("repetition").asInt(),
                unit.path("id").asLong(),
                unit.path("source").asText());
        targets
            .computeIfAbsent(key, ignored -> new LinkedHashMap<>())
            .put(
                type,
                unit.has("target")
                    ? unit.path("target").asText()
                    : "[" + unit.path("executionStatus").asText() + "]");
      }
    }
    report.append(
        "\n"
            + "## Selected translations\n\n"
            + "| Case | Locale | Context | Screenshot | Repetition | Unit | Source |");
    for (String type : types) report.append(" ").append(type).append(" |");
    report.append("\n| --- | --- | --- | --- | ---: | ---: | --- |");
    for (String type : types) report.append(" --- |");
    report.append("\n");
    targets.forEach(
        (unit, byType) -> {
          report
              .append("| ")
              .append(markdown(unit.caseId()))
              .append(" | ")
              .append(markdown(unit.locale()))
              .append(" | ")
              .append(unit.mode())
              .append(" | ")
              .append(unit.screenshots())
              .append(" | ")
              .append(unit.repetition())
              .append(" | ")
              .append(unit.id())
              .append(" | ")
              .append(markdown(unit.source()))
              .append(" |");
          for (String type : types)
            report.append(" ").append(markdown(byType.getOrDefault(type, "—"))).append(" |");
          report.append("\n");
        });
  }

  private static ArrayNode probes(JsonNode checks, String target) {
    ArrayNode result = JSON.createArrayNode();
    if (checks.isMissingNode()) return result;
    for (JsonNode check : checks) {
      String kind = check.path("kind").asText();
      String value = check.path("value").asText();
      boolean passed =
          switch (kind) {
            case "contains" ->
                target
                    .toLowerCase(java.util.Locale.ROOT)
                    .contains(value.toLowerCase(java.util.Locale.ROOT));
            case "not_contains" ->
                !target
                    .toLowerCase(java.util.Locale.ROOT)
                    .contains(value.toLowerCase(java.util.Locale.ROOT));
            case "regex" ->
                Pattern.compile(value, Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS)
                    .matcher(target)
                    .find();
            case "not_regex" ->
                !Pattern.compile(value, Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS)
                    .matcher(target)
                    .find();
            default -> throw new IllegalArgumentException("Unsupported diagnostic probe");
          };
      result
          .addObject()
          .put("kind", kind)
          .put("passed", passed)
          .put("reason", check.path("reason").asText());
    }
    return result;
  }

  private static AiTranslateGeneration.Candidate candidate(
      JsonNode job, JsonNode plan, JsonNode result, TextUnitDTO unit) {
    AiTranslateType type = generationType(job.path("generationType").asText());
    JsonNode original = result.path("calls").get(0);
    ResponsesResponse response =
        WIRE.convertValue(original.path("response"), ResponsesResponse.class);
    Object parsed = GENERATION.parse(type, selected(job), response);
    var candidate =
        AiTranslateGeneration.candidate(
            type,
            unit,
            parsed,
            job.path("locale").asText(),
            plan.path("validateMessageFormats").asBoolean());
    for (JsonNode call : result.path("calls")) {
      if (call.has("repairFor") && call.path("repairFor").asLong() == unit.getTmTextUnitId()) {
        ResponsesRequest expected =
            GENERATION.buildRepairRequest(
                decodeRequest(job.path("request")),
                type,
                unit,
                candidate.target(),
                candidate.evaluation());
        if (!candidate.repairable()
            || !plan.path("repair").asBoolean()
            || !same(WIRE.valueToTree(expected), call.path("request"))) {
          throw new IllegalArgumentException("Saved repair does not match its original candidate");
        }
        if (!call.has("response")) return candidate;
        try {
          Object repaired =
              GENERATION.parse(
                  type,
                  List.of(unit),
                  WIRE.convertValue(call.path("response"), ResponsesResponse.class));
          candidate =
              AiTranslateGeneration.candidate(
                  type, unit, repaired, job.path("locale").asText(), true);
        } catch (RuntimeException failure) {
          if (!result.path("unitErrors").has(String.valueOf(unit.getTmTextUnitId()))) throw failure;
          return candidate;
        }
      }
    }
    return candidate;
  }

  private static void verifyResult(JsonNode plan, JsonNode job, JsonNode result) {
    if (!plan.path("planHash").equals(result.path("planHash"))
        || !job.path("id").equals(result.path("jobId"))) {
      throw new IllegalArgumentException("Saved result belongs to another plan or job");
    }
    AiTranslateType type = generationType(job.path("generationType").asText());
    Set<Long> repaired = new LinkedHashSet<>();
    Map<Long, TextUnitDTO> selectedById = new LinkedHashMap<>();
    for (TextUnitDTO unit : selected(job)) selectedById.put(unit.getTmTextUnitId(), unit);
    int index = 0;
    for (JsonNode call : result.path("calls")) {
      if (!hash(call.path("request")).equals(call.path("requestHash").asText()))
        throw new IllegalArgumentException("Saved request hash mismatch");
      decodeRequest(call.path("request"));
      if (index++ == 0) {
        if (call.has("repairFor") || !same(call.path("request"), job.path("request")))
          throw new IllegalArgumentException("Saved original request changed");
      } else {
        long repairedId = call.path("repairFor").asLong();
        if (!call.has("repairFor")
            || !repaired.add(repairedId)
            || !selectedById.containsKey(repairedId)
            || !plan.path("repair").asBoolean()) {
          throw new IllegalArgumentException(
              "At most one authorized repair per selected candidate is allowed");
        }
        TextUnitDTO unit = selectedById.get(repairedId);
        Object originalOutput =
            GENERATION.parse(
                type,
                selected(job),
                WIRE.convertValue(
                    result.path("calls").get(0).path("response"), ResponsesResponse.class));
        var originalCandidate =
            AiTranslateGeneration.candidate(
                type,
                unit,
                originalOutput,
                job.path("locale").asText(),
                plan.path("validateMessageFormats").asBoolean());
        ResponsesRequest expectedRepair =
            GENERATION.buildRepairRequest(
                decodeRequest(job.path("request")),
                type,
                unit,
                originalCandidate.target(),
                originalCandidate.evaluation());
        if (!originalCandidate.repairable()
            || !same(WIRE.valueToTree(expectedRepair), call.path("request"))) {
          throw new IllegalArgumentException(
              "Saved repair differs from the original candidate and frozen request");
        }
      }
      if (call.has("response")
          && !hash(call.path("response")).equals(call.path("responseHash").asText()))
        throw new IllegalArgumentException("Saved response hash mismatch");
    }
    if (Set.of("completed", "rejected", "partial").contains(result.path("status").asText())) {
      ObjectNode expected = JSON.createObjectNode();
      for (TextUnitDTO unit : selected(job)) {
        try {
          expected.set(
              String.valueOf(unit.getTmTextUnitId()),
              JSON.valueToTree(candidate(job, plan, result, unit)));
        } catch (RuntimeException failure) {
          if (!result.path("unitErrors").has(String.valueOf(unit.getTmTextUnitId()))) throw failure;
        }
      }
      if (!same(expected, result.path("candidates")))
        throw new IllegalArgumentException("Saved candidates differ from provider responses");
    }
  }

  static ResponsesRequest decodeRequest(JsonNode node) {
    List<InputMessage> inputs = new ArrayList<>();
    for (JsonNode message : node.path("input")) {
      List<InputMessage.Content> content = new ArrayList<>();
      for (JsonNode item : message.path("content")) {
        switch (item.path("type").asText()) {
          case "input_text" -> content.add(new InputMessage.Text(item.path("text").asText()));
          case "input_image" -> {
            if (item.has("image_url"))
              content.add(new InputMessage.ImageUrl(item.path("image_url").asText()));
            else if (item.has("file_id"))
              content.add(new InputMessage.ImageFileId(item.path("file_id").asText()));
            else throw new IllegalArgumentException("Missing image reference");
          }
          default -> throw new IllegalArgumentException("Unsupported production request content");
        }
      }
      inputs.add(new InputMessage(message.path("role").asText(), content));
    }
    ResponsesRequest result =
        new ResponsesRequest(
            node.path("model").asText(),
            nullable(node, "instructions"),
            inputs,
            node.hasNonNull("reasoning")
                ? WIRE.convertValue(node.path("reasoning"), ResponsesRequest.Reasoning.class)
                : null,
            node.hasNonNull("text")
                ? WIRE.convertValue(node.path("text"), ResponsesRequest.TextContainer.class)
                : null,
            node.hasNonNull("metadata")
                ? WIRE.convertValue(
                    node.path("metadata"),
                    new com.fasterxml.jackson.core.type.TypeReference<Map<String, String>>() {})
                : null,
            nullable(node, "service_tier"));
    if (!same(WIRE.valueToTree(result), node))
      throw new IllegalArgumentException(
          "Frozen request cannot round-trip through the production client");
    return result;
  }

  private static String nullable(JsonNode node, String field) {
    return node.hasNonNull(field) ? node.path(field).asText() : null;
  }

  private static List<TextUnitDTO> selected(JsonNode job) {
    return Arrays.asList(JSON.convertValue(job.path("selected"), TextUnitDTO[].class));
  }

  static ObjectNode checkedPlan(Path output) throws Exception {
    ObjectNode plan = (ObjectNode) read(output.resolve("plan.json"));
    ObjectNode unhashed = plan.deepCopy();
    String expected = unhashed.remove("planHash").asText();
    if (!hash(unhashed).equals(expected))
      throw new IllegalArgumentException("Frozen plan hash mismatch");
    if (!runtimeHash().equals(plan.path("runtimeHash").asText()))
      throw new IllegalArgumentException("Java runtime changed; freeze a new plan");
    if (plan.path("version").asInt() != 2
        || plan.path("maxRequests").asInt() < plan.path("jobs").size()
        || plan.path("timeoutSeconds").asInt() <= 0)
      throw new IllegalArgumentException("Invalid frozen execution limits");
    Set<String> ids = new LinkedHashSet<>();
    for (JsonNode job : plan.path("jobs")) {
      generationType(job.path("generationType").asText());
      String id = job.path("id").asText();
      if (!id.matches("job-[0-9]{5}") || !ids.add(id))
        throw new IllegalArgumentException("Invalid frozen job identity");
      if (!hash(job.path("request")).equals(job.path("requestHash").asText()))
        throw new IllegalArgumentException("Frozen request hash mismatch");
      decodeRequest(job.path("request"));
    }
    return plan;
  }

  static Path externalPath(Path root, Path proposed) throws IOException {
    Path actualRoot = root.toRealPath();
    Path absolute = proposed.toAbsolutePath().normalize();
    Path existing = absolute;
    while (!Files.exists(existing)) existing = existing.getParent();
    Path resolved = existing.toRealPath().resolve(existing.relativize(absolute)).normalize();
    if (resolved.startsWith(actualRoot))
      throw new IllegalArgumentException(
          "Evaluation output must be outside the source checkout, including symlink aliases");
    Files.createDirectories(resolved);
    return resolved.toRealPath();
  }

  private static Path resultPath(Path output, JsonNode job) {
    return output.resolve("results").resolve(job.path("id").asText() + ".json");
  }

  static JsonNode read(Path path) throws IOException {
    return JSON.readTree(Files.readString(path, StandardCharsets.UTF_8));
  }

  static void save(Path path, JsonNode value) throws IOException {
    Files.createDirectories(path.getParent());
    Path temporary = Files.createTempFile(path.getParent(), ".eval-", ".tmp");
    try {
      Files.writeString(
          temporary,
          JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value) + "\n",
          StandardCharsets.UTF_8);
      try {
        Files.move(
            temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException exception) {
        Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
      }
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  private static boolean same(JsonNode first, JsonNode second) {
    return hash(first).equals(hash(second));
  }

  static String hash(JsonNode value) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(canonical(value).getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  private static String canonical(JsonNode node) {
    if (node.isObject()) {
      Map<String, JsonNode> fields = new TreeMap<>();
      node.fields().forEachRemaining(entry -> fields.put(entry.getKey(), entry.getValue()));
      return "{"
          + fields.entrySet().stream()
              .map(
                  entry ->
                      JSON.writeValueAsStringUnchecked(entry.getKey())
                          + ":"
                          + canonical(entry.getValue()))
              .collect(java.util.stream.Collectors.joining(","))
          + "}";
    }
    if (node.isArray()) {
      List<String> children = new ArrayList<>();
      node.forEach(child -> children.add(canonical(child)));
      return "[" + String.join(",", children) + "]";
    }
    return node.toString();
  }

  private static String runtimeHash() {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      for (Class<?> type :
          List.of(
              AiTranslateEvaluationRunner.class,
              AiTranslateEvaluationFixtures.class,
              AiTranslateGeneration.class,
              AiTranslateService.class,
              AiTranslateDocumentRequest.class,
              AiTranslateType.class,
              AiTranslateCandidateValidation.class,
              AiTranslateTargetAutoFix.class,
              AiTranslateDocumentContextProvider.class,
              AiTranslateRelatedStringsProvider.class,
              OpenAIClient.class,
              com.box.l10n.mojito.json.ObjectMapper.class,
              com.box.l10n.mojito.service.tm.search.MessageFormatDetector.class,
              com.box.l10n.mojito.translationintegrity.messageformat
                  .IcuTranslationIntegrityEvaluator.class,
              com.box.l10n.mojito.translationintegrity.messageformat
                  .Mf2TranslationIntegrityEvaluator.class,
              com.box.l10n.mojito.fileformat.MdxDocument.class,
              com.box.l10n.mojito.fileformat.LocalizationFileConverters.class)) {
        var resource = type.getResource(type.getSimpleName() + ".class");
        if (resource == null || !"file".equals(resource.getProtocol()))
          throw new IllegalStateException("Run evaluation from compiled local classes");
        Path directory = Path.of(resource.toURI()).getParent();
        try (var siblings = Files.list(directory)) {
          for (Path file :
              siblings
                  .filter(
                      file ->
                          file.getFileName().toString().equals(type.getSimpleName() + ".class")
                              || (file.getFileName()
                                      .toString()
                                      .startsWith(type.getSimpleName() + "$")
                                  && file.toString().endsWith(".class")))
                  .sorted()
                  .toList()) {
            digest.update(file.getFileName().toString().getBytes(StandardCharsets.UTF_8));
            digest.update(Files.readAllBytes(file));
          }
        }
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (Exception exception) {
      throw new IllegalStateException(
          "Could not fingerprint the Java evaluation runtime", exception);
    }
  }

  private static String gitRevision(Path root) throws Exception {
    Process process =
        new ProcessBuilder("git", "rev-parse", "HEAD").directory(root.toFile()).start();
    String revision =
        new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    if (process.waitFor() != 0) throw new IllegalStateException("Could not record source revision");
    return revision;
  }

  private static Map<String, String> options(String[] args) {
    Map<String, String> result = new LinkedHashMap<>();
    Set<String> allowed =
        Set.of(
            "root",
            "out",
            "cases",
            "model",
            "effort",
            "modes",
            "types",
            "case-ids",
            "locales",
            "screenshots",
            "repetitions",
            "max-requests",
            "timeout-seconds",
            "validate-message-formats",
            "repair",
            "verbosity",
            "service-tier",
            "locale-prompt-suffix",
            "request-prompt-suffix");
    for (int i = 1; i < args.length; i += 2) {
      if (!args[i].startsWith("--") || i + 1 >= args.length)
        throw new IllegalArgumentException("Options require --name value pairs");
      String name = args[i].substring(2);
      if (!allowed.contains(name) || result.putIfAbsent(name, args[i + 1]) != null)
        throw new IllegalArgumentException("Unknown or duplicate option: " + name);
    }
    return result;
  }

  private static AiTranslateType generationType(String value) {
    return switch (value) {
      case "TARGET_ONLY_NEW" -> AiTranslateType.TARGET_ONLY_NEW;
      case "TARGET_ONLY_DOCUMENT_V1" -> AiTranslateType.TARGET_ONLY_DOCUMENT_V1;
      default -> throw new IllegalArgumentException("Unsupported generation type: " + value);
    };
  }

  private static String required(Map<String, String> options, String key) {
    String value = options.get(key);
    if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing --" + key);
    return value;
  }

  private static List<String> values(String csv) {
    if (csv.isBlank()) return List.of();
    List<String> result = Arrays.stream(csv.split(",", -1)).map(String::trim).toList();
    if (result.contains("") || new LinkedHashSet<>(result).size() != result.size())
      throw new IllegalArgumentException("Empty or duplicate selection");
    return result;
  }

  private static int positive(
      Map<String, String> options, String key, int defaultValue, int maximum) {
    int value = Integer.parseInt(options.getOrDefault(key, Integer.toString(defaultValue)));
    if (value < 1 || value > maximum) throw new IllegalArgumentException("Invalid --" + key);
    return value;
  }

  private static boolean bool(Map<String, String> options, String key, boolean fallback) {
    String value = options.getOrDefault(key, Boolean.toString(fallback));
    if (!Set.of("true", "false").contains(value))
      throw new IllegalArgumentException("Invalid --" + key);
    return Boolean.parseBoolean(value);
  }

  private static String markdown(String value) {
    return value.replace("|", "\\|").replace("\n", " ").replace("\r", " ");
  }
}
