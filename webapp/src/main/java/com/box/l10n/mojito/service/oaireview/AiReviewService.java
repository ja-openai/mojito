package com.box.l10n.mojito.service.oaireview;

import static com.box.l10n.mojito.openai.OpenAIClient.CreateBatchRequest.forResponse;
import static java.util.stream.Collectors.joining;

import com.box.l10n.mojito.JSR310Migration;
import com.box.l10n.mojito.entity.AiReviewProto;
import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.openai.OpenAIClient;
import com.box.l10n.mojito.openai.OpenAIClient.OpenAIClientResponseException;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesRequest;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesResponse;
import com.box.l10n.mojito.openai.OpenAIClientPool;
import com.box.l10n.mojito.quartz.QuartzJobInfo;
import com.box.l10n.mojito.quartz.QuartzPollableTaskScheduler;
import com.box.l10n.mojito.rest.textunit.AiReviewType;
import com.box.l10n.mojito.rest.textunit.AiReviewType.AiReviewTextUnitVariantOutput;
import com.box.l10n.mojito.service.oaireview.AiReviewBatchesImportJob.AiReviewBatchesImportInput;
import com.box.l10n.mojito.service.oaireview.AiReviewBatchesImportJob.AiReviewBatchesImportOutput;
import com.box.l10n.mojito.service.oaireview.AiReviewResponseValidator.InvalidReviewResponseException;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateLocalePromptSuffixService;
import com.box.l10n.mojito.service.oaitranslate.GlossaryService;
import com.box.l10n.mojito.service.oaitranslate.GlossaryService.GlossaryTerm;
import com.box.l10n.mojito.service.oaitranslate.GlossaryService.GlossaryTrie;
import com.box.l10n.mojito.service.oaitranslate.GlossaryService.MatchType;
import com.box.l10n.mojito.service.oaitranslate.GlossaryService.MatchedGlossaryTerm;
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
import com.box.l10n.mojito.service.tm.AiReviewProtoRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.box.l10n.mojito.service.tm.search.StatusFilter;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcherParameters;
import com.box.l10n.mojito.service.tm.search.UsedFilter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.google.common.base.Stopwatch;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;
import reactor.util.retry.RetryBackoffSpec;

@Service
public class AiReviewService {

  static final String METADATA__TEXT_UNIT_DTOS__BLOB_ID = "textUnitDTOs";
  static final String TAG_UNKNOWN = "unknown";

  /** logger */
  static Logger logger = LoggerFactory.getLogger(AiReviewService.class);

  private final PollableTaskService pollableTaskService;

  TextUnitSearcher textUnitSearcher;

  RepositoryRepository repositoryRepository;

  TMTextUnitVariantRepository textUnitVariantRepository;

  AiReviewProtoRepository aiReviewProtoRepository;

  RepositoryService repositoryService;

  AiReviewConfigurationProperties aiReviewConfigurationProperties;

  OpenAIClient openAIClient;

  OpenAIClientPool openAIClientPool;

  ObjectMapper objectMapper;

  RetryBackoffSpec retryBackoffSpec;

  QuartzPollableTaskScheduler quartzPollableTaskScheduler;

  PollableTaskBlobStorage pollableTaskBlobStorage;

  MeterRegistry meterRegistry;

  private final GlossaryService glossaryService;

  private final AiTranslateLocalePromptSuffixService aiTranslateLocalePromptSuffixService;

  /**
   * openAIClient and openAIClientPool are nullable. The public API will check for the client if
   * they are not configured will throw an exception (keeping code minimal for now, could split into
   * interface + 2 implementations: 1 for the non-configured case, and 1 for the configured)
   */
  public AiReviewService(
      TextUnitSearcher textUnitSearcher,
      RepositoryRepository repositoryRepository,
      TMTextUnitVariantRepository textUnitVariantRepository,
      AiReviewProtoRepository aiReviewProtoRepository,
      RepositoryService repositoryService,
      AiReviewConfigurationProperties aiReviewConfigurationProperties,
      @Autowired(required = false) @Qualifier("openAIClientReview") OpenAIClient openAIClient,
      @Autowired(required = false) @Qualifier("openAIClientPoolReview")
          OpenAIClientPool openAIClientPool,
      @Qualifier("objectMapperReview") ObjectMapper objectMapper,
      @Qualifier("retryBackoffSpecReview") RetryBackoffSpec retryBackoffSpec,
      QuartzPollableTaskScheduler quartzPollableTaskScheduler,
      PollableTaskBlobStorage pollableTaskBlobStorage,
      PollableTaskService pollableTaskService,
      MeterRegistry meterRegistry,
      GlossaryService glossaryService,
      AiTranslateLocalePromptSuffixService aiTranslateLocalePromptSuffixService) {
    this.textUnitSearcher = Objects.requireNonNull(textUnitSearcher);
    this.repositoryRepository = Objects.requireNonNull(repositoryRepository);
    this.textUnitVariantRepository = Objects.requireNonNull(textUnitVariantRepository);
    this.aiReviewProtoRepository = Objects.requireNonNull(aiReviewProtoRepository);
    this.repositoryService = Objects.requireNonNull(repositoryService);
    this.aiReviewConfigurationProperties = Objects.requireNonNull(aiReviewConfigurationProperties);
    this.objectMapper = Objects.requireNonNull(objectMapper);
    this.openAIClient = openAIClient; // nullable
    this.openAIClientPool = openAIClientPool; // nullable
    this.retryBackoffSpec = Objects.requireNonNull(retryBackoffSpec);
    this.quartzPollableTaskScheduler = Objects.requireNonNull(quartzPollableTaskScheduler);
    this.pollableTaskBlobStorage = pollableTaskBlobStorage;
    this.pollableTaskService = pollableTaskService;
    this.meterRegistry = Objects.requireNonNull(meterRegistry);
    this.glossaryService = Objects.requireNonNull(glossaryService);
    this.aiTranslateLocalePromptSuffixService =
        Objects.requireNonNull(aiTranslateLocalePromptSuffixService);
  }

