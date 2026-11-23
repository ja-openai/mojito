package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesRequest;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesResponse;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateSourcePromptRuleService.MatchedPromptSuffixes;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionInput;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput.TextUnit;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.translationintegrity.TranslationIntegrityDiagnostic;
import com.box.l10n.mojito.translationintegrity.TranslationIntegrityEvaluation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Shared online translation generation stages, independent of task storage and TM import.
 *
 * <p>Callers load or freeze source, glossary, prompt-rule, document and image inputs before
 * planning. This class never mutates source DTOs, calls a database, or imports candidates.
 * Production and evaluation use the same request construction, response gates, target fixes and
 * repair requests.
 */
public final class AiTranslateGeneration {
  private final ObjectMapper objectMapper;

  public AiTranslateGeneration(ObjectMapper objectMapper) {
    this.objectMapper = Objects.requireNonNull(objectMapper);
  }

  public record Settings(
      String locale,
      String model,
      AiTranslateType type,
      String reasoningEffort,
      String textVerbosity,
      String serviceTier,
      String localePromptSuffix,
      String requestPromptSuffix) {}

  public record Unit(
      TextUnitDTO textUnit, TextUnit input, MatchedPromptSuffixes sourcePromptSuffixes) {
    public Unit {
      Objects.requireNonNull(textUnit);
      Objects.requireNonNull(input);
      if (!Objects.equals(textUnit.getTmTextUnitId(), input.tmTextUnitId())
          || !Objects.equals(textUnit.getSource(), input.source())) {
        throw new IllegalArgumentException("Generation input must match its source text unit");
      }
      if (sourcePromptSuffixes == null) {
        sourcePromptSuffixes = new MatchedPromptSuffixes(List.of(), List.of(), null);
      }
    }
  }

  public record Request(
      ResponsesRequest request,
      List<Unit> selected,
      String groupId,
      String screenshotUUID,
      int sourceCharCount) {
    public Request {
      selected = List.copyOf(selected);
    }
  }

  public record Candidate(
      long tmTextUnitId, String target, String comment, TranslationIntegrityEvaluation evaluation) {
    public boolean accepted() {
      return !AiTranslateCandidateValidation.rejected(evaluation);
    }

    public boolean repairable() {
      return AiTranslateCandidateValidation.repairable(evaluation);
    }
  }

  private record PromptBucket(
      List<Long> ruleIds,
      List<String> ruleNames,
      String suffix,
      String pluralSuffix,
      Long singleTextUnitId) {}

  private record Input(Object input, List<Unit> selected) {}

  /**
   * Plan all requests before invoking a provider, retaining production grouping and size limits.
   */
  public List<Request> prepare(
      Settings settings,
      List<Unit> selected,
      Map<Long, AiTranslateDocumentContextProvider.Snapshot> documents,
      Map<String, String> screenshotDataUrls) {
    Objects.requireNonNull(settings);
    Objects.requireNonNull(settings.type());
    Map<Long, Unit> byId =
        selected.stream()
            .collect(Collectors.toMap(unit -> unit.input().tmTextUnitId(), Function.identity()));
    List<Request> requests = new ArrayList<>();
    for (var group :
        groupTextUnitsForTranslation(selected.stream().map(Unit::textUnit).toList(), documents)
            .entrySet()) {
      String screenshotUUID =
          AiTranslateScreenshotService.extractScreenshotUUID(
              group.getValue().getFirst().getComment());
      Map<PromptBucket, List<Unit>> buckets = new LinkedHashMap<>();
      for (TextUnitDTO dto : group.getValue()) {
        Unit unit = byId.get(dto.getTmTextUnitId());
        MatchedPromptSuffixes matched = unit.sourcePromptSuffixes();
        PromptBucket bucket =
            new PromptBucket(
                matched.ruleIds(),
                matched.ruleNames(),
                matched.promptSuffix(),
                AiTranslatePluralPrompt.getPromptSuffix(dto, settings.locale()),
                settings.type().supportsMultipleTextUnits() ? null : dto.getTmTextUnitId());
        buckets.computeIfAbsent(bucket, ignored -> new ArrayList<>()).add(unit);
      }
      for (var bucket : buckets.entrySet()) {
        for (Input input : prepareInputs(settings, bucket.getValue(), documents)) {
          String prompt =
              appendPromptSuffix(
                  settings.type().getPrompt(),
                  AiTranslateLocalePromptSuffixService.combinePromptSuffixes(
                      settings.localePromptSuffix(),
                      bucket.getKey().suffix(),
                      bucket.getKey().pluralSuffix(),
                      settings.requestPromptSuffix()));
          ResponsesRequest.Builder builder =
              ResponsesRequest.builder()
                  .model(settings.model())
                  .instructions(prompt)
                  .reasoningEffort(settings.reasoningEffort())
                  .serviceTier(settings.serviceTier())
                  .textVerbosity(settings.textVerbosity())
                  .addUserText(objectMapper.writeValueAsStringUnchecked(input.input()))
                  .addJsonSchema(settings.type().getOutputJsonSchemaClass());
          if (screenshotUUID != null && screenshotDataUrls.get(screenshotUUID) != null) {
            builder.addUserImageUrl(screenshotDataUrls.get(screenshotUUID));
          }
          int sourceChars =
              input.selected().stream()
                  .map(Unit::textUnit)
                  .map(TextUnitDTO::getSource)
                  .filter(Objects::nonNull)
                  .mapToInt(String::length)
                  .sum();
          requests.add(
              new Request(
                  builder.build(), input.selected(), group.getKey(), screenshotUUID, sourceChars));
        }
      }
    }
    return List.copyOf(requests);
  }

