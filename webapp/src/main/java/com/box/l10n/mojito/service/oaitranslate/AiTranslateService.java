package com.box.l10n.mojito.service.oaitranslate;

import static com.box.l10n.mojito.openai.OpenAIClient.ChatCompletionResponseBatchFileLine;
import static com.box.l10n.mojito.openai.OpenAIClient.DownloadFileContentRequest;
import static com.box.l10n.mojito.openai.OpenAIClient.DownloadFileContentResponse;
import static com.box.l10n.mojito.openai.OpenAIClient.RetrieveBatchRequest;
import static com.box.l10n.mojito.openai.OpenAIClient.RetrieveBatchResponse;
import static com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage.Prefix.AI_TRANSALATE_NO_BATCH_OUTPUT;
import static com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage.Prefix.AI_TRANSLATE_NO_BATCH_OUTPUT;
import static com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage.Prefix.AI_TRANSLATE_WS;
import static com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService.ImportMode.ALWAYS_IMPORT;
import static java.util.stream.Collectors.toMap;

import com.box.l10n.mojito.JSR310Migration;
import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.entity.TMTextUnitVariantComment;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.openai.OpenAIClient;
import com.box.l10n.mojito.openai.OpenAIClient.*;
import com.box.l10n.mojito.openai.OpenAIClientPool;
import com.box.l10n.mojito.quartz.QuartzJobInfo;
import com.box.l10n.mojito.quartz.QuartzPollableTaskScheduler;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateBatchesImportJob.AiTranslateBatchesImportInput;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateBatchesImportJob.AiTranslateBatchesImportOutput;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateSourcePromptRuleService.ActiveSourcePromptRule;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateSourcePromptRuleService.MatchedPromptSuffixes;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateTextUnitAttemptService.NoBatchAttemptRequest;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateTextUnitAttemptService.NoBatchImportedVariant;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionInput;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionInput.ExistingTarget;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateType.CompletionMultiTextUnitInput.TextUnit;
import com.box.l10n.mojito.service.oaitranslate.GlossaryService.GlossaryTrie;
import com.box.l10n.mojito.service.pollableTask.InjectCurrentTask;
import com.box.l10n.mojito.service.pollableTask.MsgArg;
import com.box.l10n.mojito.service.pollableTask.Pollable;
import com.box.l10n.mojito.service.pollableTask.PollableFuture;
import com.box.l10n.mojito.service.pollableTask.PollableFutureTaskResult;
import com.box.l10n.mojito.service.pollableTask.PollableTaskBlobStorage;
import com.box.l10n.mojito.service.pollableTask.PollableTaskService;
import com.box.l10n.mojito.service.repository.RepositoryNameNotFoundException;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.screenshot.ScreenshotService;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.box.l10n.mojito.service.tm.importer.BulkImportLineageService;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService.ImportResult;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService.TextUnitDTOWithVariantComment;
import com.box.l10n.mojito.service.tm.search.StatusFilter;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcherParameters;
import com.box.l10n.mojito.service.tm.search.UsedFilter;
import com.box.l10n.mojito.service.tm.textunitdtocache.TextUnitDTOsCacheService;
import com.box.l10n.mojito.translationintegrity.TranslationIntegrityDiagnostic;
import com.box.l10n.mojito.translationintegrity.TranslationIntegrityEvaluation;
import com.box.l10n.mojito.util.ImageBytes;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.base.Stopwatch;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.commons.codec.digest.DigestUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.util.retry.RetryBackoffSpec;

@Service
public class AiTranslateService {

  @Autowired AiTranslateBatchRepairService batchRepairService;

  @Autowired AiTranslateDocumentContextProvider aiTranslateDocumentContextProvider;

  static final String METADATA__TEXT_UNIT_DTOS__BLOB_ID = "textUnitDTOs";
  static final Integer MAX_COMPLETION_TOKENS = null;
  static final String METRIC_PREFIX = "AiTranslateService";
  static final String MODE_BATCH = "batch";
  static final String MODE_NO_BATCH = "no_batch";
  static final String LOCALE_ALL = "all";
  static final String HAS_SCREENSHOT_NA = "n/a";
  static final String TAG_UNKNOWN = "unknown";

  private static String metricName(String suffix) {
    return METRIC_PREFIX + "." + suffix;
  }

  private record ResponsesUsageTotals(
      long inputTokens, long cachedInputTokens, long outputTokens, long reasoningTokens) {

    long totalTokens() {
      return inputTokens + outputTokens;
    }
  }

  public record AiTranslateRunTotals(
      long inputTokens,
      long cachedInputTokens,
      long outputTokens,
      long reasoningTokens,
      BigDecimal estimatedCostUsd) {}

  /** logger */
  static Logger logger = LoggerFactory.getLogger(AiTranslateService.class);

  private final AiTranslateScreenshotService aiTranslateScreenshotService;
  private final AiTranslateLegacyBatchService aiTranslateLegacyBatchService;
  private final AiTranslateLocalePromptSuffixService aiTranslateLocalePromptSuffixService;
  private final AiTranslateSourcePromptRuleService aiTranslateSourcePromptRuleService;
  private final AiTranslateTextUnitAttemptService aiTranslateTextUnitAttemptService;
  private final MeterRegistry meterRegistry;
  private final AtomicInteger noBatchRequestsInFlight;

  AssetTextUnitRepository assetTextUnitRepository;

  PollableTaskService pollableTaskService;

  TextUnitSearcher textUnitSearcher;

  RepositoryRepository repositoryRepository;

  RepositoryService repositoryService;

  AiTranslateConfigurationProperties aiTranslateConfigurationProperties;

  private final AiTranslateAutomationConfigService aiTranslateAutomationConfigService;

  OpenAIClient openAIClient;

  OpenAIClientPool openAIClientPool;

  TextUnitBatchImporterService textUnitBatchImporterService;

  StructuredBlobStorage structuredBlobStorage;

  ObjectMapper objectMapper;

  RetryBackoffSpec retryBackoffSpec;

  QuartzPollableTaskScheduler quartzPollableTaskScheduler;

  PollableTaskBlobStorage pollableTaskBlobStorage;

  TextUnitDTOsCacheService textUnitDTOsCacheService;

  TMTextUnitVariantRepository tmTextUnitVariantRepository;

  GlossaryService glossaryService;

  AiTranslateService(
      TextUnitSearcher textUnitSearcher,
      RepositoryRepository repositoryRepository,
      RepositoryService repositoryService,
      TextUnitBatchImporterService textUnitBatchImporterService,
      StructuredBlobStorage structuredBlobStorage,
      AiTranslateConfigurationProperties aiTranslateConfigurationProperties,
      AiTranslateAutomationConfigService aiTranslateAutomationConfigService,
      @Qualifier("AiTranslate") @Autowired(required = false) OpenAIClient openAIClient,
      @Qualifier("AiTranslate") @Autowired(required = false) OpenAIClientPool openAIClientPool,
      @Qualifier("AiTranslate") ObjectMapper objectMapper,
      @Qualifier("AiTranslate") RetryBackoffSpec retryBackoffSpec,
      QuartzPollableTaskScheduler quartzPollableTaskScheduler,
      PollableTaskBlobStorage pollableTaskBlobStorage,
      PollableTaskService pollableTaskService,
      TextUnitDTOsCacheService textUnitDTOsCacheService,
      AssetTextUnitRepository assetTextUnitRepository,
      TMTextUnitVariantRepository tmTextUnitVariantRepository,
      GlossaryService glossaryService,
      MeterRegistry meterRegistry,
      ScreenshotService screenshotService,
      AiTranslateScreenshotService aiTranslateScreenshotService,
      AiTranslateLegacyBatchService aiTranslateLegacyBatchService,
      AiTranslateLocalePromptSuffixService aiTranslateLocalePromptSuffixService,
      AiTranslateSourcePromptRuleService aiTranslateSourcePromptRuleService,
      AiTranslateTextUnitAttemptService aiTranslateTextUnitAttemptService) {
    this.textUnitSearcher = textUnitSearcher;
    this.repositoryRepository = repositoryRepository;
    this.repositoryService = repositoryService;
    this.textUnitBatchImporterService = textUnitBatchImporterService;
    this.structuredBlobStorage = structuredBlobStorage;
    this.aiTranslateConfigurationProperties = aiTranslateConfigurationProperties;
    this.aiTranslateAutomationConfigService = aiTranslateAutomationConfigService;
    this.objectMapper = objectMapper;
    this.openAIClient = openAIClient;
    this.openAIClientPool = openAIClientPool;
    this.retryBackoffSpec = retryBackoffSpec;
    this.quartzPollableTaskScheduler = quartzPollableTaskScheduler;
    this.pollableTaskBlobStorage = pollableTaskBlobStorage;
    this.pollableTaskService = pollableTaskService;
    this.textUnitDTOsCacheService = textUnitDTOsCacheService;
    this.assetTextUnitRepository = assetTextUnitRepository;
    this.tmTextUnitVariantRepository = tmTextUnitVariantRepository;
    this.glossaryService = glossaryService;
    this.meterRegistry = meterRegistry;
    this.aiTranslateScreenshotService = aiTranslateScreenshotService;
    this.aiTranslateLegacyBatchService = aiTranslateLegacyBatchService;
    this.aiTranslateLocalePromptSuffixService = aiTranslateLocalePromptSuffixService;
    this.aiTranslateSourcePromptRuleService = aiTranslateSourcePromptRuleService;
    this.aiTranslateTextUnitAttemptService = aiTranslateTextUnitAttemptService;
    this.noBatchRequestsInFlight =
        meterRegistry.gauge(
            metricName("requestsInFlight"), Tags.of("mode", MODE_NO_BATCH), new AtomicInteger());
  }

  public record AiTranslateInput(
      String repositoryName,
      List<String> targetBcp47tags,
      int sourceTextMaxCountPerLocale,
      List<Long> tmTextUnitIds,
      boolean useBatch,
      String useModel,
      String promptSuffix,
      String relatedStringsType,
      String translateType,
      String statusFilter,
      String importStatus,
      String reasoningEffort,
      String textVerbosity,
      String glossaryName,
      String glossaryTermSource,
      String glossaryTermSourceDescription,
      String glossaryTermTarget,
      String glossaryTermTargetDescription,
      boolean glossaryTermDoNotTranslate,
      boolean glossaryTermCaseSensitive,
      boolean glossaryOnlyMatchedTextUnits,
      boolean dryRun,
      Integer timeoutSeconds) {}

  public PollableFuture<Void> aiTranslateAsync(AiTranslateInput aiTranslateInput) {
    return aiTranslateAsync(aiTranslateInput, null);
  }

  public PollableFuture<Void> aiTranslateAsync(AiTranslateInput aiTranslateInput, String uniqueId) {

    QuartzJobInfo<AiTranslateInput, Void> quartzJobInfo =
        QuartzJobInfo.newBuilder(AiTranslateJob.class)
            .withInlineInput(false)
            .withInput(aiTranslateInput)
            .withScheduler(aiTranslateConfigurationProperties.getSchedulerName())
            .withUniqueId(uniqueId)
            .build();

    return quartzPollableTaskScheduler.scheduleJob(quartzJobInfo);
  }

  public PollableFuture<AiTranslateBatchesImportOutput> aiTranslateBatchesImportAsync(
      AiTranslateBatchesImportInput aiTranslateBatchesImportInput, PollableTask currentTask) {

    long backOffSeconds = Math.min(10 * (1L << aiTranslateBatchesImportInput.attempt()), 600);

    QuartzJobInfo<AiTranslateBatchesImportInput, AiTranslateBatchesImportOutput> quartzJobInfo =
        QuartzJobInfo.newBuilder(AiTranslateBatchesImportJob.class)
            .withInlineInput(false)
            .withInput(aiTranslateBatchesImportInput)
            .withScheduler(aiTranslateConfigurationProperties.getSchedulerName())
            .withTimeout(864000) // hardcoded 24h for now
            .withTriggerStartDate(
                JSR310Migration.dateTimeToDate(ZonedDateTime.now().plusSeconds(backOffSeconds)))
            .withParentId(
                currentTask
                    .getId()) // if running 24h, it will make record 144 sub-tasks. Might want to
            // reconsider
            .build();

    return quartzPollableTaskScheduler.scheduleJob(quartzJobInfo);
  }

  record TextUnitsByScreenshot(
      String groupId,
      String screenshotUUID,
      List<TextUnitDTOWithVariantComments> textUnitDTOWithVariantCommentsList) {}