  public record AiReviewInput(
      String repositoryName,
      List<String> targetBcp47tags,
      int sourceTextMaxCountPerLocale,
      List<Long> tmTextUnitIds,
      boolean useBatch,
      String useModel,
      String runName,
      String reviewType) {}

  public record AiReviewTextUnitInput(long stringId, String source, String description) {}

  public record AiReviewTextUnitVariantInput(
      String locale,
      String source,
      String sourceDescription,
      ExistingTarget existingTarget,
      List<ReviewGlossaryTerm> glossaryTerms) {

    public AiReviewTextUnitVariantInput(
        String locale, String source, String sourceDescription, ExistingTarget existingTarget) {
      this(locale, source, sourceDescription, existingTarget, List.of());
    }

    public record ExistingTarget(String content, boolean hasBrokenPlaceholders) {}
  }

  public record ReviewGlossaryTerm(
      String source,
      String target,
      String definition,
      String sourceNote,
      String targetNote,
      String partOfSpeech,
      String enforcement,
      boolean doNotTranslate,
      boolean caseSensitive,
      @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ReviewMatchRange> ranges) {}

  public record ReviewMatchRange(
      MatchType matchType, int startIndex, int endIndex, String matchedText) {}

  public AiReviewTextUnitVariantOutput getAiReviewSingleTextUnit(TextUnitDTO textUnitDTO) {
    List<MatchedGlossaryTerm> glossaryTerms =
        glossaryService.findMatchesForRepositoryAndLocale(
            null,
            textUnitDTO.getRepositoryName(),
            null,
            textUnitDTO.getTargetLocale(),
            textUnitDTO.getSource(),
            textUnitDTO.getTmTextUnitId());
    return getAiReviewSingleTextUnit(getVariantReviewInput(textUnitDTO, glossaryTerms));
  }

  public AiReviewTextUnitVariantOutput getAiReviewSingleTextUnit(
      AiReviewTextUnitVariantInput input) {

    ObjectMapper objectMapper = ObjectMapper.withIndentedOutput();
    String inputAsJsonString = objectMapper.writeValueAsStringUnchecked(input);

    ResponsesRequest responsesRequest =
        getResponsesRequest(
            getReviewPrompt(AiReviewType.ALL, input.locale()),
            inputAsJsonString,
            aiReviewConfigurationProperties.getModelName(),
            AiReviewTextUnitVariantOutput.class,
            false);

    logger.info(objectMapper.writeValueAsStringUnchecked(responsesRequest));

    OpenAIClient openAIClient = getOpenAIClient();

    String model = aiReviewConfigurationProperties.getModelName();
    Tags requestTags = metricTags("single", null, model, input.locale());
    Stopwatch requestStopwatch = Stopwatch.createStarted();
    AiReviewTextUnitVariantOutput output;
    try {
      ResponsesResponse responsesResponse =
          openAIClient
              .getResponses(responsesRequest, resolveRequestTimeout(inputAsJsonString))
              .join();
      output =
          objectMapper.readValueUnchecked(
              AiReviewResponseValidator.outputText(responsesResponse),
              AiReviewTextUnitVariantOutput.class);
      logger.info(objectMapper.writeValueAsStringUnchecked(responsesResponse));
    } catch (RuntimeException e) {
      if (isTimeoutException(e)) {
        incrementCounter(metricName("timeouts"), requestTags);
      }
      incrementProviderFailureCounter(requestTags, e);
      recordRequestDuration(requestTags, e, requestStopwatch);
      throw e;
    }
    recordRequestDuration(requestTags, null, requestStopwatch);

    return output;
  }

  public PollableFuture<Void> aiReviewAsync(AiReviewInput aiReviewInput) {

    QuartzJobInfo<AiReviewInput, Void> quartzJobInfo =
        QuartzJobInfo.newBuilder(AiReviewJob.class)
            .withInlineInput(false)
            .withInput(aiReviewInput)
            .withScheduler(aiReviewConfigurationProperties.getSchedulerName())
            .build();

    return quartzPollableTaskScheduler.scheduleJob(quartzJobInfo);
  }

