package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesRequest;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesResponse;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateService.CompletionRequestInput;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateService.GenerationSettings;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateService.SourcePromptRuleBucket;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateService.TextUnitDTOWithVariantComments;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateSourcePromptRuleService.MatchedPromptSuffixes;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput.TextUnit;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.translationintegrity.TranslationIntegrityEvaluation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Supplies frozen evaluation inputs to the online translation request and response code. */
final class AiTranslateGeneration {
  private final ObjectMapper objectMapper;

  AiTranslateGeneration(ObjectMapper objectMapper) {
    this.objectMapper = objectMapper;
  }

  record Unit(TextUnitDTO textUnit, TextUnit input, MatchedPromptSuffixes sourcePromptSuffixes) {
    Unit {
      if (!Objects.equals(textUnit.getTmTextUnitId(), input.tmTextUnitId())
          || !Objects.equals(textUnit.getSource(), input.source())) {
        throw new IllegalArgumentException("Generation input must match its source text unit");
      }
      if (sourcePromptSuffixes == null) {
        sourcePromptSuffixes = new MatchedPromptSuffixes(List.of(), List.of(), null);
      }
    }
  }

  record Request(
      ResponsesRequest request, List<Unit> selected, String groupId, int sourceCharCount) {}

  record Candidate(String target, TranslationIntegrityEvaluation evaluation) {
    boolean accepted() {
      return !AiTranslateCandidateValidation.rejected(evaluation);
    }

    boolean repairable() {
      return AiTranslateCandidateValidation.repairable(evaluation);
    }
  }

  List<Request> prepare(
      GenerationSettings settings,
      List<Unit> selected,
      Map<Long, AiTranslateDocumentContextProvider.Snapshot> documents,
      Map<String, String> screenshotDataUrls) {
    // The released flat text-unit prompt keeps related strings even in ASSET mode.
    var contexts =
        settings.type() == AiTranslateType.TARGET_ONLY_DOCUMENT_V1
            ? documents
            : Map.<Long, AiTranslateDocumentContextProvider.Snapshot>of();
    var byId =
        selected.stream()
            .collect(Collectors.toMap(unit -> unit.input().tmTextUnitId(), Function.identity()));
    var dtos =
        selected.stream()
            .map(unit -> new TextUnitDTOWithVariantComments(unit.textUnit(), Set.of()))
            .toList();
    List<Request> requests = new ArrayList<>();
    for (var group : AiTranslateService.groupTextUnitsForTranslation(dtos, contexts).values()) {
      Map<SourcePromptRuleBucket, List<CompletionRequestInput.TextUnit>> buckets =
          new LinkedHashMap<>();
      for (var dto : group.textUnitDTOWithVariantCommentsList()) {
        Unit unit = byId.get(dto.textUnitDTO().getTmTextUnitId());
        var bucket =
            SourcePromptRuleBucket.forUnit(
                unit.textUnit(), unit.sourcePromptSuffixes(), settings.locale(), settings.type());
        buckets
            .computeIfAbsent(bucket, ignored -> new ArrayList<>())
            .add(new CompletionRequestInput.TextUnit(dto, unit.input()));
      }
      for (var bucket : buckets.entrySet()) {
        for (var input :
            AiTranslateService.prepareCompletionInputs(
                objectMapper, settings.locale(), bucket.getValue(), contexts, settings.type())) {
          var builder = settings.requestBuilder(objectMapper, input.input(), bucket.getKey());
          String screenshot = group.screenshotUUID();
          String image = screenshot == null ? null : screenshotDataUrls.get(screenshot);
          if (image != null) {
            builder.addUserImageUrl(image);
          }
          var units =
              input.textUnits().stream()
                  .map(row -> byId.get(row.textUnit().tmTextUnitId()))
                  .toList();
          int sourceChars =
              units.stream()
                  .map(unit -> unit.input().source())
                  .filter(Objects::nonNull)
                  .mapToInt(String::length)
                  .sum();
          requests.add(new Request(builder.build(), units, group.groupId(), sourceChars));
        }
      }
    }
    return requests;
  }

  Object parse(AiTranslateType type, List<TextUnitDTO> selected, ResponsesResponse response) {
    return AiTranslateService.parseResponse(objectMapper, type, selected, response);
  }

  static Candidate candidate(
      AiTranslateType type,
      TextUnitDTO unit,
      Object parsedOutput,
      String locale,
      boolean validate) {
    var result = type.getTargetWithMetadata(unit.getTmTextUnitId(), parsedOutput);
    String target = AiTranslateTargetAutoFix.fixTarget(unit.getSource(), result.target());
    return new Candidate(
        target, AiTranslateService.evaluateMessageFormat(unit, target, locale, validate));
  }

  ResponsesRequest buildRepairRequest(
      ResponsesRequest original,
      AiTranslateType type,
      TextUnitDTO unit,
      String target,
      TranslationIntegrityEvaluation evaluation) {
    return AiTranslateService.buildRepairRequest(
        objectMapper, original, type, unit, target, evaluation);
  }
}