  record SourcePromptRuleBucket(
      List<Long> ruleIds,
      List<String> ruleNames,
      String promptSuffix,
      String pluralPromptSuffix,
      Long singleTextUnitId) {
    static SourcePromptRuleBucket forUnit(
        TextUnitDTO unit, MatchedPromptSuffixes rules, String locale, AiTranslateType type) {
      return new SourcePromptRuleBucket(
          rules.ruleIds(),
          rules.ruleNames(),
          rules.promptSuffix(),
          AiTranslatePluralPrompt.getPromptSuffix(unit, locale),
          type.supportsMultipleTextUnits() ? null : unit.getTmTextUnitId());
    }
  }

  record GenerationSettings(
      String locale,
      String model,
      AiTranslateType type,
      String reasoningEffort,
      String textVerbosity,
      String serviceTier,
      String localePromptSuffix,
      String requestPromptSuffix) {
    ResponsesRequest.Builder requestBuilder(
        ObjectMapper objectMapper, Object input, SourcePromptRuleBucket bucket) {
      String prompt =
          getPrompt(
              type.getPrompt(),
              AiTranslateLocalePromptSuffixService.combinePromptSuffixes(
                  localePromptSuffix,
                  bucket.promptSuffix(),
                  bucket.pluralPromptSuffix(),
                  requestPromptSuffix));
      return ResponsesRequest.builder()
          .model(model)
          .instructions(prompt)
          .reasoningEffort(reasoningEffort)
          .serviceTier(serviceTier)
          .textVerbosity(textVerbosity)
          .addUserText(objectMapper.writeValueAsStringUnchecked(input))
          .addJsonSchema(type.getOutputJsonSchemaClass());
    }
  }

  static Map<String, TextUnitsByScreenshot> groupTextUnitsByScreenshot(
      List<TextUnitDTOWithVariantComments> textUnitDTOWithVariantCommentsList) {
    Map<String, TextUnitsByScreenshot> groups = new LinkedHashMap<>();

    for (TextUnitDTOWithVariantComments textUnitDTOWithVariantComments :
        textUnitDTOWithVariantCommentsList) {

      TextUnitDTO textUnitDTO = textUnitDTOWithVariantComments.textUnitDTO();

      String screenshotUUID =
          AiTranslateScreenshotService.extractScreenshotUUID(textUnitDTO.getComment());
      String groupId =
          (screenshotUUID != null)
              ? screenshotUUID
              : textUnitDTO.getTmTextUnitVariantId() == null
                  ? textUnitDTO.getTmTextUnitId().toString()
                  : textUnitDTO.getTmTextUnitVariantId().toString();

      TextUnitsByScreenshot group =
          groups.computeIfAbsent(
              groupId, k -> new TextUnitsByScreenshot(k, screenshotUUID, new ArrayList<>()));

      group.textUnitDTOWithVariantCommentsList().add(textUnitDTOWithVariantComments);
    }

    return groups;
  }

  record CompletionRequestInput(Object input, List<TextUnit> textUnits) {
    record TextUnit(
        TextUnitDTOWithVariantComments textUnitDTOWithVariantComments,
        CompletionMultiTextUnitInput.TextUnit textUnit) {}
  }

  private Map<Long, AiTranslateDocumentContextProvider.Snapshot> loadDocumentContexts(
      List<TextUnitDTOWithVariantComments> selected, Long repositoryId, Long localeId) {
    record DocumentKey(Long assetId, Long branchId) {}

    Map<Long, AiTranslateDocumentContextProvider.Snapshot> contexts = new HashMap<>();
    if (aiTranslateDocumentContextProvider == null) {
      return contexts;
    }
    Map<DocumentKey, Optional<AiTranslateDocumentContextProvider.Snapshot>> snapshots =
        new HashMap<>();
    for (var selectedUnit : selected) {
      TextUnitDTO unit = selectedUnit.textUnitDTO();
      var snapshot =
          snapshots.computeIfAbsent(
              new DocumentKey(unit.getAssetId(), unit.getBranchId()),
              key ->
                  aiTranslateDocumentContextProvider.load(
                      key.assetId(), key.branchId(), repositoryId, localeId));
      snapshot
          .filter(
              document ->
                  document.units().stream()
                      .anyMatch(
                          reference ->
                              Objects.equals(reference.tmTextUnitId(), unit.getTmTextUnitId())
                                  && Objects.equals(reference.source(), unit.getSource())
                                  && Objects.equals(reference.target(), unit.getTarget())))
          .ifPresentOrElse(
              document -> contexts.put(unit.getTmTextUnitId(), document),
              () ->
                  contexts.put(
                      unit.getTmTextUnitId(),
                      new AiTranslateDocumentContextProvider.Snapshot(
                          unit.getAssetId(),
                          unit.getAssetExtractionId(),
                          "UNKNOWN",
                          List.of(),
                          -1,
                          false,
                          unit.getBranchId(),
                          null)));
    }
    return contexts;
  }

  static Map<String, TextUnitsByScreenshot> groupTextUnitsForTranslation(
      List<TextUnitDTOWithVariantComments> selected,
      Map<Long, AiTranslateDocumentContextProvider.Snapshot> documents) {
    var screenshotGroups = groupTextUnitsByScreenshot(selected);
    if (documents.isEmpty()) {
      return screenshotGroups;
    }
    Map<String, TextUnitsByScreenshot> result = new LinkedHashMap<>();
    for (var screenshotGroup : screenshotGroups.values()) {
      for (var selectedUnit : screenshotGroup.textUnitDTOWithVariantCommentsList()) {
        var document = documents.get(selectedUnit.textUnitDTO().getTmTextUnitId());
        String groupId =
            document == null
                ? "screenshot:" + screenshotGroup.groupId()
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
                    + screenshotGroup.screenshotUUID();
        result
            .computeIfAbsent(
                groupId,
                ignored ->
                    new TextUnitsByScreenshot(
                        groupId, screenshotGroup.screenshotUUID(), new ArrayList<>()))
            .textUnitDTOWithVariantCommentsList()
            .add(selectedUnit);
      }
    }
    return result;
  }

  static List<CompletionRequestInput> prepareCompletionInputs(
      ObjectMapper objectMapper,
      String locale,
      List<CompletionRequestInput.TextUnit> selected,
      Map<Long, AiTranslateDocumentContextProvider.Snapshot> documents,
      AiTranslateType type) {
    if (selected.isEmpty()) {
      return List.of();
    }
    var document = documents.get(selected.getFirst().textUnit().tmTextUnitId());
    if (document != null) {
      Map<Long, CompletionRequestInput.TextUnit> byId =
          selected.stream()
              .collect(toMap(unit -> unit.textUnit().tmTextUnitId(), Function.identity()));
      return new AiTranslateDocumentRequest(objectMapper)
              .build(
                  locale,
                  document,
                  selected.stream().map(CompletionRequestInput.TextUnit::textUnit).toList())
              .stream()
              .map(
                  input ->
                      new CompletionRequestInput(
                          input, input.selectedTextUnitIds().stream().map(byId::get).toList()))
              .toList();
    }
    var input =
        new CompletionMultiTextUnitInput(
            locale, selected.stream().map(CompletionRequestInput.TextUnit::textUnit).toList());
    return List.of(
        new CompletionRequestInput(
            type.supportsMultipleTextUnits() ? input : CompletionInput.from(input), selected));
  }

  public AiTranslateRunTotals aiTranslate(
      AiTranslateInput aiTranslateInput, PollableTask currentTask) throws AiTranslateException {
    String mode = aiTranslateInput.useBatch() ? MODE_BATCH : MODE_NO_BATCH;
    String model = getModel(aiTranslateInput);
    Tags jobTags =
        metricTags(mode, aiTranslateInput.repositoryName(), model, LOCALE_ALL, HAS_SCREENSHOT_NA);
    incrementCounter(metricName("jobs"), jobTags.and("result", "started"));

    try {
      if (aiTranslateInput.useBatch()) {
        AiTranslateRunTotals totals = aiTranslateBatch(aiTranslateInput, currentTask);
        incrementCounter(metricName("jobs"), jobTags.and("result", "completed"));
        return totals;
      } else {
        AiTranslateRunTotals totals = aiTranslateNoBatch(aiTranslateInput, currentTask);
        incrementCounter(metricName("jobs"), jobTags.and("result", "completed"));
        return totals;
      }
    } catch (AiTranslateException | RuntimeException e) {
      incrementCounter(metricName("jobs"), jobTags.and("result", "failed"));
      throw e;
    }
  }

  record TextUnitsByScreenshotWithResponsesResponse(
      ResponsesRequest responsesRequest,
      String lineageRequestGroupId,
      TextUnitsByScreenshot textUnitsByScreenshot,
      List<TextUnitDTOWithVariantComments> requestedTextUnitDTOWithVariantCommentsList,
      int timeoutSeconds,
      CompletableFuture<ResponsesResponse> responsesResponseCompletableFuture) {}