  /**
   * Appends 1 subtask to the main pollable task (which the CLI polls) for each scheduling. Since
   * the job reschedule itself until completion for 24h the number of tasks will grow. By checking
   * every 10 minutes, it is limited to 144 entries right now, but we might want to add logic to
   * limit the number of subtask and, check more often.
   */
  public PollableFuture<AiReviewBatchesImportOutput> aiReviewBatchesImportAsync(
      AiReviewBatchesImportInput aiReviewBatchesImportInput, PollableTask currentTask) {

    long backOffSeconds = Math.min(10 * (1L << aiReviewBatchesImportInput.attempt()), 600);

    QuartzJobInfo<AiReviewBatchesImportInput, AiReviewBatchesImportOutput> quartzJobInfo =
        QuartzJobInfo.newBuilder(AiReviewBatchesImportJob.class)
            .withInlineInput(false)
            .withInput(aiReviewBatchesImportInput)
            .withScheduler(aiReviewConfigurationProperties.getSchedulerName())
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

  public void aiReview(AiReviewInput aiReviewInput, PollableTask currentTask)
      throws AiReviewException {
    if (aiReviewInput.useBatch()) {
      aiReviewBatch(aiReviewInput, currentTask);
    } else {
      aiReviewNoBatch(aiReviewInput);
    }
  }

  public <T> void aiReviewNoBatch(AiReviewInput aiReviewInput) {

    Repository repository = getRepository(aiReviewInput);

    logger.info("Start AI Review (no batch) for repository: {}", repository.getName());

    Set<RepositoryLocale> filteredRepositoryLocales =
        getFilteredRepositoryLocales(aiReviewInput, repository);

    Flux.fromIterable(filteredRepositoryLocales)
        .flatMap(
            rl ->
                asyncReviewNoBatchLocale(
                    rl,
                    aiReviewInput.sourceTextMaxCountPerLocale(),
                    aiReviewInput.tmTextUnitIds(),
                    getModel(aiReviewInput.useModel()),
                    aiReviewInput.runName(),
                    AiReviewType.fromString(aiReviewInput.reviewType()),
                    openAIClientPool),
            10)
        .then()
        .doOnTerminate(
            () ->
                logger.info(
                    "Done with AI Review (no batch) for repository: {}", repository.getName()))
        .block();
  }

  Mono<Void> asyncReviewNoBatchLocale(
      RepositoryLocale repositoryLocale,
      int sourceTextMaxCountPerLocale,
      List<Long> tmTextUnitIds,
      String model,
      String runName,
      AiReviewType aiReviewType,
      OpenAIClientPool openAIClientPool) {

    List<TextUnitDTO> textUnitDTOS =
        getTextUnitDTOSForReview(
            repositoryLocale, sourceTextMaxCountPerLocale, tmTextUnitIds, runName);

    if (textUnitDTOS.isEmpty()) {
      logger.debug("Nothing to review for locale: {}", repositoryLocale.getLocale().getBcp47Tag());
      return Mono.empty();
    }

    GlossaryTrie glossaryTrie =
        aiReviewType.isForTextUnitVariantReview()
            ? glossaryService.loadLinkedGlossaryTrieForLocale(
                repositoryLocale.getRepository().getId(),
                repositoryLocale.getLocale().getBcp47Tag())
            : null;
    String prompt = getReviewPrompt(aiReviewType, repositoryLocale.getLocale().getBcp47Tag());

    logger.info(
        "Starting parallel processing for each string in locale: {}, count: {}",
        repositoryLocale.getLocale().getBcp47Tag(),
        textUnitDTOS.size());

    return Flux.fromIterable(textUnitDTOS)
        .buffer(500)
        .concatMap(
            batch ->
                Flux.fromIterable(batch)
                    .flatMap(
                        textUnitDTO ->
                            getResponseForTextUnitDTO(
                                    textUnitDTO,
                                    model,
                                    openAIClientPool,
                                    aiReviewType,
                                    prompt,
                                    glossaryTrie)
                                .retryWhen(
                                    Retry.backoff(5, Duration.ofSeconds(1))
                                        .filter(this::isRetryableException)
                                        .doBeforeRetry(
                                            retrySignal -> {
                                              logger.warn(
                                                  "Retrying request for TextUnitDTO {} due to exception of type {}",
                                                  textUnitDTO.getTmTextUnitId(),
                                                  retrySignal.failure().getMessage());
                                            }))
                                .onErrorResume(
                                    error -> {
                                      String locale = repositoryLocale.getLocale().getBcp47Tag();
                                      if (isTimeoutException(error)) {
                                        incrementCounter(
                                            metricName("timeouts"),
                                            metricTags(
                                                "noBatch",
                                                repositoryLocale.getRepository().getName(),
                                                model,
                                                locale));
                                        logger.error(
                                            "AI review request timed out after retries, tmTextUnitId={}, locale={}, model={}",
                                            textUnitDTO.getTmTextUnitId(),
                                            locale,
                                            model,
                                            error);
                                      } else {
                                        incrementProviderFailureCounter(
                                            metricTags(
                                                "noBatch",
                                                repositoryLocale.getRepository().getName(),
                                                model,
                                                locale),
                                            error);
                                        logger.error(
                                            "Request for TextUnitDTO {} failed after retries, locale={}, model={}, statusCode={}: {}",
                                            textUnitDTO.getTmTextUnitId(),
                                            locale,
                                            model,
                                            getProviderStatusCode(error),
                                            error.getMessage(),
                                            error);
                                      }
                                      return Mono.empty();
                                    }))
                    .collectList()
                    .flatMap(
                        results ->
                            submitForSave(
                                runName, results, aiReviewType.getOutputJsonSchemaClass()))
                    .doOnTerminate(
                        () ->
                            logger.info(
                                "Done submitting for saving: {}",
                                repositoryLocale.getLocale().getBcp47Tag())))
        .then();
  }

  private List<TextUnitDTO> getTextUnitDTOSForReview(
      RepositoryLocale repositoryLocale,
      int sourceTextMaxCountPerLocale,
      List<Long> tmTextUnitIds,
      String runName) {

    Repository repository = repositoryLocale.getRepository();

    logger.info("Get already reviewed tm text unit variants");
    Set<Long> alreadyReviewedTmTextUnitVariantIds =
        aiReviewProtoRepository.findTmTextUnitVariantIdsByLocaleIdAndRepositoryId(
            repositoryLocale.getLocale().getId(),
            repositoryLocale.getRepository().getId(),
            resolveReviewRunName(runName));

    logger.info(
        "Get translated strings for locale: '{}' in repository: '{}'",
        repositoryLocale.getLocale().getBcp47Tag(),
        repository.getName());

    TextUnitSearcherParameters textUnitSearcherParameters = new TextUnitSearcherParameters();
    textUnitSearcherParameters.setRepositoryIds(repository.getId());
    textUnitSearcherParameters.setStatusFilter(StatusFilter.TRANSLATED);
    textUnitSearcherParameters.setLocaleId(repositoryLocale.getLocale().getId());
    textUnitSearcherParameters.setUsedFilter(UsedFilter.USED);
    if (tmTextUnitIds != null) {
      logger.debug(
          "Using tmTextUnitIds: {} for ai review repository: {}",
          tmTextUnitIds,
          repository.getName());
      textUnitSearcherParameters.setTmTextUnitIds(tmTextUnitIds);
    } else {
      textUnitSearcherParameters.setLimit(sourceTextMaxCountPerLocale);
    }

    List<TextUnitDTO> allTextUnitDTOS = textUnitSearcher.search(textUnitSearcherParameters);
    List<TextUnitDTO> textUnitDTOS =
        allTextUnitDTOS.stream()
            .filter(t -> !alreadyReviewedTmTextUnitVariantIds.contains(t.getTmTextUnitVariantId()))
            .toList();
    logger.info(
        "All text unit dtos: {}, filtered: {}", allTextUnitDTOS.size(), textUnitDTOS.size());
    return textUnitDTOS;
  }

  record MyRecord(TextUnitDTO textUnitDTO, ResponsesResponse responsesResponse) {}

  private <T> Mono<Void> submitForSave(
      String runName, List<MyRecord> results, Class<T> outputClass) {
    if (results.isEmpty()) {
      return Mono.empty();
    }
    String targetLocale = results.get(0).textUnitDTO().getTargetLocale();
    logger.info("Submit for save for locale {}", targetLocale);
    List<AiReviewProto> forSave =
        results.stream()
            .map(
                myRecord -> {
                  TextUnitDTO textUnitDTO = myRecord.textUnitDTO();
                  ResponsesResponse responsesResponse = myRecord.responsesResponse();

                  String completionOutputAsJson =
                      AiReviewResponseValidator.outputText(responsesResponse);

                  // this is just to check the format right now since we save the json anyway.
                  T completionOutput =
                      objectMapper.readValueUnchecked(completionOutputAsJson, outputClass);

                  logger.debug(
                      "Review for text unit variant id: {}, is\n:{}",
                      textUnitDTO.getTmTextUnitVariantId(),
                      completionOutput);

                  AiReviewProto aiReviewProto = new AiReviewProto();
                  aiReviewProto.setRunName(resolveReviewRunName(runName));
                  aiReviewProto.setTmTextUnitVariant(
                      textUnitVariantRepository.getReferenceById(
                          textUnitDTO.getTmTextUnitVariantId()));
                  aiReviewProto.setJsonReview(completionOutputAsJson);
                  return aiReviewProto;
                })
            .toList();

    trySaveAiReviewProtosInTx(forSave);
    logger.info("Done saving reviews for: {},  size: {}", targetLocale, forSave.size());
    return Mono.empty();
  }

  public void trySaveAiReviewProtosInTx(List<AiReviewProto> aiReviewProtos) {
    try {
      saveAiReviewProtosInTx(aiReviewProtos);
    } catch (Throwable t) {
      logger.error("Error while saving AiReviewProtos, swallow for now", t);
    }
  }

  @Transactional
  public void saveAiReviewProtosInTx(List<AiReviewProto> aiReviewProtos) {
    aiReviewProtoRepository.saveAll(aiReviewProtos);
  }

  private Mono<MyRecord> getResponseForTextUnitDTO(
      TextUnitDTO textUnitDTO,
      String model,
      OpenAIClientPool openAIClientPool,
      AiReviewType aiReviewType,
      String prompt,
      GlossaryTrie glossaryTrie) {

    String inputAsJsonString =
        objectMapper.writeValueAsStringUnchecked(
            getReviewInput(textUnitDTO, aiReviewType.isForTextUnitVariantReview(), glossaryTrie));
    ResponsesRequest responsesRequest =
        getResponsesRequest(
            prompt, inputAsJsonString, model, aiReviewType.getOutputJsonSchemaClass(), false);

    Tags requestTags =
        metricTags(
            "noBatch", textUnitDTO.getRepositoryName(), model, textUnitDTO.getTargetLocale());

    return Mono.defer(
        () -> {
          Stopwatch requestStopwatch = Stopwatch.createStarted();
          return Mono.fromFuture(
              openAIClientPool
                  .submit(
                      openAIClient ->
                          openAIClient.getResponses(
                              responsesRequest, resolveRequestTimeout(inputAsJsonString)))
                  .thenApply(
                      responsesResponse -> {
                        String jsonReview = AiReviewResponseValidator.outputText(responsesResponse);
                        objectMapper.readValueUnchecked(
                            jsonReview, aiReviewType.getOutputJsonSchemaClass());
                        return new MyRecord(textUnitDTO, responsesResponse);
                      })
                  .whenComplete(
                      (result, throwable) ->
                          recordRequestDuration(requestTags, throwable, requestStopwatch)));
        });
  }

  private boolean isRetryableException(Throwable throwable) {
    Throwable cause = unwrapCompletionException(throwable);
    if (cause instanceof IOException || cause instanceof TimeoutException) {
      return true;
    }
    if (cause instanceof OpenAIClientResponseException openAIClientResponseException) {
      return isRetryableProviderStatus(openAIClientResponseException.getStatusCode());
    }
    return false;
  }

  private boolean isTimeoutException(Throwable throwable) {
    Throwable cause = unwrapCompletionException(throwable);
    return cause instanceof java.net.http.HttpTimeoutException || cause instanceof TimeoutException;
  }

  private Throwable unwrapCompletionException(Throwable throwable) {
    return throwable instanceof CompletionException completionException
        ? Objects.requireNonNullElse(completionException.getCause(), completionException)
        : throwable;
  }

  private boolean isRetryableProviderStatus(int statusCode) {
    return statusCode == 408 || statusCode == 429 || statusCode >= 500;
  }

  public void aiReviewBatch(AiReviewInput aiReviewInput, PollableTask currentTask)
      throws AiReviewException {

    Repository repository = getRepository(aiReviewInput);

    logger.debug("Start AI Review for repository: {}", repository.getName());

    try {
      Set<RepositoryLocale> repositoryLocalesWithoutRootLocale =
          getFilteredRepositoryLocales(aiReviewInput, repository);

      logger.debug("Create batches for repository: {}", repository.getName());

      List<OpenAIClient.CreateBatchResponse> createdBatches = new ArrayList<>();
      List<String> batchCreationErrors = new ArrayList<>();
      List<String> skippedLocales = new ArrayList<>();

      for (RepositoryLocale repositoryLocale : repositoryLocalesWithoutRootLocale) {
        try {
          OpenAIClient.CreateBatchResponse createBatchResponse =
              createBatchForRepositoryLocale(
                  repositoryLocale,
                  repository,
                  aiReviewInput.sourceTextMaxCountPerLocale(),
                  aiReviewInput.tmTextUnitIds(),
                  aiReviewInput.runName(),
                  getModel(aiReviewInput.useModel()),
                  AiReviewType.fromString(aiReviewInput.reviewType()));

          if (createBatchResponse != null) {
            createdBatches.add(createBatchResponse);
          } else {
            skippedLocales.add(repositoryLocale.getLocale().getBcp47Tag());
          }
        } catch (Throwable t) {
          String errorMessage =
              "Can't create batch for locale: %s. Error: %s"
                  .formatted(repositoryLocale.getLocale().getBcp47Tag(), t.getMessage());
          logger.error(errorMessage, t);
          batchCreationErrors.add(errorMessage);
        }
      }

      logger.debug("Start a job to import batches for repository: {}", repository.getName());
      PollableFuture<AiReviewBatchesImportOutput> aiReviewBatchesImportOutputPollableFuture =
          aiReviewBatchesImportAsync(
              new AiReviewBatchesImportInput(
                  resolveReviewRunName(aiReviewInput.runName()),
                  createdBatches,
                  skippedLocales,
                  batchCreationErrors,
                  List.of(),
                  Map.of(),
                  0,
                  AiReviewType.fromString(aiReviewInput.reviewType())),
              currentTask);

      logger.info(
          "Schedule AiReviewBatchesImportJob, id: {}",
          aiReviewBatchesImportOutputPollableFuture.getPollableTask().getId());

    } catch (OpenAIClient.OpenAIClientResponseException openAIClientResponseException) {
      logger.error(
          "Failed to ai review: %s".formatted(openAIClientResponseException),
          openAIClientResponseException);
      throw new AiReviewException(openAIClientResponseException);
    }
  }

  public void importBatch(
      OpenAIClient.RetrieveBatchResponse retrieveBatchResponse,
      String runName,
      AiReviewType aiReviewType) {

    logger.info("Importing batch: {}", retrieveBatchResponse.id());

    logger.info("Download file content: {}", retrieveBatchResponse.outputFileId());
    OpenAIClient.DownloadFileContentResponse downloadFileContentResponse =
        getOpenAIClient()
            .downloadFileContent(
                new OpenAIClient.DownloadFileContentRequest(retrieveBatchResponse.outputFileId()));

    List<AiReviewProto> forSave =
        downloadFileContentResponse
            .content()
            .lines()
            .map(
                line -> {
                  OpenAIClient.ResponsesResponseBatchFileLine responsesResponseBatchFileLine =
                      objectMapper.readValueUnchecked(
                          line, OpenAIClient.ResponsesResponseBatchFileLine.class);

                  if (responsesResponseBatchFileLine.response() == null
                      || responsesResponseBatchFileLine.response().statusCode() != 200) {
                    throw new InvalidReviewResponseException("AI review batch response failed.");
                  }

                  String completionOutputAsJson =
                      getBatchLineOutputAsJson(
                          retrieveBatchResponse.endpoint(), line, responsesResponseBatchFileLine);

                  try {
                    objectMapper.readValueUnchecked(
                        completionOutputAsJson, aiReviewType.getOutputJsonSchemaClass());
                  } catch (UncheckedIOException e) {
                    logger.error(
                        "Can't deserialize completion output as json: {}", completionOutputAsJson);
                    throw e;
                  }

                  Long tmTextUnitVariantId =
                      Long.valueOf(responsesResponseBatchFileLine.customId());
                  AiReviewProto aiReviewProto = new AiReviewProto();
                  // The run was versioned when the batch was created. Preserve old in-flight runs.
                  aiReviewProto.setRunName(runName);
                  aiReviewProto.setTmTextUnitVariant(
                      textUnitVariantRepository.getReferenceById(tmTextUnitVariantId));
                  aiReviewProto.setJsonReview(completionOutputAsJson);
                  return aiReviewProto;
                })
            .toList();

    trySaveAiReviewProtosInTx(forSave);
  }

  @Pollable(message = "AiReviewService Retry import for job id: {id}")
  public PollableFuture<Void> retryImport(
      @MsgArg(name = "id") long childPollableTaskId, @InjectCurrentTask PollableTask currentTask) {

    PollableTask childPollableTask = pollableTaskService.getPollableTask(childPollableTaskId);

    AiReviewBatchesImportInput aiReviewBatchesImportInput =
        pollableTaskBlobStorage.getInput(childPollableTaskId, AiReviewBatchesImportInput.class);

    AiReviewBatchesImportInput aiReviewBatchesImportInputAttempt0 =
        new AiReviewBatchesImportInput(
            aiReviewBatchesImportInput.runName(),
            aiReviewBatchesImportInput.createBatchResponses(),
            aiReviewBatchesImportInput.skippedLocales(),
            aiReviewBatchesImportInput.batchCreationErrors(),
            aiReviewBatchesImportInput.processed(),
            aiReviewBatchesImportInput.failedImport(),
            0,
            aiReviewBatchesImportInput.reviewType());

    PollableFuture<AiReviewBatchesImportOutput> aiReviewBatchesImportOutputPollableFuture =
        aiReviewBatchesImportAsync(aiReviewBatchesImportInputAttempt0, currentTask);
    logger.info(
        "[task id: {}] Retrying to import from child id: {}, new job created with pollable task id: {}",
        childPollableTask.getParentTask().getId(),
        childPollableTask.getId(),
        aiReviewBatchesImportOutputPollableFuture.getPollableTask().getId());

    return new PollableFutureTaskResult<>();
  }

  /**
   * @return null if there is nothing to review
   */
  OpenAIClient.CreateBatchResponse createBatchForRepositoryLocale(
      RepositoryLocale repositoryLocale,
      Repository repository,
      int sourceTextMaxCountPerLocale,
      List<Long> tmTextUnitIds,
      String runName,
      String model,
      AiReviewType aiReviewType) {

    logger.debug(
        "Get translated string for locale: '{}' in repository: '{}'",
        repositoryLocale.getLocale().getBcp47Tag(),
        repository.getName());

    List<TextUnitDTO> textUnitDTOS =
        getTextUnitDTOSForReview(
            repositoryLocale, sourceTextMaxCountPerLocale, tmTextUnitIds, runName);

    OpenAIClient.CreateBatchResponse createBatchResponse = null;
    if (textUnitDTOS.isEmpty()) {
      logger.info(
          "Nothing to review for locale: {}, don't create a batch",
          repositoryLocale.getLocale().getBcp47Tag());
    } else {
      String batchId =
          "%s_%s".formatted(repositoryLocale.getLocale().getBcp47Tag(), UUID.randomUUID());

      logger.debug("Generate the batch file content");
      String batchFileContent =
          generateBatchFileContent(
              textUnitDTOS,
              model,
              aiReviewType.getOutputJsonSchemaClass(),
              getReviewPrompt(aiReviewType, repositoryLocale.getLocale().getBcp47Tag()),
              aiReviewType.isForTextUnitVariantReview(),
              aiReviewType.isForTextUnitVariantReview()
                  ? glossaryService.loadLinkedGlossaryTrieForLocale(
                      repository.getId(), repositoryLocale.getLocale().getBcp47Tag())
                  : null);

      OpenAIClient.UploadFileResponse uploadFileResponse =
          getOpenAIClient()
              .uploadFile(
                  OpenAIClient.UploadFileRequest.forBatch(
                      "%s.jsonl".formatted(batchId), batchFileContent));

      logger.debug("Create the batch using file: {}", uploadFileResponse);
      createBatchResponse =
          getOpenAIClient()
              .createBatch(
                  forResponse(
                      uploadFileResponse.id(), Map.of(METADATA__TEXT_UNIT_DTOS__BLOB_ID, batchId)));

      logger.info("Create batch at {}: {}", ZonedDateTime.now(), createBatchResponse);

      logger.info(
          "Created batch for locale: {} with {} text units",
          repositoryLocale.getLocale().getBcp47Tag(),
          textUnitDTOS.size());
    }

    return createBatchResponse;
  }

  String generateBatchFileContent(
      List<TextUnitDTO> textUnitDTOS,
      String model,
      Class<?> outputJsonSchemaClass,
      String prompt,
      boolean forTextUnitVariantReview,
      GlossaryTrie glossaryTrie) {
    return textUnitDTOS.stream()
        .map(
            textUnitDTO -> {
              String inputAsJsonString =
                  objectMapper.writeValueAsStringUnchecked(
                      getReviewInput(textUnitDTO, forTextUnitVariantReview, glossaryTrie));

              ResponsesRequest responsesRequest =
                  getResponsesRequest(
                      prompt, inputAsJsonString, getModel(model), outputJsonSchemaClass, true);

              return OpenAIClient.RequestBatchFileLine.forResponse(
                  textUnitDTO.getTmTextUnitVariantId().toString(), responsesRequest);
            })
        .map(objectMapper::writeValueAsStringUnchecked)
        .collect(joining("\n"));
  }

  ResponsesRequest getResponsesRequest(
      String prompt,
      String inputAsJsonString,
      String model,
      Class<?> outputJsonSchemaClass,
      boolean useBatch) {
    return ResponsesRequest.builder()
        .model(model)
        .instructions(prompt)
        .reasoningEffort(aiReviewConfigurationProperties.getResponses().getReasoningEffort())
        .textVerbosity(aiReviewConfigurationProperties.getResponses().getTextVerbosity())
        .serviceTier(
            useBatch ? null : aiReviewConfigurationProperties.getResponses().getServiceTier())
        .addUserText(inputAsJsonString)
        .addJsonSchema(outputJsonSchemaClass)
        .build();
  }

  private Object getReviewInput(
      TextUnitDTO textUnitDTO, boolean forTextUnitVariantReview, GlossaryTrie glossaryTrie) {
    return forTextUnitVariantReview
        ? getVariantReviewInput(
            textUnitDTO,
            glossaryTrie == null ? List.of() : glossaryTrie.findMatches(textUnitDTO.getSource()))
        : new AiReviewTextUnitInput(
            textUnitDTO.getTmTextUnitId(), textUnitDTO.getSource(), textUnitDTO.getComment());
  }

  private AiReviewTextUnitVariantInput getVariantReviewInput(
      TextUnitDTO textUnitDTO, List<MatchedGlossaryTerm> matches) {
    Map<GlossaryTerm, List<MatchedGlossaryTerm>> byTerm = new LinkedHashMap<>();
    for (MatchedGlossaryTerm match : matches) {
      if (!Objects.equals(match.glossaryTerm().tmTextUnitId(), textUnitDTO.getTmTextUnitId())) {
        byTerm.computeIfAbsent(match.glossaryTerm(), ignored -> new ArrayList<>()).add(match);
      }
    }
    List<ReviewGlossaryTerm> glossaryTerms =
        byTerm.entrySet().stream()
            .map(entry -> toReviewGlossaryTerm(entry.getKey(), entry.getValue()))
            .toList();
    return new AiReviewTextUnitVariantInput(
        textUnitDTO.getTargetLocale(),
        textUnitDTO.getSource(),
        textUnitDTO.getComment(),
        new AiReviewTextUnitVariantInput.ExistingTarget(
            textUnitDTO.getTarget(), !textUnitDTO.isIncludedInLocalizedFile()),
        glossaryTerms);
  }

  private ReviewGlossaryTerm toReviewGlossaryTerm(
      GlossaryTerm term, List<MatchedGlossaryTerm> matches) {
    // Literal-only terms keep the compact request. Mixed terms identify the kind of each
    // occurrence.
    List<ReviewMatchRange> ranges =
        matches.stream().anyMatch(match -> match.matchType() == MatchType.PLURAL_CANDIDATE)
            ? matches.stream()
                .map(
                    match ->
                        new ReviewMatchRange(
                            match.matchType(),
                            match.startIndex(),
                            match.endIndex(),
                            match.matchedText()))
                .toList()
            : List.of();
    return new ReviewGlossaryTerm(
        term.source(),
        term.doNotTranslate() && term.target() == null ? term.source() : term.target(),
        term.definition(),
        term.comment(),
        term.targetComment(),
        term.partOfSpeech(),
        term.enforcement(),
        term.doNotTranslate(),
        term.caseSensitive(),
        ranges);
  }

  private String getReviewPrompt(AiReviewType aiReviewType, String localeTag) {
    if (!aiReviewType.isForTextUnitVariantReview()) {
      return aiReviewType.getPrompt();
    }
    String suffix = aiTranslateLocalePromptSuffixService.getLocalePromptSuffix(localeTag);
    return suffix == null || suffix.isBlank()
        ? aiReviewType.getPrompt()
        : "%s %s".formatted(aiReviewType.getPrompt(), suffix);
  }

  /** Keep old frontend cache rows intact while using the current review policy for new requests. */
  public static String resolveReviewRunName(String runName) {
    return "for-frontend".equals(runName) ? "for-frontend-v2" : runName;
  }

  private String getBatchLineOutputAsJson(
      String batchEndpoint,
      String line,
      OpenAIClient.ResponsesResponseBatchFileLine responsesResponseBatchFileLine) {
    if (Objects.equals(batchEndpoint, "/v1/responses")) {
      return AiReviewResponseValidator.outputText(
          responsesResponseBatchFileLine.response().responsesResponse());
    }

    OpenAIClient.ChatCompletionResponseBatchFileLine chatCompletionResponseBatchFileLine =
        objectMapper.readValueUnchecked(
            line, OpenAIClient.ChatCompletionResponseBatchFileLine.class);
    return chatCompletionResponseBatchFileLine
        .response()
        .chatCompletionsResponse()
        .choices()
        .getFirst()
        .message()
        .content();
  }

  // TODO this is not review specific move
  OpenAIClient.RetrieveBatchResponse retrieveBatchWithRetry(
      OpenAIClient.CreateBatchResponse batch) {

    return Mono.fromCallable(
            () ->
                getOpenAIClient().retrieveBatch(new OpenAIClient.RetrieveBatchRequest(batch.id())))
        .retryWhen(
            retryBackoffSpec.doBeforeRetry(
                doBeforeRetry -> {
                  logger.info("Retrying retrieving batch: {}", batch.id());
                }))
        .doOnError(
            throwable -> new RuntimeException("Failed to retrieve batch: " + batch.id(), throwable))
        .block();
  }

  private Set<RepositoryLocale> getFilteredRepositoryLocales(
      AiReviewInput aiReviewInput, Repository repository) {
    return repositoryService.getRepositoryLocalesWithoutRootLocale(repository).stream()
        .filter(
            rl ->
                aiReviewInput.targetBcp47tags == null
                    || aiReviewInput.targetBcp47tags.contains(rl.getLocale().getBcp47Tag()))
        .collect(Collectors.toSet());
  }

  private Repository getRepository(AiReviewInput aiReviewInput) {
    Repository repository = repositoryRepository.findByName(aiReviewInput.repositoryName());

    if (repository == null) {
      throw new RepositoryNameNotFoundException(
          String.format(
              "Repository with name '%s' can not be found!", aiReviewInput.repositoryName()));
    }
    return repository;
  }

  private String getModel(String useModel) {
    return useModel != null ? useModel : aiReviewConfigurationProperties.getModelName();
  }

  private void incrementCounter(String metricName, Tags tags) {
    meterRegistry.counter(metricName, tags).increment();
  }

  private void incrementProviderFailureCounter(Tags requestTags, Throwable throwable) {
    Integer statusCode = getProviderStatusCode(throwable);
    if (statusCode == null) {
      return;
    }

    incrementCounter(
        metricName("providerFailures"), requestTags.and("statusCode", statusCode.toString()));
  }

  private Tags metricTags(String mode, String repositoryName, String model, String locale) {
    return Tags.of(
        "mode",
        sanitizeTagValue(mode),
        "repository",
        sanitizeTagValue(repositoryName),
        "model",
        sanitizeTagValue(model),
        "locale",
        sanitizeTagValue(locale));
  }

  private String metricName(String name) {
    return "%s.%s".formatted(getClass().getSimpleName(), name);
  }

  private String sanitizeTagValue(String value) {
    if (value == null || value.isBlank()) {
      return TAG_UNKNOWN;
    }
    return value;
  }

  private void recordRequestDuration(Tags requestTags, Throwable throwable, Stopwatch stopwatch) {
    meterRegistry
        .timer(
            metricName("requestDuration"),
            requestTags.and("result", getRequestResultTag(throwable)))
        .record(stopwatch.elapsed());
  }

  private String getRequestResultTag(Throwable throwable) {
    if (throwable == null) {
      return "completed";
    }
    if (isTimeoutException(throwable)) {
      return "timeout";
    }
    Throwable cause = unwrapCompletionException(throwable);
    if (cause instanceof OpenAIClientResponseException
        || cause instanceof InvalidReviewResponseException) {
      return "provider_failed";
    }
    return "failed";
  }

  private Integer getProviderStatusCode(Throwable throwable) {
    Throwable cause = unwrapCompletionException(throwable);
    if (cause instanceof OpenAIClientResponseException openAIClientResponseException) {
      return openAIClientResponseException.getStatusCode();
    }
    return null;
  }

  private Duration resolveRequestTimeout(String inputAsJsonString) {
    return aiReviewConfigurationProperties
        .getTimeout()
        .resolveRequestTimeout(
            1,
            inputAsJsonString.length(),
            aiReviewConfigurationProperties.getResponses().getReasoningEffort());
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
          "OpenAI client is not configured for AiReviewService. Ensure that the OpenAI API key is provided in the configuration (qualifier='aiReview').";
      logger.error(msg);
      throw new RuntimeException(msg);
    }
    return openAIClient;
  }

  public static class AiReviewException extends Exception {
    public AiReviewException(Throwable cause) {
      super(cause);
    }
  }
}