  private List<Input> prepareInputs(
      Settings settings,
      List<Unit> selected,
      Map<Long, AiTranslateDocumentContextProvider.Snapshot> documents) {
    var document = documents.get(selected.getFirst().input().tmTextUnitId());
    if (document != null) {
      if (!settings.type().supportsMultipleTextUnits()) {
        throw new IllegalArgumentException("Document context requires a multi-unit output type");
      }
      Map<Long, Unit> byId =
          selected.stream()
              .collect(Collectors.toMap(unit -> unit.input().tmTextUnitId(), Function.identity()));
      return new AiTranslateDocumentRequest(objectMapper)
          .build(settings.locale(), document, selected.stream().map(Unit::input).toList()).stream()
              .map(
                  input ->
                      new Input(
                          input, input.selectedTextUnitIds().stream().map(byId::get).toList()))
              .toList();
    }
    var input =
        new CompletionMultiTextUnitInput(
            settings.locale(), selected.stream().map(Unit::input).toList());
    return List.of(
        new Input(
            settings.type().supportsMultipleTextUnits() ? input : CompletionInput.from(input),
            selected));
  }

  static Map<String, List<TextUnitDTO>> groupTextUnitsByScreenshot(List<TextUnitDTO> selected) {
    Map<String, List<TextUnitDTO>> groups = new LinkedHashMap<>();
    for (TextUnitDTO unit : selected) {
      String screenshot = AiTranslateScreenshotService.extractScreenshotUUID(unit.getComment());
      String key =
          screenshot != null
              ? screenshot
              : unit.getTmTextUnitVariantId() == null
                  ? unit.getTmTextUnitId().toString()
                  : unit.getTmTextUnitVariantId().toString();
      groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(unit);
    }
    return groups;
  }

  static Map<String, List<TextUnitDTO>> groupTextUnitsForTranslation(
      List<TextUnitDTO> selected,
      Map<Long, AiTranslateDocumentContextProvider.Snapshot> documents) {
    Map<String, List<TextUnitDTO>> groups = new LinkedHashMap<>();
    for (var screenshotGroup : groupTextUnitsByScreenshot(selected).entrySet()) {
      for (TextUnitDTO unit : screenshotGroup.getValue()) {
        String screenshot = AiTranslateScreenshotService.extractScreenshotUUID(unit.getComment());
        var document = documents.get(unit.getTmTextUnitId());
        String key =
            document == null
                ? "screenshot:" + screenshotGroup.getKey()
                : "document:"
                    + document.assetId()
                    + ":"
                    + document.branchId()
                    + ":"
                    + document.assetExtractionId()
                    + ":"
                    + document.sourceRevision()
                    + ":"
                    + document.complete()
                    + ":"
                    + screenshot;
        groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(unit);
      }
    }
    return groups;
  }

  public Object parse(
      AiTranslateType type, List<TextUnitDTO> selected, ResponsesResponse response) {
    validateResponseCompleted(response);
    Object output =
        objectMapper.readValueUnchecked(response.outputText(), type.getOutputJsonSchemaClass());
    validateCompletionOutput(type, selected, output);
    return output;
  }

  public static void validateResponseCompleted(ResponsesResponse response) {
    if (!"completed".equals(response.status())
        || response.error() != null
        || response.incompleteDetails() != null) {
      throw new IllegalArgumentException("AI translation response did not complete successfully");
    }
  }