  public AiTranslateRunTotals aiTranslateNoBatch(
      AiTranslateInput aiTranslateInput, PollableTask currentTask) {
    Repository repository = getRepository(aiTranslateInput);

    logger.info("Start AI Translation (no batch) for repository: {}", repository.getName());

    Set<RepositoryLocale> filteredRepositoryLocales =
        getFilteredRepositoryLocales(aiTranslateInput, repository);

    AiTranslateRelatedStringsProvider.Type relatedStringsType =
        AiTranslateRelatedStringsProvider.Type.fromString(
            aiTranslateAutomationConfigService.resolveRelatedStringsType(
                repository.getName(), aiTranslateInput.relatedStringsType()));
    AiTranslateRelatedStringsProvider relatedStringsProvider =
        new AiTranslateRelatedStringsProvider(assetTextUnitRepository, relatedStringsType);
    List<ActiveSourcePromptRule> activeSourcePromptRules =
        aiTranslateSourcePromptRuleService.getActiveRules();

    Stopwatch stopwatchForTotal = Stopwatch.createStarted();
    long runInputTokens = 0L;
    long runCachedInputTokens = 0L;
    long runOutputTokens = 0L;
    long runReasoningTokens = 0L;

    List<String> reportFilenames = new ArrayList<>();
    for (RepositoryLocale repositoryLocale : filteredRepositoryLocales) {
      String bcp47Tag = repositoryLocale.getLocale().getBcp47Tag();
      String model = getModel(aiTranslateInput);
      Tags localeTags =
          metricTags(MODE_NO_BATCH, repository.getName(), model, bcp47Tag, HAS_SCREENSHOT_NA);
      logger.info(
          "Start AI Translation (no batch) for repository: {} and locale: {}",
          repository.getName(),
          bcp47Tag);
      incrementCounter(metricName("localeRuns"), localeTags.and("result", "started"));

      Stopwatch stopwatchForLocale = Stopwatch.createStarted();
      try {
        List<TextUnitDTOWithVariantComments> textUnitDTOWithVariantCommentsList =
            getTextUnitDTOS(
                repository,
                aiTranslateInput.sourceTextMaxCountPerLocale(),
                aiTranslateInput.tmTextUnitIds(),
                repositoryLocale,
                StatusFilter.valueOf(aiTranslateInput.statusFilter()));

        if (textUnitDTOWithVariantCommentsList.isEmpty()) {
          logger.debug("Nothing to translate for locale: {}", bcp47Tag);
          incrementCounter(metricName("localeRuns"), localeTags.and("result", "skipped"));
          meterRegistry
              .timer(metricName("localeDuration"), localeTags)
              .record(stopwatchForLocale.elapsed());
          continue;
        }

        incrementCounter(
            metricName("textUnits"),
            localeTags.and("result", "attempted"),
            textUnitDTOWithVariantCommentsList.size());

        GlossaryTrie glossaryTrie =
            getGlossaryTrieForLocale(
                repository,
                bcp47Tag,
                aiTranslateInput.glossaryName(),
                aiTranslateInput.glossaryTermSource(),
                aiTranslateInput.glossaryTermSourceDescription(),
                aiTranslateInput.glossaryTermTarget(),
                aiTranslateInput.glossaryTermTargetDescription(),
                aiTranslateInput.glossaryTermDoNotTranslate(),
                aiTranslateInput.glossaryTermCaseSensitive());

        logger.info(
            "Translate (no batch) {} text units for repository: {} and locale: {}",
            textUnitDTOWithVariantCommentsList.size(),
            repository.getName(),
            bcp47Tag);

        AiTranslateType aiTranslateType =
            AiTranslateType.fromString(aiTranslateInput.translateType());
        String localePromptSuffix =
            aiTranslateLocalePromptSuffixService.getLocalePromptSuffix(bcp47Tag);
        Status importStatus = Status.valueOf(aiTranslateInput.importStatus());

        GenerationSettings generationSettings =
            new GenerationSettings(
                bcp47Tag,
                model,
                aiTranslateType,
                getReasoningEffort(aiTranslateInput),
                getTextVerbosity(aiTranslateInput),
                aiTranslateConfigurationProperties.getResponses().getServiceTier(),
                localePromptSuffix,
                aiTranslateInput.promptSuffix());
        int groupedRequestCount = 0;
        Map<Long, Set<GlossaryService.GlossaryTerm>> glossaryTermsById = new HashMap<>();
        List<TextUnitDTOWithVariantComments> eligible = new ArrayList<>();
        for (var unit : textUnitDTOWithVariantCommentsList) {
          var glossary =
              findGlossaryTermsOrSkip(
                  glossaryTrie, aiTranslateInput.glossaryOnlyMatchedTextUnits(), unit);
          if (!glossary.shouldSkip()) {
            eligible.add(unit);
            glossaryTermsById.put(unit.textUnitDTO().getTmTextUnitId(), glossary.terms());
          }
        }
        int skippedTextUnitCount = textUnitDTOWithVariantCommentsList.size() - eligible.size();

        List<TextUnitsByScreenshotWithResponsesResponse>
            textUnitsByScreenshotWithResponsesResponseList = new ArrayList<>();

        Map<Long, AiTranslateDocumentContextProvider.Snapshot> documentContexts =
            aiTranslateType == AiTranslateType.TARGET_ONLY_DOCUMENT_V1
                    && relatedStringsType == AiTranslateRelatedStringsProvider.Type.ASSET
                ? loadDocumentContexts(
                    eligible, repository.getId(), repositoryLocale.getLocale().getId())
                : Map.of();

        try {
          for (TextUnitsByScreenshot textUnitsByScreenshot :
              groupTextUnitsForTranslation(eligible, documentContexts).values()) {

            Map<SourcePromptRuleBucket, List<CompletionRequestInput.TextUnit>>
                textUnitsByPromptRuleBucket = new LinkedHashMap<>();

            for (TextUnitDTOWithVariantComments textUnitDTOWithVariantComments :
                textUnitsByScreenshot.textUnitDTOWithVariantCommentsList()) {

              TextUnitDTO textUnitDTO = textUnitDTOWithVariantComments.textUnitDTO();

              MatchedPromptSuffixes matchedPromptSuffixes =
                  aiTranslateSourcePromptRuleService.matchPromptSuffixes(
                      textUnitDTO.getSource(), activeSourcePromptRules);
              SourcePromptRuleBucket sourcePromptRuleBucket =
                  SourcePromptRuleBucket.forUnit(
                      textUnitDTO, matchedPromptSuffixes, bcp47Tag, aiTranslateType);
              textUnitsByPromptRuleBucket
                  .computeIfAbsent(sourcePromptRuleBucket, ignored -> new ArrayList<>())
                  .add(
                      new CompletionRequestInput.TextUnit(
                          textUnitDTOWithVariantComments,
                          new TextUnit(
                              textUnitDTO.getTmTextUnitId(),
                              textUnitDTO.getSource(),
                              textUnitDTO.getComment(),
                              textUnitDTO.getTarget() == null
                                  ? null
                                  : new TextUnit.ExistingTarget(
                                      textUnitDTO.getTarget(),
                                      textUnitDTO.getTargetComment(),
                                      !textUnitDTO.isIncludedInLocalizedFile(),
                                      textUnitDTOWithVariantComments
                                          .tmTextUnitVariantComments()
                                          .stream()
                                          .filter(
                                              tmTextUnitVariantComment ->
                                                  TMTextUnitVariantComment.Severity.ERROR.equals(
                                                      tmTextUnitVariantComment.getSeverity()))
                                          .map(TMTextUnitVariantComment::getContent)
                                          .toList()),
                              glossaryTermsById.get(textUnitDTO.getTmTextUnitId()).stream()
                                  .map(AiTranslateService::convertGlossaryTermForMulti)
                                  .toList(),
                              documentContexts.containsKey(textUnitDTO.getTmTextUnitId())
                                  ? List.of()
                                  : relatedStringsProvider.getRelatedStrings(textUnitDTO))));
            }

            for (Map.Entry<SourcePromptRuleBucket, List<CompletionRequestInput.TextUnit>>
                bucketEntry : textUnitsByPromptRuleBucket.entrySet()) {
              SourcePromptRuleBucket sourcePromptRuleBucket = bucketEntry.getKey();
              for (CompletionRequestInput preparedRequest :
                  prepareCompletionInputs(
                      objectMapper,
                      bcp47Tag,
                      bucketEntry.getValue(),
                      documentContexts,
                      aiTranslateType)) {
                List<CompletionRequestInput.TextUnit> preparedTextUnits =
                    preparedRequest.textUnits();
                List<TextUnitDTOWithVariantComments> requestedTextUnitDTOWithVariantComments =
                    new ArrayList<>();
                int requestSourceCharCount = 0;
                for (CompletionRequestInput.TextUnit preparedTextUnit : preparedTextUnits) {
                  TextUnitDTO textUnitDTO =
                      preparedTextUnit.textUnitDTOWithVariantComments().textUnitDTO();
                  requestSourceCharCount += safeLength(textUnitDTO.getSource());
                  requestedTextUnitDTOWithVariantComments.add(
                      preparedTextUnit.textUnitDTOWithVariantComments());
                }

                ResponsesRequest.Builder requestBuilder =
                    generationSettings.requestBuilder(
                        objectMapper, preparedRequest.input(), sourcePromptRuleBucket);

                if (!sourcePromptRuleBucket.ruleIds().isEmpty()) {
                  logger.debug(
                      "AI Translate request bucket includes source prompt rules: {}",
                      sourcePromptRuleBucket.ruleNames());
                }

                Optional.ofNullable(textUnitsByScreenshot.screenshotUUID())
                    .flatMap(aiTranslateScreenshotService::getImageBytes)
                    .map(ImageBytes::toDataUrl)
                    .ifPresent(requestBuilder::addUserImageUrl);

                ResponsesRequest responsesRequest = requestBuilder.build();
                int requestTextUnitCount = requestedTextUnitDTOWithVariantComments.size();
                boolean hasScreenshot = textUnitsByScreenshot.screenshotUUID() != null;
                String lineageRequestGroupId =
                    createNoBatchLineageAttempts(
                        currentTask.getId(),
                        repositoryLocale.getLocale().getId(),
                        aiTranslateType.name(),
                        model,
                        responsesRequest,
                        requestedTextUnitDTOWithVariantComments.stream()
                            .map(TextUnitDTOWithVariantComments::textUnitDTO)
                            .toList());
                Tags requestTags =
                    metricTags(
                        MODE_NO_BATCH,
                        repository.getName(),
                        model,
                        bcp47Tag,
                        Boolean.toString(hasScreenshot));

                int timeout =
                    resolveNoBatchTimeoutSeconds(
                        aiTranslateInput.timeoutSeconds(),
                        requestTextUnitCount,
                        requestSourceCharCount,
                        hasScreenshot,
                        getReasoningEffort(aiTranslateInput));

                incrementCounter(
                    metricName("groupedRequestTextUnits"), requestTags, requestTextUnitCount);
                incrementCounter(
                    metricName("groupedRequestSourceChars"), requestTags, requestSourceCharCount);
                incrementCounter(metricName("groupedRequestTimeoutSeconds"), requestTags, timeout);

                Stopwatch stopwatchForRequest = Stopwatch.createStarted();
                noBatchRequestsInFlight.incrementAndGet();

                CompletableFuture<ResponsesResponse> responsesResponseCompletableFuture;
                try {
                  responsesResponseCompletableFuture =
                      openAIClientPool
                          .submit(
                              openAIClient ->
                                  openAIClient.getResponses(
                                      responsesRequest, Duration.ofSeconds(timeout)))
                          .whenComplete(
                              (response, throwable) -> {
                                try {
                                  meterRegistry
                                      .timer(
                                          metricName("requestDuration"),
                                          requestTags.and("result", getRequestResultTag(throwable)))
                                      .record(stopwatchForRequest.elapsed());
                                  incrementProviderFailureCounter(requestTags, throwable);
                                } finally {
                                  noBatchRequestsInFlight.decrementAndGet();
                                }
                              });
                } catch (RuntimeException failure) {
                  noBatchRequestsInFlight.decrementAndGet();
                  markNoBatchLineageFailed(
                      currentTask.getId(), lineageRequestGroupId, null, null, failure.getMessage());
                  throw failure;
                }

                incrementCounter(metricName("groupedRequests"), requestTags);
                groupedRequestCount++;

                TextUnitsByScreenshotWithResponsesResponse
                    textUnitsByScreenshotWithResponsesResponse =
                        new TextUnitsByScreenshotWithResponsesResponse(
                            responsesRequest,
                            lineageRequestGroupId,
                            textUnitsByScreenshot,
                            requestedTextUnitDTOWithVariantComments,
                            timeout,
                            responsesResponseCompletableFuture);
                textUnitsByScreenshotWithResponsesResponseList.add(
                    textUnitsByScreenshotWithResponsesResponse);
              }
            }
          }
        } catch (RuntimeException failure) {
          for (var submitted : textUnitsByScreenshotWithResponsesResponseList) {
            submitted.responsesResponseCompletableFuture().handle((response, error) -> null).join();
            markNoBatchLineageFailed(
                currentTask.getId(),
                submitted.lineageRequestGroupId(),
                null,
                null,
                "Request preparation failed: " + failure.getMessage());
          }
          throw failure;
        }

        List<CompletableFuture<ResponsesResponse>> repairResponses = new ArrayList<>();
        List<TextUnitDTOWithVariantCommentOrError> textUnitDTOWithVariantCommentOrErrors =
            textUnitsByScreenshotWithResponsesResponseList.stream()
                .flatMap(
                    textUnitsByScreenshotWithResponsesResponse -> {
                      ResponsesResponse responsesResponse;
                      String lineageRequestGroupId =
                          textUnitsByScreenshotWithResponsesResponse.lineageRequestGroupId();
                      Tags requestTags =
                          metricTags(
                              MODE_NO_BATCH,
                              repository.getName(),
                              model,
                              bcp47Tag,
                              Boolean.toString(
                                  textUnitsByScreenshotWithResponsesResponse
                                          .textUnitsByScreenshot()
                                          .screenshotUUID()
                                      != null));
                      try {
                        responsesResponse =
                            textUnitsByScreenshotWithResponsesResponse
                                .responsesResponseCompletableFuture()
                                .join();
                      } catch (Throwable t) {
                        List<Long> failedTmTextUnitIds =
                            textUnitsByScreenshotWithResponsesResponse
                                .requestedTextUnitDTOWithVariantCommentsList()
                                .stream()
                                .map(TextUnitDTOWithVariantComments::textUnitDTO)
                                .map(TextUnitDTO::getTmTextUnitId)
                                .toList();
                        String locale = repositoryLocale.getLocale().getBcp47Tag();
                        int timeoutSeconds =
                            textUnitsByScreenshotWithResponsesResponse.timeoutSeconds();

                        String errorMessage =
                            "Error when getting the responsesResponse: %s"
                                .formatted(t.getMessage());
                        if (isTimeoutException(t)) {
                          incrementCounter(metricName("timeouts"), requestTags);
                          logger.error(
                              "AI translate request timed out, skipping tmTextUnits: {}, locale: {}, timeoutSeconds: {}",
                              failedTmTextUnitIds,
                              locale,
                              timeoutSeconds,
                              t);
                        } else {
                          Integer statusCode = getProviderStatusCode(t);
                          incrementProviderFailureCounter(requestTags, t);
                          logger.error(
                              errorMessage
                                  + ", skipping tmTextUnits: {}, locale: {}, timeoutSeconds: {}, statusCode: {}",
                              failedTmTextUnitIds,
                              locale,
                              timeoutSeconds,
                              statusCode,
                              t);
                        }

                        markNoBatchLineageFailed(
                            currentTask.getId(), lineageRequestGroupId, null, null, errorMessage);

                        return textUnitsByScreenshotWithResponsesResponse
                            .requestedTextUnitDTOWithVariantCommentsList()
                            .stream()
                            .map(
                                textUnitDTOWithVariantComments ->
                                    new TextUnitDTOWithVariantCommentOrError(
                                        null,
                                        new TextUnitDTOWithVariantComment(
                                            textUnitDTOWithVariantComments.textUnitDTO(), null),
                                        textUnitDTOWithVariantComments.textUnitDTO().getTarget(),
                                        errorMessage,
                                        lineageRequestGroupId));
                      }

                      String responsePayloadBlobName =
                          putNoBatchResponseLineageBlob(
                              currentTask.getId(), lineageRequestGroupId, responsesResponse);
                      Object completionOutput;
                      try {
                        completionOutput =
                            parseResponse(
                                objectMapper,
                                aiTranslateType,
                                textUnitsByScreenshotWithResponsesResponse
                                    .requestedTextUnitDTOWithVariantCommentsList()
                                    .stream()
                                    .map(TextUnitDTOWithVariantComments::textUnitDTO)
                                    .toList(),
                                responsesResponse);
                      } catch (Throwable t) {
                        String errorMessage =
                            "Invalid AI translation response: %s".formatted(t.getMessage());
                        incrementCounter(metricName("parseFailures"), requestTags);
                        logger.debug(errorMessage, t);

                        markNoBatchLineageFailed(
                            currentTask.getId(),
                            lineageRequestGroupId,
                            responsesResponse.id(),
                            responsePayloadBlobName,
                            errorMessage);

                        return textUnitsByScreenshotWithResponsesResponse
                            .requestedTextUnitDTOWithVariantCommentsList()
                            .stream()
                            .map(
                                textUnitDTOWithVariantComments ->
                                    new TextUnitDTOWithVariantCommentOrError(
                                        responsesResponse.id(),
                                        new TextUnitDTOWithVariantComment(
                                            textUnitDTOWithVariantComments.textUnitDTO(), null),
                                        textUnitDTOWithVariantComments.textUnitDTO().getTarget(),
                                        errorMessage,
                                        lineageRequestGroupId));
                      }

                      markNoBatchLineageResponded(
                          currentTask.getId(),
                          lineageRequestGroupId,
                          responsesResponse.id(),
                          responsePayloadBlobName);

                      return textUnitsByScreenshotWithResponsesResponse
                          .requestedTextUnitDTOWithVariantCommentsList()
                          .stream()
                          .map(
                              textUnitDTOWithVariantComments ->
                                  prepareWithIntegrityRepair(
                                      responsesResponse,
                                      textUnitsByScreenshotWithResponsesResponse,
                                      aiTranslateType,
                                      importStatus,
                                      textUnitDTOWithVariantComments.textUnitDTO(),
                                      completionOutput,
                                      currentTask,
                                      repositoryLocale.getLocale().getId(),
                                      bcp47Tag,
                                      requestTags,
                                      repairResponses));
                    })
                .toList();

        Duration elapsed = stopwatchForLocale.elapsed();

        final Map<Long, ImportResult> importResultByTmTextUnitId =
            aiTranslateInput.dryRun()
                ? new LinkedHashMap<>()
                : textUnitBatchImporterService
                    .importTextUnitsWithVariantComment(
                        textUnitDTOWithVariantCommentOrErrors.stream()
                            .filter(t -> t.error() == null)
                            .filter(t -> t.textUnitDTOWithVariantComment() != null)
                            .map(
                                TextUnitDTOWithVariantCommentOrError::textUnitDTOWithVariantComment)
                            .toList(),
                        TextUnitBatchImporterService.IntegrityChecksType
                            .KEEP_STATUS_IF_SAME_TARGET_AND_NOT_INCLUDED,
                        ALWAYS_IMPORT,
                        textUnitBatchImporterService.contextForPollableTask(
                            currentTask,
                            BulkImportLineageService.SOURCE_AI_TRANSLATE,
                            BulkImportLineageService.AI_TRANSLATE_IDENTITY))
                    .stream()
                    .collect(
                        toMap(
                            importResult ->
                                importResult
                                    .addTMTextUnitCurrentVariantResult()
                                    .getTmTextUnitCurrentVariant()
                                    .getTmTextUnitVariant()
                                    .getTmTextUnit()
                                    .getId(),
                            Function.identity()));

        markNoBatchLineageImported(
            currentTask.getId(), importResultByTmTextUnitId, textUnitDTOWithVariantCommentOrErrors);

        long successfulTextUnitCount =
            textUnitDTOWithVariantCommentOrErrors.stream()
                .filter(t -> t.textUnitDTOWithVariantComment() != null)
                .filter(t -> t.error() == null)
                .count();
        long failedTextUnitCount =
            textUnitDTOWithVariantCommentOrErrors.stream()
                .filter(t -> t.textUnitDTOWithVariantComment() != null)
                .filter(t -> t.error() != null)
                .count();
        long importedTextUnitCount = importResultByTmTextUnitId.size();
        ResponsesUsageTotals responsesUsageTotals =
            sumResponsesUsage(
                java.util.stream.Stream.concat(
                        textUnitsByScreenshotWithResponsesResponseList.stream()
                            .map(
                                TextUnitsByScreenshotWithResponsesResponse
                                    ::responsesResponseCompletableFuture),
                        repairResponses.stream())
                    .toList());
        runInputTokens += responsesUsageTotals.inputTokens();
        runCachedInputTokens += responsesUsageTotals.cachedInputTokens();
        runOutputTokens += responsesUsageTotals.outputTokens();
        runReasoningTokens += responsesUsageTotals.reasoningTokens();

        incrementCounter(
            metricName("textUnits"), localeTags.and("result", "skipped"), skippedTextUnitCount);
        incrementCounter(
            metricName("textUnits"),
            localeTags.and("result", "successful"),
            successfulTextUnitCount);
        incrementCounter(
            metricName("textUnits"), localeTags.and("result", "failed"), failedTextUnitCount);
        incrementCounter(
            metricName("textUnits"), localeTags.and("result", "imported"), importedTextUnitCount);

        logger.info(
            "AI translate locale summary repository={}, locale={}, model={}, attemptedTextUnits={}, groupedRequests={}, successfulTextUnits={}, importedTextUnits={}, skippedTextUnits={}, failedTextUnits={}, inputTokens={}, cachedInputTokens={}, outputTokens={}, reasoningTokens={}, totalTokens={}, estimatedCostUsd={}, duration={}",
            repository.getName(),
            bcp47Tag,
            model,
            textUnitDTOWithVariantCommentsList.size(),
            groupedRequestCount,
            successfulTextUnitCount,
            importedTextUnitCount,
            skippedTextUnitCount,
            failedTextUnitCount,
            responsesUsageTotals.inputTokens(),
            responsesUsageTotals.cachedInputTokens(),
            responsesUsageTotals.outputTokens(),
            responsesUsageTotals.reasoningTokens(),
            responsesUsageTotals.totalTokens(),
            formatEstimatedCostUsd(responsesUsageTotals),
            elapsed);

        List<ImportReport.ImportReportLine> importReportLines =
            textUnitDTOWithVariantCommentOrErrors.stream()
                .map(
                    tu -> {
                      TextUnitDTO textUnitDTO = tu.textUnitDTOWithVariantComment().textUnitDTO();
                      ImportResult importResult =
                          importResultByTmTextUnitId.get(textUnitDTO.getTmTextUnitId());

                      boolean tmTextUnitCurrentVariantUpdated;
                      if (aiTranslateInput.dryRun()) {
                        tmTextUnitCurrentVariantUpdated =
                            tu.oldTarget() == null
                                ? textUnitDTO.getTarget() != null
                                : !tu.oldTarget().equals(textUnitDTO.getTarget());
                      } else {
                        tmTextUnitCurrentVariantUpdated =
                            importResult != null
                                && importResult
                                    .addTMTextUnitCurrentVariantResult()
                                    .isTmTextUnitCurrentVariantUpdated();
                      }

                      return new ImportReport.ImportReportLine(
                          tu.completionId(),
                          tu.lineageRequestGroupId(),
                          textUnitDTO.getTmTextUnitId(),
                          repositoryLocale.getLocale().getBcp47Tag(),
                          textUnitDTO.getSource(),
                          tu.oldTarget(),
                          textUnitDTO
                              .getTmTextUnitVariantId(), // this should be the old target id, can be
                          // used to distinguish
                          textUnitDTO.getTarget(),
                          importResult == null
                              ? null
                              : importResult
                                  .addTMTextUnitCurrentVariantResult()
                                  .getTmTextUnitCurrentVariant()
                                  .getTmTextUnitVariant()
                                  .getId(),
                          tu.error(),
                          tmTextUnitCurrentVariantUpdated,
                          importResult == null
                              ? null
                              : importResult.tmTextUnitVariantComments().stream()
                                  .map(
                                      c ->
                                          new ImportReport.ImportReportLine.VariantComment(
                                              c.getSeverity().toString(),
                                              c.getType().toString(),
                                              c.getContent()))
                                  .toList());
                    })
                .toList();

        putReportContentLocale(currentTask, bcp47Tag, importReportLines, reportFilenames);
        incrementCounter(metricName("localeRuns"), localeTags.and("result", "completed"));
        meterRegistry.timer(metricName("localeDuration"), localeTags).record(elapsed);
      } catch (RuntimeException e) {
        incrementCounter(metricName("localeRuns"), localeTags.and("result", "failed"));
        meterRegistry
            .timer(metricName("localeDuration"), localeTags)
            .record(stopwatchForLocale.elapsed());
        throw e;
      }
    }

    putReportContent(currentTask, reportFilenames);

    logger.info(
        "Done with AI Translation (no batch) for repository: {}, total time: {}",
        repository.getName(),
        stopwatchForTotal);
    ResponsesUsageTotals runUsageTotals =
        new ResponsesUsageTotals(
            runInputTokens, runCachedInputTokens, runOutputTokens, runReasoningTokens);
    return new AiTranslateRunTotals(
        runUsageTotals.inputTokens(),
        runUsageTotals.cachedInputTokens(),
        runUsageTotals.outputTokens(),
        runUsageTotals.reasoningTokens(),
        estimateCostUsd(runUsageTotals));
  }

  void putReportContent(PollableTask currentTask, List<String> reportFilenames) {
    logger.debug("Put report content for id: {}", currentTask.getId());
    // DatabaseBlobStorage keeps report bytes in mblob; use external blob storage for longer
    // retention instead of making these high-cardinality reports permanent DB rows.
    structuredBlobStorage.put(
        AI_TRANSLATE_NO_BATCH_OUTPUT,
        getReportFilename(currentTask.getId()),
        objectMapper.writeValueAsStringUnchecked(new ReportContent(reportFilenames)),
        aiTranslateConfigurationProperties.getNoBatch().getOutputRetention());
  }

  public record ReportContent(List<String> reportLocaleUrls) {}

  void putReportContentLocale(
      PollableTask currentTask,
      String bcp47Tag,
      List<ImportReport.ImportReportLine> importReportLines,
      List<String> reportFilenames) {
    logger.debug(
        "Put report locale content for id: {} and locale: {}", currentTask.getId(), bcp47Tag);
    String filename = getReportLocaleFilename(currentTask.getId(), bcp47Tag);
    structuredBlobStorage.put(
        AI_TRANSLATE_NO_BATCH_OUTPUT,
        filename,
        objectMapper.writeValueAsStringUnchecked(importReportLines),
        aiTranslateConfigurationProperties.getNoBatch().getOutputRetention());
    reportFilenames.add(filename);
  }

  public ReportContent getReportContent(long pollableTaskId) {
    logger.debug("Get report content for id: {}", pollableTaskId);
    String reportContentAsJson = getReportBlob(getReportFilename(pollableTaskId)).get();
    return objectMapper.readValueUnchecked(reportContentAsJson, ReportContent.class);
  }

  public String getReportContentLocale(long pollableTaskId, String bcp47Tag) {
    logger.debug("Get report locale content for id: {} and locale: {}", pollableTaskId, bcp47Tag);
    return getReportBlob(getReportLocaleFilename(pollableTaskId, bcp47Tag)).get();
  }

  private Optional<String> getReportBlob(String filename) {
    return structuredBlobStorage
        .getString(AI_TRANSLATE_NO_BATCH_OUTPUT, filename)
        .or(() -> structuredBlobStorage.getString(AI_TRANSALATE_NO_BATCH_OUTPUT, filename));
  }

  static String getReportFilename(long pollableTaskId) {
    return "%s/report".formatted(pollableTaskId);
  }

  static String getReportLocaleFilename(long pollableTaskId, String bcp47Tag) {
    return "%s/locale/%s".formatted(pollableTaskId, bcp47Tag);
  }