  public static void validateCompletionOutput(
      AiTranslateType type, List<TextUnitDTO> selected, Object output) {
    type.validateCompletionOutput(
        selected.stream().map(TextUnitDTO::getTmTextUnitId).toList(), output);
    for (TextUnitDTO unit : selected) {
      if (output instanceof AiTranslateType.CompletionOutput reviewed
          && !Objects.equals(unit.getSource(), reviewed.source())) {
        throw new IllegalArgumentException(
            "Translation output does not match the requested source");
      }
      requireTarget(unit, type.getTargetWithMetadata(unit.getTmTextUnitId(), output));
    }
  }

  public static Candidate candidate(
      AiTranslateType type,
      TextUnitDTO unit,
      Object output,
      String locale,
      boolean messageFormatValidationEnabled) {
    var metadata = type.getTargetWithMetadata(unit.getTmTextUnitId(), output);
    String target = requireTarget(unit, metadata);
    return new Candidate(
        unit.getTmTextUnitId(),
        target,
        metadata.targetComment(),
        evaluateMessageFormat(unit, target, locale, messageFormatValidationEnabled));
  }

  private static String requireTarget(
      TextUnitDTO unit, AiTranslateType.TargetWithMetadata metadata) {
    if (metadata == null)
      throw new IllegalArgumentException(
          "Missing target for tmTextUnitId: " + unit.getTmTextUnitId());
    String target = AiTranslateTargetAutoFix.fixTarget(unit.getSource(), metadata.target());
    if (target == null || (isBlankTranslation(target) && !isBlankTranslation(unit.getSource()))) {
      throw new IllegalArgumentException(
          "AI translation returned an empty target for tmTextUnitId: " + unit.getTmTextUnitId());
    }
    return target;
  }

  static TranslationIntegrityEvaluation evaluateMessageFormat(
      TextUnitDTO unit, String target, String locale, boolean enabled) {
    return enabled
        ? AiTranslateCandidateValidation.evaluate(unit, target, locale)
        : TranslationIntegrityEvaluation.pass();
  }

  static boolean isBlankTranslation(String value) {
    return value == null
        || value.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c));
  }

  public ResponsesRequest buildRepairRequest(
      ResponsesRequest original,
      AiTranslateType type,
      TextUnitDTO unit,
      String target,
      TranslationIntegrityEvaluation evaluation) {
    List<ResponsesRequest.InputMessage> inputs = new ArrayList<>(original.input());
    if (type.supportsMultipleTextUnits()) {
      String originalJson =
          ((ResponsesRequest.InputMessage.Text) inputs.getFirst().content().getFirst()).text();
      Object repairInput;
      if (objectMapper
          .readValueUnchecked(originalJson, com.fasterxml.jackson.databind.JsonNode.class)
          .has("document")) {
        var input =
            objectMapper.readValueUnchecked(originalJson, AiTranslateDocumentRequest.Input.class);
        if (!input.selectedTextUnitIds().contains(unit.getTmTextUnitId())) {
          throw new IllegalArgumentException("Repair requires an originally selected text unit");
        }
        repairInput =
            new AiTranslateDocumentRequest.Input(
                input.locale(), List.of(unit.getTmTextUnitId()), input.document());
      } else {
        var input =
            objectMapper.readValueUnchecked(originalJson, CompletionMultiTextUnitInput.class);
        List<TextUnit> selected =
            input.textUnitsToTranslate().stream()
                .filter(t -> t.tmTextUnitId().equals(unit.getTmTextUnitId()))
                .toList();
        if (selected.size() != 1)
          throw new IllegalArgumentException("Repair requires exactly one original text unit");
        repairInput = new CompletionMultiTextUnitInput(input.locale(), selected);
      }
      inputs.set(
          0,
          new ResponsesRequest.InputMessage(
              "user",
              List.of(
                  new ResponsesRequest.InputMessage.Text(
                      objectMapper.writeValueAsStringUnchecked(repairInput)))));
    }
    inputs.add(
        new ResponsesRequest.InputMessage(
            "user",
            List.of(
                new ResponsesRequest.InputMessage.Text(
                    objectMapper.writeValueAsStringUnchecked(
                        new RepairCandidate(
                            unit.getTmTextUnitId(),
                            target,
                            AiTranslateCandidateValidation.targetErrors(evaluation)))))));
    return new ResponsesRequest(
        original.model(),
        original.instructions() + "\n\n" + AiTranslateCandidateValidation.REPAIR_INSTRUCTION,
        inputs,
        original.reasoning(),
        original.text(),
        original.metadata(),
        original.serviceTier());
  }

  private record RepairCandidate(
      long tmTextUnitId, String target, List<TranslationIntegrityDiagnostic> diagnostics) {}

  static String appendPromptSuffix(String prompt, String suffix) {
    return suffix == null ? prompt : "%s %s".formatted(prompt, suffix);
  }
}