  private String createNoBatchLineageAttempts(
      Long pollableTaskId,
      Long localeId,
      String translateType,
      String model,
      ResponsesRequest responsesRequest,
      List<TextUnitDTO> textUnitDTOs) {
    if (pollableTaskId == null
        || localeId == null
        || responsesRequest == null
        || textUnitDTOs == null
        || textUnitDTOs.isEmpty()) {
      return null;
    }

    String requestGroupId = UUID.randomUUID().toString();
    String requestPromptFingerprint = promptFingerprint(responsesRequest.instructions());
    String requestReasoningEffort =
        responsesRequest.reasoning() == null ? null : responsesRequest.reasoning().effort();
    String requestTextVerbosity =
        responsesRequest.text() == null ? null : responsesRequest.text().verbosity();
    try {
      String requestPayloadBlobName =
          aiTranslateTextUnitAttemptService.putPayloadBlob(
              pollableTaskId,
              requestGroupId,
              "request.json",
              objectMapper.writeValueAsStringUnchecked(responsesRequest));
      aiTranslateTextUnitAttemptService.createNoBatchAttempts(
          pollableTaskId,
          textUnitDTOs.stream()
              .map(
                  textUnitDTO ->
                      new NoBatchAttemptRequest(
                          textUnitDTO.getTmTextUnitId(),
                          localeId,
                          requestGroupId,
                          translateType,
                          model,
                          requestPromptFingerprint,
                          requestReasoningEffort,
                          requestTextVerbosity,
                          requestPayloadBlobName))
              .toList());
      return requestGroupId;
    } catch (RuntimeException e) {
      logger.warn(
          "Failed to store AI translate request lineage for pollable task: {}", pollableTaskId, e);
      return null;
    }
  }

  private String putNoBatchResponseLineageBlob(
      Long pollableTaskId, String requestGroupId, ResponsesResponse responsesResponse) {
    if (pollableTaskId == null || requestGroupId == null || responsesResponse == null) {
      return null;
    }

    try {
      return aiTranslateTextUnitAttemptService.putPayloadBlob(
          pollableTaskId,
          requestGroupId,
          "response.json",
          objectMapper.writeValueAsStringUnchecked(responsesResponse));
    } catch (RuntimeException e) {
      logger.warn(
          "Failed to store AI translate response lineage for pollable task: {}", pollableTaskId, e);
      return null;
    }
  }

  private void markNoBatchLineageResponded(
      Long pollableTaskId,
      String requestGroupId,
      String completionId,
      String responsePayloadBlobName) {
    if (pollableTaskId == null || requestGroupId == null) {
      return;
    }

    try {
      aiTranslateTextUnitAttemptService.markNoBatchResponded(
          pollableTaskId, requestGroupId, completionId, responsePayloadBlobName);
    } catch (RuntimeException e) {
      logger.warn(
          "Failed to mark AI translate lineage as responded for pollable task: {}",
          pollableTaskId,
          e);
    }
  }

  private void markNoBatchLineageFailed(
      Long pollableTaskId,
      String requestGroupId,
      String completionId,
      String responsePayloadBlobName,
      String errorMessage) {
    if (pollableTaskId == null || requestGroupId == null) {
      return;
    }

    try {
      aiTranslateTextUnitAttemptService.markNoBatchFailed(
          pollableTaskId, requestGroupId, completionId, responsePayloadBlobName, errorMessage);
    } catch (RuntimeException e) {
      logger.warn(
          "Failed to mark AI translate lineage as failed for pollable task: {}", pollableTaskId, e);
    }
  }

  private void markNoBatchLineageImported(
      Long pollableTaskId,
      Map<Long, ImportResult> importResultByTmTextUnitId,
      List<TextUnitDTOWithVariantCommentOrError> textUnitDTOWithVariantCommentOrErrors) {
    if (pollableTaskId == null
        || importResultByTmTextUnitId == null
        || importResultByTmTextUnitId.isEmpty()
        || textUnitDTOWithVariantCommentOrErrors == null
        || textUnitDTOWithVariantCommentOrErrors.isEmpty()) {
      return;
    }

    List<NoBatchImportedVariant> importedVariants =
        textUnitDTOWithVariantCommentOrErrors.stream()
            .filter(t -> t.lineageRequestGroupId() != null)
            .filter(t -> t.error() == null)
            .filter(t -> t.textUnitDTOWithVariantComment() != null)
            .map(
                t -> {
                  TextUnitDTO textUnitDTO = t.textUnitDTOWithVariantComment().textUnitDTO();
                  ImportResult importResult =
                      importResultByTmTextUnitId.get(textUnitDTO.getTmTextUnitId());
                  if (importResult == null) {
                    return null;
                  }

                  Long tmTextUnitVariantId =
                      importResult
                          .addTMTextUnitCurrentVariantResult()
                          .getTmTextUnitCurrentVariant()
                          .getTmTextUnitVariant()
                          .getId();
                  return new NoBatchImportedVariant(
                      t.lineageRequestGroupId(),
                      textUnitDTO.getTmTextUnitId(),
                      tmTextUnitVariantId);
                })
            .filter(Objects::nonNull)
            .toList();
    if (importedVariants.isEmpty()) {
      return;
    }

    try {
      aiTranslateTextUnitAttemptService.markNoBatchImported(pollableTaskId, importedVariants);
    } catch (RuntimeException e) {
      logger.warn(
          "Failed to mark AI translate lineage as imported for pollable task: {}",
          pollableTaskId,
          e);
    }
  }

  record ImportReport(List<ImportReportLine> lines) {
    record ImportReportLine(
        String completionId,
        String lineageRequestGroupId,
        long tmTexUnitId,
        String locale,
        String source,
        String oldTarget,
        Long oldTargetTmTextUnitVariantId,
        String newTarget,
        Long newTargetTmTextUnitVariantId,
        String error,
        boolean tmTextUnitCurrentVariantUpdated,
        List<VariantComment> variantComments) {
      record VariantComment(String severity, String type, String content) {}
    }
  }

  private GlossaryTrie getGlossaryTrieForLocale(
      Repository repository,
      String bcp47Tag,
      String glossaryName,
      String termSource,
      String termSourceDescription,
      String termTarget,
      String termTargetDescription,
      boolean termDoNotTranslate,
      boolean termCaseSensitive) {
    Stopwatch stopwatchForGlossary = Stopwatch.createStarted();
    GlossaryTrie glossaryTrie = null;
    if (glossaryName != null) {
      logger.debug("Loading the glossary: {} for locale: {}", glossaryName, bcp47Tag);
      glossaryTrie = glossaryService.loadGlossaryTrieForLocale(glossaryName, bcp47Tag);
      logger.info(
          "Loaded the glossary: {} for locale: {} in {}.",
          glossaryName,
          bcp47Tag,
          stopwatchForGlossary.elapsed());
    } else if (termSource != null) {
      logger.debug("Loading the glossary from term: {} for locale: {}", termSource, bcp47Tag);
      glossaryTrie = new GlossaryTrie();
      glossaryTrie.addTerm(
          new GlossaryService.GlossaryTerm(
              0L,
              null,
              null,
              termSource,
              termSource,
              termSourceDescription,
              null,
              null,
              null,
              null,
              null,
              null,
              termTarget,
              termTargetDescription,
              termDoNotTranslate,
              termCaseSensitive,
              List.of()));
      logger.info(
          "Loaded the glossary from term: {} for locale: {} in {}.",
          termSource,
          bcp47Tag,
          stopwatchForGlossary.elapsed());
    } else {
      logger.debug(
          "Loading repository-linked glossaries for repository: {} and locale: {}",
          repository.getName(),
          bcp47Tag);
      glossaryTrie = glossaryService.loadLinkedGlossaryTrieForLocale(repository.getId(), bcp47Tag);
      if (glossaryTrie == null) {
        logger.info(
            "No glossary to load for repository: {} and locale: {}",
            repository.getName(),
            bcp47Tag);
      } else {
        logger.info(
            "Loaded repository-linked glossaries for repository: {} and locale: {} in {}.",
            repository.getName(),
            bcp47Tag,
            stopwatchForGlossary.elapsed());
      }
    }
    return glossaryTrie;
  }

  public AiTranslateRunTotals aiTranslateBatch(
      AiTranslateInput aiTranslateInput, PollableTask currentTask) throws AiTranslateException {

    try {
      AiTranslateLegacyBatchService.LegacyBatchCreationResult batchCreationResult =
          aiTranslateLegacyBatchService.createBatches(aiTranslateInput);

      PollableFuture<AiTranslateBatchesImportOutput> aiTranslateBatchesImportOutputPollableFuture =
          aiTranslateBatchesImportAsync(
              new AiTranslateBatchesImportInput(
                  batchCreationResult.createdBatches(),
                  batchCreationResult.skippedLocales(),
                  batchCreationResult.batchCreationErrors(),
                  List.of(),
                  Map.of(),
                  0,
                  aiTranslateInput.translateType(),
                  aiTranslateInput.importStatus()),
              currentTask);

      logger.info(
          "Schedule AiTranslateBatchesImportJob, id: {}",
          aiTranslateBatchesImportOutputPollableFuture.getPollableTask().getId());
      return new AiTranslateRunTotals(0L, 0L, 0L, 0L, BigDecimal.ZERO.setScale(6));

    } catch (OpenAIClient.OpenAIClientResponseException openAIClientResponseException) {
      logger.error(
          "Failed to ai translate: %s".formatted(openAIClientResponseException),
          openAIClientResponseException);
      throw new AiTranslateException(openAIClientResponseException);
    }
  }

  private Set<RepositoryLocale> getFilteredRepositoryLocales(
      AiTranslateInput aiTranslateInput, Repository repository) {
    return repositoryService.getRepositoryLocalesWithoutRootLocale(repository).stream()
        .filter(
            rl ->
                aiTranslateInput.targetBcp47tags == null
                    || aiTranslateInput.targetBcp47tags.contains(rl.getLocale().getBcp47Tag()))
        .collect(Collectors.toSet());
  }

  record TextUnitDTOWithVariantCommentOrError(
      String completionId,
      TextUnitDTOWithVariantComment textUnitDTOWithVariantComment,
      String oldTarget,
      String error,
      String lineageRequestGroupId) {}

  private TextUnitDTOWithVariantCommentOrError prepareWithIntegrityRepair(
      ResponsesResponse response,
      TextUnitsByScreenshotWithResponsesResponse original,
      AiTranslateType type,
      Status status,
      TextUnitDTO unit,
      Object output,
      PollableTask task,
      Long localeId,
      String locale,
      Tags requestTags,
      List<CompletableFuture<ResponsesResponse>> repairResponses) {
    boolean messageFormatValidationEnabled =
        aiTranslateConfigurationProperties.isMessageFormatValidationEnabled();
    String target =
        AiTranslateTargetAutoFix.fixTarget(
            unit.getSource(), type.getTargetWithMetadata(unit.getTmTextUnitId(), output).target());
    TranslationIntegrityEvaluation evaluation;
    try {
      evaluation = evaluateMessageFormat(unit, target, locale, messageFormatValidationEnabled);
    } catch (RuntimeException e) {
      String error =
          "Could not validate AI translation for tmTextUnitId "
              + unit.getTmTextUnitId()
              + ": "
              + e.getMessage();
      markTextUnitValidationFailed(task.getId(), original.lineageRequestGroupId(), unit, error);
      return validationFailure(response.id(), unit, original.lineageRequestGroupId(), error);
    }
    if (!AiTranslateCandidateValidation.rejected(evaluation)) {
      return prepareForTextUnitDTOForImport(
          response.id(),
          type,
          status,
          unit,
          output,
          original.lineageRequestGroupId(),
          locale,
          messageFormatValidationEnabled);
    }
    String failure =
        "AI translation integrity: " + AiTranslateCandidateValidation.describe(evaluation);
    markTextUnitValidationFailed(task.getId(), original.lineageRequestGroupId(), unit, failure);
    if (!AiTranslateCandidateValidation.repairable(evaluation)) {
      return validationFailure(response.id(), unit, original.lineageRequestGroupId(), failure);
    }

    // One additional request for this string. The repaired output goes through the same gates.
    ResponsesRequest repairRequest =
        buildRepairRequest(original.responsesRequest(), type, unit, target, evaluation);
    String repairGroupId =
        createNoBatchLineageAttempts(
            task.getId(),
            localeId,
            type.name(),
            repairRequest.model(),
            repairRequest,
            List.of(unit));
    String repairResponseBlob = null;
    ResponsesResponse repairResponse = null;
    Stopwatch stopwatch = Stopwatch.createStarted();
    incrementCounter(metricName("integrityRepairRequests"), requestTags);
    noBatchRequestsInFlight.incrementAndGet();
    try {
      CompletableFuture<ResponsesResponse> future =
          openAIClientPool.submit(
              client ->
                  client.getResponses(
                      repairRequest, Duration.ofSeconds(original.timeoutSeconds())));
      repairResponses.add(future);
      repairResponse = future.join();
      repairResponseBlob =
          putNoBatchResponseLineageBlob(task.getId(), repairGroupId, repairResponse);
      Object repairedOutput = parseResponse(objectMapper, type, List.of(unit), repairResponse);
      TextUnitDTOWithVariantCommentOrError prepared =
          prepareForTextUnitDTOForImport(
              repairResponse.id(),
              type,
              status,
              unit,
              repairedOutput,
              repairGroupId,
              locale,
              messageFormatValidationEnabled);
      if (prepared.error() != null) {
        markNoBatchLineageFailed(
            task.getId(), repairGroupId, repairResponse.id(), repairResponseBlob, prepared.error());
        incrementCounter(
            metricName("integrityRepairResults"), requestTags.and("result", "rejected"));
      } else {
        markNoBatchLineageResponded(
            task.getId(), repairGroupId, repairResponse.id(), repairResponseBlob);
        incrementCounter(
            metricName("integrityRepairResults"), requestTags.and("result", "accepted"));
      }
      return prepared;
    } catch (RuntimeException e) {
      String error =
          "AI translation repair failed for tmTextUnitId "
              + unit.getTmTextUnitId()
              + ": "
              + e.getMessage();
      markNoBatchLineageFailed(
          task.getId(),
          repairGroupId,
          repairResponse == null ? null : repairResponse.id(),
          repairResponseBlob,
          error);
      incrementProviderFailureCounter(requestTags, e);
      incrementCounter(metricName("integrityRepairResults"), requestTags.and("result", "failed"));
      return validationFailure(
          repairResponse == null ? response.id() : repairResponse.id(), unit, repairGroupId, error);
    } finally {
      noBatchRequestsInFlight.decrementAndGet();
      meterRegistry
          .timer(metricName("integrityRepairDuration"), requestTags)
          .record(stopwatch.elapsed());
    }
  }

  ResponsesRequest buildRepairRequest(
      ResponsesRequest original,
      AiTranslateType type,
      TextUnitDTO unit,
      String target,
      TranslationIntegrityEvaluation evaluation) {
    return buildRepairRequest(objectMapper, original, type, unit, target, evaluation);
  }

  static ResponsesRequest buildRepairRequest(
      ObjectMapper objectMapper,
      ResponsesRequest original,
      AiTranslateType type,
      TextUnitDTO unit,
      String target,
      TranslationIntegrityEvaluation evaluation) {
    List<ResponsesRequest.InputMessage> inputs = new ArrayList<>(original.input());
    if (type.supportsMultipleTextUnits()) {
      String originalJson =
          ((ResponsesRequest.InputMessage.Text) inputs.getFirst().content().getFirst()).text();
      var originalInput = objectMapper.readTreeUnchecked(originalJson);
      Object repairInput;
      if (type == AiTranslateType.TARGET_ONLY_DOCUMENT_V1 && originalInput.has("document")) {
        var input =
            objectMapper.convertValue(
                originalInput, AiTranslateDocumentRequest.CompletionDocumentInput.class);
        if (!input.selectedTextUnitIds().contains(unit.getTmTextUnitId())) {
          throw new IllegalArgumentException("Repair requires an originally selected text unit");
        }
        repairInput =
            new AiTranslateDocumentRequest.CompletionDocumentInput(
                input.locale(), List.of(unit.getTmTextUnitId()), input.document());
      } else {
        CompletionMultiTextUnitInput input =
            objectMapper.convertValue(originalInput, CompletionMultiTextUnitInput.class);
        List<TextUnit> requested =
            input.textUnitsToTranslate().stream()
                .filter(t -> t.tmTextUnitId().equals(unit.getTmTextUnitId()))
                .toList();
        if (requested.size() != 1) {
          throw new IllegalArgumentException("Repair requires exactly one original text unit");
        }
        repairInput = new CompletionMultiTextUnitInput(input.locale(), requested);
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
                        new BatchRepairCandidate(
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

  private void markTextUnitValidationFailed(
      Long taskId, String groupId, TextUnitDTO unit, String error) {
    try {
      aiTranslateTextUnitAttemptService.markNoBatchTextUnitFailed(
          taskId, groupId, unit.getTmTextUnitId(), error);
    } catch (RuntimeException e) {
      logger.warn(
          "Failed to store AI translation validation failure for text unit {}",
          unit.getTmTextUnitId(),
          e);
    }
  }

  private static TextUnitDTOWithVariantCommentOrError validationFailure(
      String completionId, TextUnitDTO unit, String groupId, String error) {
    return new TextUnitDTOWithVariantCommentOrError(
        completionId,
        new TextUnitDTOWithVariantComment(unit, null),
        unit.getTarget(),
        error,
        groupId);
  }

  record BatchRepairCandidate(
      long tmTextUnitId, String target, List<TranslationIntegrityDiagnostic> diagnostics) {}

  record BatchImportResult(List<String> errors, List<BatchRepairCandidate> repairs) {}

  static Object parseResponse(
      ObjectMapper objectMapper,
      AiTranslateType type,
      List<TextUnitDTO> selected,
      ResponsesResponse response) {
    validateResponseCompleted(response);
    Object output =
        objectMapper.readValueUnchecked(response.outputText(), type.getOutputJsonSchemaClass());
    validateCompletionOutput(type, selected, output);
    return output;
  }

  static void validateResponseCompleted(ResponsesResponse response) {
    if (!"completed".equals(response.status())
        || response.error() != null
        || response.incompleteDetails() != null) {
      throw new IllegalArgumentException("AI translation response did not complete successfully");
    }
  }

  static void validateCompletionOutput(
      AiTranslateType type, List<TextUnitDTO> requestedTextUnits, Object completionOutput) {
    type.validateCompletionOutput(
        requestedTextUnits.stream().map(TextUnitDTO::getTmTextUnitId).toList(), completionOutput);
    for (TextUnitDTO textUnit : requestedTextUnits) {
      if (completionOutput instanceof AiTranslateType.CompletionOutput reviewedOutput
          && !Objects.equals(textUnit.getSource(), reviewedOutput.source())) {
        throw new IllegalArgumentException(
            "Translation output does not match the requested source");
      }
      AiTranslateType.TargetWithMetadata target =
          type.getTargetWithMetadata(textUnit.getTmTextUnitId(), completionOutput);
      String fixedTarget =
          AiTranslateTargetAutoFix.fixTarget(textUnit.getSource(), target.target());
      if (fixedTarget == null
          || (isBlankTranslation(fixedTarget) && !isBlankTranslation(textUnit.getSource()))) {
        throw new IllegalArgumentException(
            "AI translation returned an empty target for tmTextUnitId: "
                + textUnit.getTmTextUnitId());
      }
    }
  }

  BatchImportResult importBatchForRepair(
      RetrieveBatchResponse retrieveBatchResponse,
      AiTranslateType aiTranslateType,
      Status importStatus,
      PollableTask currentTask) {
    logger.info("Importing batch: {}", retrieveBatchResponse.id());
    boolean messageFormatValidationEnabled =
        aiTranslateConfigurationProperties.isMessageFormatValidationEnabled();

    String textUnitDTOsBlobId =
        retrieveBatchResponse.metadata().get(METADATA__TEXT_UNIT_DTOS__BLOB_ID);

    logger.info("Trying to load textUnitDTOs from blob: {}", textUnitDTOsBlobId);
    AiTranslateBlobStorage aiTranslateBlobStorage =
        structuredBlobStorage
            .getString(AI_TRANSLATE_WS, textUnitDTOsBlobId)
            .map(s -> objectMapper.readValueUnchecked(s, AiTranslateBlobStorage.class))
            .orElseThrow(
                () ->
                    new RuntimeException(
                        "There must be an entry for textUnitDTOsBlobId: " + textUnitDTOsBlobId));

    Map<Long, TextUnitDTO> tmTextUnitIdToTextUnitDTOs =
        aiTranslateBlobStorage.textUnitDTOWithVariantComments().stream()
            .collect(
                toMap(
                    t -> t.textUnitDTO().getTmTextUnitId(),
                    TextUnitDTOWithVariantComments::textUnitDTO));

    DownloadFileContentResponse downloadFileContentResponse =
        getOpenAIClient()
            .downloadFileContent(
                new DownloadFileContentRequest(retrieveBatchResponse.outputFileId()));

    Set<Long> requestedIds = batchRepairService.getRequestedTextUnitIds(retrieveBatchResponse);
    if (!tmTextUnitIdToTextUnitDTOs.keySet().containsAll(requestedIds)) {
      throw new IllegalArgumentException("Batch request does not match its source snapshot");
    }
    List<ChatCompletionResponseBatchFileLine> responseLines =
        downloadFileContentResponse
            .content()
            .lines()
            .filter(line -> !line.isBlank())
            .map(
                line ->
                    objectMapper.readValueUnchecked(
                        line, ChatCompletionResponseBatchFileLine.class))
            .toList();
    Set<Long> seenIds = new HashSet<>();
    for (ChatCompletionResponseBatchFileLine line : responseLines) {
      Long id = Long.valueOf(line.customId());
      if (!requestedIds.contains(id) || !seenIds.add(id)) {
        throw new IllegalArgumentException(
            "Batch response has an unrequested or duplicate text unit id: " + id);
      }
    }
    List<BatchRepairCandidate> repairs = new ArrayList<>();
    List<TextUnitDTOWithVariantCommentOrError> forImport =
        responseLines.stream()
            .map(
                chatCompletionResponseBatchFileLine -> {
                  if (chatCompletionResponseBatchFileLine.response() == null
                      || chatCompletionResponseBatchFileLine.response().statusCode() != 200) {
                    String errorMessage =
                        "Response batch file line failed: " + chatCompletionResponseBatchFileLine;
                    logger.debug(errorMessage);
                    return new TextUnitDTOWithVariantCommentOrError(
                        null, null, null, errorMessage, null);
                  }

                  TextUnitDTO textUnitDTO =
                      tmTextUnitIdToTextUnitDTOs.get(
                          Long.valueOf(chatCompletionResponseBatchFileLine.customId()));

                  if (textUnitDTO == null) {
                    return new TextUnitDTOWithVariantCommentOrError(
                        null,
                        null,
                        null,
                        "Batch response contains an unrequested text unit id",
                        null);
                  }

                  Object completionOutput;
                  try {
                    ChatCompletionsResponse.Choice choice =
                        chatCompletionResponseBatchFileLine
                            .response()
                            .chatCompletionsResponse()
                            .choices()
                            .getFirst();
                    if (!"stop".equals(choice.finishReason())) {
                      throw new IllegalArgumentException(
                          "AI translation response did not complete successfully");
                    }
                    completionOutput =
                        objectMapper.readValueUnchecked(
                            choice.message().content(), aiTranslateType.getOutputJsonSchemaClass());
                    validateCompletionOutput(
                        aiTranslateType, List.of(textUnitDTO), completionOutput);
                    String target =
                        AiTranslateTargetAutoFix.fixTarget(
                            textUnitDTO.getSource(),
                            aiTranslateType
                                .getTargetWithMetadata(
                                    textUnitDTO.getTmTextUnitId(), completionOutput)
                                .target());
                    TranslationIntegrityEvaluation evaluation =
                        evaluateMessageFormat(
                            textUnitDTO,
                            target,
                            textUnitDTO.getTargetLocale(),
                            messageFormatValidationEnabled);
                    if (AiTranslateCandidateValidation.rejected(evaluation)) {
                      if (AiTranslateCandidateValidation.repairable(evaluation)
                          && !AiTranslateBatchRepairService.isRepairBatch(retrieveBatchResponse)) {
                        repairs.add(
                            new BatchRepairCandidate(
                                textUnitDTO.getTmTextUnitId(),
                                target,
                                AiTranslateCandidateValidation.targetErrors(evaluation)));
                      }
                      return validationFailure(
                          chatCompletionResponseBatchFileLine.id(),
                          textUnitDTO,
                          null,
                          "AI translation integrity for tmTextUnitId "
                              + textUnitDTO.getTmTextUnitId()
                              + ": "
                              + AiTranslateCandidateValidation.describe(evaluation));
                    }
                  } catch (RuntimeException e) {
                    String errorMessage =
                        "Invalid AI translation response: %s".formatted(e.getMessage());
                    logger.debug(errorMessage, e);
                    return new TextUnitDTOWithVariantCommentOrError(
                        null,
                        new TextUnitDTOWithVariantComment(textUnitDTO, null),
                        textUnitDTO.getTarget(),
                        errorMessage,
                        null);
                  }

                  return prepareForTextUnitDTOForImport(
                      chatCompletionResponseBatchFileLine.id(),
                      aiTranslateType,
                      importStatus,
                      textUnitDTO,
                      completionOutput,
                      null,
                      messageFormatValidationEnabled);
                })
            .toList();

    textUnitBatchImporterService.importTextUnitsWithVariantComment(
        forImport.stream()
            .filter(t -> t.error() == null)
            .map(TextUnitDTOWithVariantCommentOrError::textUnitDTOWithVariantComment)
            .toList(),
        TextUnitBatchImporterService.IntegrityChecksType
            .KEEP_STATUS_IF_SAME_TARGET_AND_NOT_INCLUDED,
        ALWAYS_IMPORT,
        textUnitBatchImporterService.contextForPollableTask(
            currentTask,
            BulkImportLineageService.SOURCE_AI_TRANSLATE,
            BulkImportLineageService.AI_TRANSLATE_IDENTITY));

    Set<Long> repairIds =
        repairs.stream().map(BatchRepairCandidate::tmTextUnitId).collect(Collectors.toSet());
    List<String> errors =
        new ArrayList<>(
            forImport.stream()
                .filter(t -> t.error() != null)
                .filter(
                    t ->
                        t.textUnitDTOWithVariantComment() == null
                            || !repairIds.contains(
                                t.textUnitDTOWithVariantComment().textUnitDTO().getTmTextUnitId()))
                .map(TextUnitDTOWithVariantCommentOrError::error)
                .toList());
    requestedIds.stream()
        .filter(id -> !seenIds.contains(id))
        .forEach(id -> errors.add("Batch response missing tmTextUnitId: " + id));
    return new BatchImportResult(List.copyOf(errors), List.copyOf(repairs));
  }

  static TextUnitDTOWithVariantCommentOrError prepareForTextUnitDTOForImport(
      String completionId,
      AiTranslateType aiTranslateType,
      Status importStatus,
      TextUnitDTO textUnitDTO,
      Object completionOutput,
      String lineageRequestGroupId,
      boolean messageFormatValidationEnabled) {
    return prepareForTextUnitDTOForImport(
        completionId,
        aiTranslateType,
        importStatus,
        textUnitDTO,
        completionOutput,
        lineageRequestGroupId,
        textUnitDTO.getTargetLocale(),
        messageFormatValidationEnabled);
  }

  private static TextUnitDTOWithVariantCommentOrError prepareForTextUnitDTOForImport(
      String completionId,
      AiTranslateType aiTranslateType,
      Status importStatus,
      TextUnitDTO textUnitDTO,
      Object completionOutput,
      String lineageRequestGroupId,
      String targetLocale,
      boolean messageFormatValidationEnabled) {

    String oldTarget = textUnitDTO.getTarget();

    AiTranslateType.TargetWithMetadata targetWithMetadata =
        aiTranslateType.getTargetWithMetadata(textUnitDTO.getTmTextUnitId(), completionOutput);

    if (targetWithMetadata == null) {
      logger.error(
          "Cannot find the target for tmTextUnitId: {} is missing in map: {}",
          textUnitDTO.getTmTextUnitId(),
          completionOutput);
      return new TextUnitDTOWithVariantCommentOrError(
          completionId,
          new TextUnitDTOWithVariantComment(textUnitDTO, null),
          oldTarget,
          "Cannot find the target for tmTextUnitId: %s".formatted(textUnitDTO.getTmTextUnitId()),
          lineageRequestGroupId);
    }

    String newTarget =
        AiTranslateTargetAutoFix.fixTarget(textUnitDTO.getSource(), targetWithMetadata.target());
    if (newTarget == null
        || (isBlankTranslation(newTarget) && !isBlankTranslation(textUnitDTO.getSource()))) {
      return new TextUnitDTOWithVariantCommentOrError(
          completionId,
          new TextUnitDTOWithVariantComment(textUnitDTO, null),
          oldTarget,
          "AI translation returned an empty target for tmTextUnitId: %s"
              .formatted(textUnitDTO.getTmTextUnitId()),
          lineageRequestGroupId);
    }

    TranslationIntegrityEvaluation evaluation =
        evaluateMessageFormat(textUnitDTO, newTarget, targetLocale, messageFormatValidationEnabled);
    if (AiTranslateCandidateValidation.rejected(evaluation)) {
      return validationFailure(
          completionId,
          textUnitDTO,
          lineageRequestGroupId,
          "AI translation integrity: " + AiTranslateCandidateValidation.describe(evaluation));
    }

    textUnitDTO.setStatus(importStatus);
    textUnitDTO.setTarget(newTarget);
    textUnitDTO.setTranslatorIdentity(BulkImportLineageService.AI_TRANSLATE_IDENTITY);
    textUnitDTO.setReviewerIdentity(BulkImportLineageService.NOT_REVIEWED_IDENTITY);
    // Reset target comment if this translation has its own comment. Do not carry over the previous
    // comment.
    textUnitDTO.setTargetComment(null);

    TMTextUnitVariantComment tmTextUnitVariantComment = new TMTextUnitVariantComment();
    tmTextUnitVariantComment.setType(TMTextUnitVariantComment.Type.AI_TRANSLATE);
    tmTextUnitVariantComment.setSeverity(TMTextUnitVariantComment.Severity.INFO);
    String comment = targetWithMetadata.targetComment();
    if (!evaluation.diagnostics().isEmpty()) {
      tmTextUnitVariantComment.setSeverity(TMTextUnitVariantComment.Severity.WARNING);
      comment =
          (comment == null || comment.isBlank() ? "" : comment + "\n\n")
              + "MessageFormat review findings:\n"
              + AiTranslateCandidateValidation.describe(evaluation);
    }
    tmTextUnitVariantComment.setContent(comment);

    return new TextUnitDTOWithVariantCommentOrError(
        completionId,
        new TextUnitDTOWithVariantComment(textUnitDTO, tmTextUnitVariantComment),
        oldTarget,
        null,
        lineageRequestGroupId);
  }

  static TranslationIntegrityEvaluation evaluateMessageFormat(
      TextUnitDTO textUnit, String target, String locale, boolean enabled) {
    return enabled
        ? AiTranslateCandidateValidation.evaluate(textUnit, target, locale)
        : TranslationIntegrityEvaluation.pass();
  }

  private static boolean isBlankTranslation(String value) {
    return value == null
        || value.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c));
  }

  @Pollable(message = "AiTranslateService Retry import for job id: {id}")
  public PollableFuture<Void> retryImport(
      @MsgArg(name = "id") long childPollableTaskId,
      boolean resume,
      @InjectCurrentTask PollableTask currentTask) {
    PollableTask childPollableTask = pollableTaskService.getPollableTask(childPollableTaskId);

    AiTranslateBatchesImportInput aiTranslateBatchesImportInput =
        pollableTaskBlobStorage.getInput(childPollableTaskId, AiTranslateBatchesImportInput.class);

    AiTranslateBatchesImportInput aiTranslateBatchesImportInput0 =
        new AiTranslateBatchesImportInput(
            aiTranslateBatchesImportInput.createBatchResponses(),
            aiTranslateBatchesImportInput.skippedLocales(),
            aiTranslateBatchesImportInput.batchCreationErrors(),
            resume ? aiTranslateBatchesImportInput.processed() : List.of(),
            resume ? aiTranslateBatchesImportInput.failedImport() : Map.of(),
            0,
            aiTranslateBatchesImportInput.translateType(),
            aiTranslateBatchesImportInput.importStatus());

    PollableFuture<AiTranslateBatchesImportOutput> aiTranslateBatchesImportOutputPollableFuture =
        aiTranslateBatchesImportAsync(aiTranslateBatchesImportInput0, currentTask);
    logger.info(
        "[task id: {}] Retrying to import from child id: {} (parent: {}), new job created with pollable task id: {}",
        currentTask.getId(),
        childPollableTask.getId(),
        childPollableTask.getParentTask().getId(),
        aiTranslateBatchesImportOutputPollableFuture.getPollableTask().getId());

    return new PollableFutureTaskResult<>();
  }

  private List<TextUnitDTOWithVariantComments> getTextUnitDTOS(
      Repository repository,
      int sourceTextMaxCountPerLocale,
      List<Long> tmTextUnitIds,
      RepositoryLocale repositoryLocale,
      StatusFilter statusFilter) {
    logger.debug(
        "Get untranslated strings for locale: '{}' in repository: '{}'",
        repositoryLocale.getLocale().getBcp47Tag(),
        repository.getName());

    TextUnitSearcherParameters textUnitSearcherParameters = new TextUnitSearcherParameters();
    textUnitSearcherParameters.setRepositoryIds(repository.getId());
    textUnitSearcherParameters.setStatusFilter(statusFilter);
    textUnitSearcherParameters.setLocaleId(repositoryLocale.getLocale().getId());
    textUnitSearcherParameters.setUsedFilter(UsedFilter.USED);

    if (tmTextUnitIds != null) {
      logger.debug(
          "Using tmTextUnitIds: {} for ai translate repository: {}",
          tmTextUnitIds,
          repository.getName());
      textUnitSearcherParameters.setTmTextUnitIds(tmTextUnitIds);
    } else {
      textUnitSearcherParameters.setLimit(sourceTextMaxCountPerLocale);
    }

    List<TextUnitDTO> textUnitDTOS = textUnitSearcher.search(textUnitSearcherParameters);
    List<Long> tmTextUnitVariantIds =
        textUnitDTOS.stream()
            .map(TextUnitDTO::getTmTextUnitVariantId)
            .filter(Objects::nonNull)
            .toList();

    logger.debug("Getting TMTextUnitVariant for: {} text units", tmTextUnitVariantIds.size());
    Map<Long, Set<TMTextUnitVariantComment>> variantMap =
        tmTextUnitVariantRepository.findAllByIdIn(tmTextUnitVariantIds).stream()
            .collect(
                toMap(TMTextUnitVariant::getId, TMTextUnitVariant::getTmTextUnitVariantComments));

    List<TextUnitDTOWithVariantComments> textUnitDTOWithVariantComments =
        textUnitDTOS.stream()
            .map(
                textUnitDTO ->
                    new TextUnitDTOWithVariantComments(
                        textUnitDTO, variantMap.get(textUnitDTO.getTmTextUnitVariantId())))
            .toList();

    return textUnitDTOWithVariantComments;
  }

  record TextUnitDTOWithVariantComments(
      TextUnitDTO textUnitDTO, Set<TMTextUnitVariantComment> tmTextUnitVariantComments) {}

  record FoundGlossaryTerms(Set<GlossaryService.GlossaryTerm> terms, boolean shouldSkip) {}

  static FoundGlossaryTerms findGlossaryTermsOrSkip(
      GlossaryTrie glossaryTrie,
      boolean glossaryOnlyMatchedTextUnits,
      TextUnitDTOWithVariantComments textUnitDTOWithVariantComments) {

    Stopwatch stopWatchFindTerm = Stopwatch.createStarted();

    Set<GlossaryService.GlossaryTerm> terms = Set.of();
    List<GlossaryService.MatchedGlossaryTerm> matchedTerms = List.of();
    boolean shouldSkip = false;

    if (glossaryTrie != null) {
      matchedTerms =
          glossaryTrie.findMatches(textUnitDTOWithVariantComments.textUnitDTO().getSource());
      terms =
          matchedTerms.stream()
              .filter(match -> match.matchType() != GlossaryService.MatchType.PLURAL_CANDIDATE)
              .map(GlossaryService.MatchedGlossaryTerm::glossaryTerm)
              .collect(Collectors.toCollection(LinkedHashSet::new));
      if (matchedTerms.isEmpty() && glossaryOnlyMatchedTextUnits) {
        logger.debug(
            "Skipping text unit because it contains no glossary term: {}",
            textUnitDTOWithVariantComments.textUnitDTO().getTmTextUnitId());
        shouldSkip = true;
      } else {
        logger.debug(
            "Found glossary term matches for text unit {}: {}",
            textUnitDTOWithVariantComments.textUnitDTO().getTmTextUnitId(),
            matchedTerms);
      }
    }
    logger.debug("Time spent searching for terms: {}", stopWatchFindTerm);

    return new FoundGlossaryTerms(terms, shouldSkip);
  }

  CompletionInput getCompletionInput(
      TextUnitDTOWithVariantComments textUnitDTOWithVariantComments,
      AiTranslateRelatedStringsProvider relatedStringsProvider,
      Set<GlossaryService.GlossaryTerm> glossaryTerms) {
    TextUnitDTO textUnitDTO = textUnitDTOWithVariantComments.textUnitDTO();

    CompletionInput completionInput =
        new CompletionInput(
            textUnitDTO.getTargetLocale(),
            textUnitDTO.getSource(),
            textUnitDTO.getComment(),
            textUnitDTO.getTarget() == null
                ? null
                : new ExistingTarget(
                    textUnitDTO.getTarget(),
                    getTargetComment(textUnitDTO),
                    !textUnitDTO.isIncludedInLocalizedFile(),
                    textUnitDTOWithVariantComments.tmTextUnitVariantComments().stream()
                        .filter(
                            tmTextUnitVariantComment ->
                                TMTextUnitVariantComment.Severity.ERROR.equals(
                                    tmTextUnitVariantComment.getSeverity()))
                        .map(TMTextUnitVariantComment::getContent)
                        .toList()),
            glossaryTerms.stream().map(gt -> convertGlossaryTerm(gt)).toList(),
            relatedStringsProvider.getRelatedStrings(textUnitDTO));
    return completionInput;
  }

  private static CompletionInput.GlossaryTerm convertGlossaryTerm(GlossaryService.GlossaryTerm gt) {
    return new CompletionInput.GlossaryTerm(
        gt.source(), gt.comment(), gt.target(), gt.targetComment(), gt.doNotTranslate());
  }

  private static CompletionMultiTextUnitInput.TextUnit.GlossaryTerm convertGlossaryTermForMulti(
      GlossaryService.GlossaryTerm gt) {

    return new CompletionMultiTextUnitInput.TextUnit.GlossaryTerm(
        gt.source(), gt.comment(), gt.target(), gt.targetComment(), gt.doNotTranslate());
  }

  // TODO(ja) duplicated
  RetrieveBatchResponse retrieveBatchWithRetry(CreateBatchResponse batch) {

    return Mono.fromCallable(
            () -> getOpenAIClient().retrieveBatch(new RetrieveBatchRequest(batch.id())))
        .retryWhen(
            retryBackoffSpec.doBeforeRetry(
                doBeforeRetry -> {
                  incrementCounter(
                      metricName("retries"),
                      metricTags(
                          MODE_BATCH, TAG_UNKNOWN, TAG_UNKNOWN, LOCALE_ALL, HAS_SCREENSHOT_NA));
                  logger.info("Retrying retrieving batch: {}", batch.id());
                }))
        .doOnError(
            throwable -> new RuntimeException("Failed to retrieve batch: " + batch.id(), throwable))
        .block();
  }

  record AiTranslateBlobStorage(
      List<TextUnitDTOWithVariantComments> textUnitDTOWithVariantComments) {}

  static String getPrompt(String prompt, String promptSuffix) {
    return promptSuffix == null ? prompt : "%s %s".formatted(prompt, promptSuffix);
  }

  static String promptFingerprint(String prompt) {
    return prompt == null ? null : DigestUtils.sha256Hex(prompt);
  }

  static String getTargetComment(TextUnitDTO textUnitDTO) {
    String targetComment = textUnitDTO.getTargetComment();

    if ("ai-translate".equals(targetComment)) {
      targetComment = null;
    }

    return targetComment;
  }

  private Repository getRepository(AiTranslateInput aiTranslateInput) {
    Repository repository = repositoryRepository.findByName(aiTranslateInput.repositoryName());

    if (repository == null) {
      throw new RepositoryNameNotFoundException(
          String.format(
              "Repository with name '%s' can not be found!", aiTranslateInput.repositoryName()));
    }
    return repository;
  }

  private String getModel(AiTranslateInput aiTranslateInput) {
    return aiTranslateInput.useModel() != null
        ? aiTranslateInput.useModel()
        : aiTranslateConfigurationProperties.getModelName();
  }

  private String getReasoningEffort(AiTranslateInput aiTranslateInput) {
    return aiTranslateInput.reasoningEffort() != null
            && !aiTranslateInput.reasoningEffort().isBlank()
        ? aiTranslateInput.reasoningEffort()
        : aiTranslateConfigurationProperties.getResponses().getReasoningEffort();
  }

  private String getTextVerbosity(AiTranslateInput aiTranslateInput) {
    return aiTranslateInput.textVerbosity() != null && !aiTranslateInput.textVerbosity().isBlank()
        ? aiTranslateInput.textVerbosity()
        : aiTranslateConfigurationProperties.getResponses().getTextVerbosity();
  }

  /**
   * Typical configuration for the ObjectMapper needed by this class.
   *
   * <p>The ObjectMapper must not use indentation else Jsonl serialization will fail.
   */
  public static void configureObjectMapper(ObjectMapper objectMapper) {
    objectMapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    objectMapper.setSerializationInclusion(JsonInclude.Include.NON_NULL);
    objectMapper.disable(SerializationFeature.INDENT_OUTPUT);
    objectMapper.registerModule(new JavaTimeModule());
  }

  OpenAIClient getOpenAIClient() {
    if (openAIClient == null) {
      String msg =
          "OpenAI client is not configured for AiTranslateService. Ensure that the OpenAI API key is provided in the configuration (qualifier='aiTranslate').";
      logger.error(msg);
      throw new RuntimeException(msg);
    }
    return openAIClient;
  }

  public static class AiTranslateException extends Exception {
    public AiTranslateException(Throwable cause) {
      super(cause);
    }
  }

  private void incrementCounter(String metricName, Tags tags) {
    meterRegistry.counter(metricName, tags).increment();
  }

  private void incrementCounter(String metricName, Tags tags, double amount) {
    if (amount <= 0) {
      return;
    }
    meterRegistry.counter(metricName, tags).increment(amount);
  }

  private String getRequestResultTag(Throwable throwable) {
    if (throwable == null) {
      return "completed";
    }

    if (isTimeoutException(throwable)) {
      return "timeout";
    }
    if (getProviderStatusCode(throwable) != null) {
      return "provider_failed";
    }
    return "failed";
  }

  private Tags metricTags(
      String mode, String repositoryName, String model, String locale, String hasScreenshot) {
    return Tags.of(
        "mode",
        sanitizeTagValue(mode),
        "repository",
        sanitizeTagValue(repositoryName),
        "model",
        sanitizeTagValue(model),
        "locale",
        sanitizeTagValue(locale),
        "hasScreenshot",
        sanitizeTagValue(hasScreenshot));
  }

  private String sanitizeTagValue(String value) {
    if (value == null || value.isBlank()) {
      return TAG_UNKNOWN;
    }
    return value;
  }

  private boolean isTimeoutException(Throwable throwable) {
    Throwable cause = unwrapCompletionException(throwable);
    return cause instanceof HttpTimeoutException || cause instanceof TimeoutException;
  }

  private void incrementProviderFailureCounter(Tags requestTags, Throwable throwable) {
    Integer statusCode = getProviderStatusCode(throwable);
    if (statusCode == null) {
      return;
    }

    incrementCounter(
        metricName("providerFailures"), requestTags.and("statusCode", statusCode.toString()));
  }

  private Integer getProviderStatusCode(Throwable throwable) {
    Throwable cause = unwrapCompletionException(throwable);
    if (cause instanceof OpenAIClientResponseException openAIClientResponseException) {
      return openAIClientResponseException.getStatusCode();
    }
    return null;
  }

  private Throwable unwrapCompletionException(Throwable throwable) {
    return throwable instanceof CompletionException completionException
        ? Objects.requireNonNullElse(completionException.getCause(), completionException)
        : throwable;
  }

  private ResponsesUsageTotals sumResponsesUsage(
      List<CompletableFuture<ResponsesResponse>> responsesResponseCompletableFutures) {
    long inputTokens = 0L;
    long cachedInputTokens = 0L;
    long outputTokens = 0L;
    long reasoningTokens = 0L;

    for (CompletableFuture<ResponsesResponse> responsesResponseCompletableFuture :
        responsesResponseCompletableFutures) {
      if (!responsesResponseCompletableFuture.isDone()
          || responsesResponseCompletableFuture.isCompletedExceptionally()) {
        continue;
      }

      ResponsesResponse responsesResponse;
      try {
        responsesResponse = responsesResponseCompletableFuture.join();
      } catch (Throwable ignored) {
        continue;
      }

      if (responsesResponse == null || responsesResponse.usage() == null) {
        continue;
      }

      ResponsesResponse.Usage usage = responsesResponse.usage();
      inputTokens += nullToZero(usage.inputTokens());
      outputTokens += nullToZero(usage.outputTokens());

      if (usage.inputTokensDetails() != null) {
        cachedInputTokens += nullToZero(usage.inputTokensDetails().cachedTokens());
      }

      if (usage.outputTokensDetails() != null) {
        reasoningTokens += nullToZero(usage.outputTokensDetails().reasoningTokens());
      }
    }

    return new ResponsesUsageTotals(inputTokens, cachedInputTokens, outputTokens, reasoningTokens);
  }

  private long nullToZero(Integer value) {
    return value == null ? 0L : value.longValue();
  }

  private BigDecimal estimateCostUsd(ResponsesUsageTotals usageTotals) {
    AiTranslateConfigurationProperties.PricingProperties pricing =
        aiTranslateConfigurationProperties.getPricing();
    if (pricing == null) {
      return null;
    }

    long nonCachedInputTokens =
        Math.max(0L, usageTotals.inputTokens() - usageTotals.cachedInputTokens());
    return BigDecimal.valueOf(nonCachedInputTokens)
        .multiply(BigDecimal.valueOf(pricing.getInputCostPerMillion()))
        .add(
            BigDecimal.valueOf(usageTotals.cachedInputTokens())
                .multiply(BigDecimal.valueOf(pricing.getCachedInputCostPerMillion())))
        .add(
            BigDecimal.valueOf(usageTotals.outputTokens())
                .multiply(BigDecimal.valueOf(pricing.getOutputCostPerMillion())))
        .divide(BigDecimal.valueOf(1_000_000L), 6, RoundingMode.HALF_UP);
  }

  private String formatEstimatedCostUsd(ResponsesUsageTotals usageTotals) {
    BigDecimal estimatedCostUsd = estimateCostUsd(usageTotals);
    if (estimatedCostUsd == null) {
      return "n/a";
    }
    return estimatedCostUsd.toPlainString();
  }

  private int resolveNoBatchTimeoutSeconds(
      Integer overrideTimeoutSeconds,
      int requestTextUnitCount,
      int requestSourceCharCount,
      boolean hasScreenshot,
      String reasoningEffort) {
    if (overrideTimeoutSeconds != null) {
      return overrideTimeoutSeconds;
    }

    AiTranslateConfigurationProperties.NoBatchProperties.TimeoutProperties timeoutProperties =
        aiTranslateConfigurationProperties.getNoBatch().getTimeout();
    int baseTimeout = timeoutProperties.getBaseSeconds();
    int additionalTextUnitTimeout =
        Math.max(0, requestTextUnitCount - 1) * timeoutProperties.getPerAdditionalTextUnitSeconds();
    int sourceCharTimeout =
        ceilDiv(requestSourceCharCount, 1000) * timeoutProperties.getPer1000SourceCharsSeconds();
    int screenshotTimeout = hasScreenshot ? timeoutProperties.getScreenshotPenaltySeconds() : 0;

    int timeout = baseTimeout + additionalTextUnitTimeout + sourceCharTimeout + screenshotTimeout;
    timeout = timeoutProperties.applyReasoningEffortMultiplier(timeout, reasoningEffort);

    int minTimeout = timeoutProperties.getMinSeconds();
    int maxTimeout = timeoutProperties.getMaxSeconds();
    if (maxTimeout > 0) {
      timeout = Math.min(timeout, maxTimeout);
    }
    if (minTimeout > 0) {
      timeout = Math.max(timeout, minTimeout);
    }

    return timeout;
  }

  private int ceilDiv(int dividend, int divisor) {
    if (dividend <= 0 || divisor <= 0) {
      return 0;
    }
    return (dividend + divisor - 1) / divisor;
  }

  private int safeLength(String value) {
    return value == null ? 0 : value.length();
  }
}
