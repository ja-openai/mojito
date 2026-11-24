package com.box.l10n.mojito.rest.textunit;

import static com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService.IntegrityChecksType.fromLegacy;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.View;
import com.box.l10n.mojito.rest.review.ReviewFeedbackWS;
import com.box.l10n.mojito.rest.textunit.TextUnitWS.SearchTextUnitsHybridResponse.HybridSearchError;
import com.box.l10n.mojito.service.NormalizationUtils;
import com.box.l10n.mojito.service.asset.AssetPathNotFoundException;
import com.box.l10n.mojito.service.asset.AssetRepository;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.blobstorage.Retention;
import com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage;
import com.box.l10n.mojito.service.gitblame.GitBlameService;
import com.box.l10n.mojito.service.gitblame.GitBlameWithUsage;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.pollableTask.PollableFuture;
import com.box.l10n.mojito.service.repository.RepositoryNameNotFoundException;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.review.feedback.WorkbenchReviewFeedbackService;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantService;
import com.box.l10n.mojito.service.tm.TMTextUnitHistoryService;
import com.box.l10n.mojito.service.tm.TMTextUnitIntegrityCheckService;
import com.box.l10n.mojito.service.tm.TMTextUnitSaveGuardService;
import com.box.l10n.mojito.service.tm.TMTextUnitStatisticService;
import com.box.l10n.mojito.service.tm.importer.BulkImportLineageService;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService;
import com.box.l10n.mojito.service.tm.search.SearchType;
import com.box.l10n.mojito.service.tm.search.StatusFilter;
import com.box.l10n.mojito.service.tm.search.TextUnitAndWordCount;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcherParameters;
import com.box.l10n.mojito.service.tm.search.UsedFilter;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService;
import com.fasterxml.jackson.annotation.JsonView;
import com.fasterxml.jackson.core.type.TypeReference;
import com.google.common.base.Stopwatch;
import com.google.common.base.Throwables;
import com.google.common.util.concurrent.UncheckedExecutionException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.commons.collections.CollectionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Webservices for the workbench. Allows to search for TextUnits and add/update/delete translations.
 *
 * @author Jean
 */
@RestController
public class TextUnitWS {

  /** logger */
  static Logger logger = LoggerFactory.getLogger(TextUnitWS.class);

  private static final long INTEGRITY_CHECK_SLOW_LOG_THRESHOLD_MS = 250;

  @Autowired TextUnitSearcher textUnitSearcher;

  @Autowired RepositoryRepository repositoryRepository;

  @Autowired TMService tmService;

  @Autowired TMTextUnitHistoryService tmHistoryService;

  @Autowired TMTextUnitCurrentVariantService tmTextUnitCurrentVariantService;

  @Autowired TMTextUnitIntegrityCheckService tmTextUnitIntegrityCheckService;

  @Autowired TMTextUnitStatisticService tmTextUnitStatisticService;

  @Autowired AssetTextUnitRepository assetTextUnitRepository;

  @Autowired TextUnitBatchImporterService textUnitBatchImporterService;

  @Autowired TextUnitUpsertService textUnitUpsertService;

  @Autowired GitBlameService gitBlameService;

  @Autowired LocaleService localeService;

  @Autowired AssetRepository assetRepository;

  @Autowired UserService userService;

  @Autowired WorkbenchReviewFeedbackService reviewFeedback;

  @Autowired TMTextUnitSaveGuardService saveGuard;

  @Autowired StructuredBlobStorage structuredBlobStorage;

  @Autowired MeterRegistry meterRegistry;

  @Autowired
  @Qualifier("fail_on_unknown_properties_false")
  ObjectMapper objectMapper;

  @Autowired SearchTextUnitsHybridProperties searchTextUnitsHybridProperties;

  @Autowired
  @Qualifier("searchTextUnitsHybridExecutor")
  ThreadPoolTaskExecutor searchTextUnitsHybridExecutor;

  /**
   * Gets the TextUnits that matches the search parameters.
   *
   * <p>It uses a filter logic. The dataset will be filtered down as more criteria are specified
   * (search for specific locales, string name|target|source, etc).
   *
   * <p>Either repositoryIds, repositoryNames or tmTextUnitIds must be provided in the query
   * parameters
   *
   * @throws InvalidTextUnitSearchParameterException
   */
  @RequestMapping(method = RequestMethod.GET, value = "/api/textunits")
  @ResponseStatus(HttpStatus.OK)
  public List<TextUnitDTO> getTextUnitsWithGet(TextUnitSearchBody textUnitSearchBody)
      throws InvalidTextUnitSearchParameterException {

    return getTextUnits(textUnitSearchBody);
  }

  /**
   * Same as the GET version {@link #getTextUnitsWithGet(TextUnitSearchBody)} but support queries
   * with larger parameters for list of repositories, locales, etc.
   *
   * <p>This entry point is now used by Mojito Frontend. Keeping the GET implementation for other
   * integrations.
   */
  @RequestMapping(method = RequestMethod.POST, value = "/api/textunits/search")
  @ResponseStatus(HttpStatus.OK)
  public List<TextUnitDTO> getTextUnitsWithPost(@RequestBody TextUnitSearchBody textUnitSearchBody)
      throws InvalidTextUnitSearchParameterException {

    return getTextUnits(textUnitSearchBody);
  }

  private List<TextUnitDTO> getTextUnits(TextUnitSearchBody textUnitSearchBody)
      throws InvalidTextUnitSearchParameterException {
    checkMandatoryParamatersForSearch(textUnitSearchBody);

    TextUnitSearcherParameters textUnitSearcherParameters =
        textUnitSearchBodyToTextUnitSearcherParameters(textUnitSearchBody);
    applySharedSearchAndCountParameters(textUnitSearcherParameters);

    List<TextUnitDTO> search = textUnitSearcher.search(textUnitSearcherParameters);
    return search;
  }

  @RequestMapping(method = RequestMethod.GET, value = "/api/textunits/{tmTextUnitId}/source")
  @ResponseStatus(HttpStatus.OK)
  public TextUnitDTO getSourceTextUnit(@PathVariable Long tmTextUnitId) {
    TextUnitSearcherParameters textUnitSearcherParameters = new TextUnitSearcherParameters();
    textUnitSearcherParameters.setTmTextUnitIds(tmTextUnitId);
    textUnitSearcherParameters.setForRootLocale(true);
    textUnitSearcherParameters.setPluralFormsFiltered(false);
    textUnitSearcherParameters.setLimit(1);
    textUnitSearcherParameters.setOffset(0);

    return textUnitSearcher.search(textUnitSearcherParameters).stream()
        .findFirst()
        .orElseThrow(
            () ->
                new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Source text unit not found: " + tmTextUnitId));
  }

  record SearchTextUnitsHybridResponse(
      List<TextUnitDTO> results, PollingToken pollingToken, HybridSearchError error) {
    record PollingToken(UUID requestId, long recommendedPollingDurationMillis) {}

    record HybridSearchError(String type, String message, String stackTrace, boolean expected) {}
  }

  /**
   * Hybrid text unit search that returns results synchronously when the query completes quickly or
   * falls back to asynchronous polling for longer queries.
   *
   * <p><b>Response semantics (same envelope for POST and polling GET):</b>
   *
   * <ul>
   *   <li>{@code 200 OK}: {@link SearchTextUnitsHybridResponse#results() results()} contains the
   *       {@link TextUnitDTO}s; {@code pollingToken} and {@code error} are {@code null}.
   *   <li>{@code 202 Accepted}: {@code pollingToken} contains a {@code requestId} and {@code
   *       recommendedPollingDurationMillis}; {@code results} and {@code error} are {@code null}.
   *       Clients should poll {@code GET /api/textunits/search-hybrid/results/{requestId}} until it
   *       returns a 200 or until their own timeout elapses. The recommended duration is a hint for
   *       pacing retries.
   *   <li>{@code 4xx/5xx}: {@code error} is populated for expected validation errors (4xx) or
   *       unexpected failures (5xx); {@code results} and {@code pollingToken} are {@code null}.
   * </ul>
   *
   * <p><b>Frontend implementation notes:</b>
   *
   * <ul>
   *   <li>POST {@code /api/textunits/search-hybrid} with the usual search parameters.
   *   <li>If the response contains {@code results()}, convert it to {@link TextUnitDTO}s as before.
   *   <li>If the response contains a {@code pollingToken}, start polling the async GET endpoint
   *       using the provided {@code requestId}. Respect the {@code
   *       recommendedPollingDurationMillis} hint when calculating when to stop polling.
   *   <li>The polling endpoint returns the same envelope: 200 with {@code results()}, 202 with a
   *       {@code pollingToken}, or 4xx/5xx with {@code error}.
   * </ul>
   */
  @RequestMapping(method = RequestMethod.POST, value = "/api/textunits/search-hybrid")
  public ResponseEntity<SearchTextUnitsHybridResponse> searchTextUnitsHybrid(
      @RequestBody TextUnitSearchBody textUnitSearchBody)
      throws InvalidTextUnitSearchParameterException {

    final UUID requestId = UUID.randomUUID();
    final AtomicBoolean forceAsyncPersistence = new AtomicBoolean(false);
    final long searchStartedAtNanos = System.nanoTime();

    Future<List<TextUnitDTO>> searchFuture =
        searchTextUnitsHybridExecutor.submit(
            () -> {
              List<TextUnitDTO> results;
              try {
                results = getTextUnits(textUnitSearchBody);
              } catch (Exception e) {
                if (forceAsyncPersistence.get()) {
                  HybridSearchError error =
                      new HybridSearchError(
                          e.getClass().getName(),
                          e.getMessage(),
                          Throwables.getStackTraceAsString(e),
                          e instanceof InvalidTextUnitSearchParameterException);
                  SearchTextUnitsHybridResponse payload =
                      new SearchTextUnitsHybridResponse(null, null, error);
                  String payloadJson = objectMapper.writeValueAsStringUnchecked(payload);
                  structuredBlobStorage.put(
                      StructuredBlobStorage.Prefix.TEXT_UNIT_WS_SEARCH_ASYNC,
                      requestId.toString(),
                      payloadJson,
                      Retention.MIN_1_DAY);
                }
                throw e;
              }
              long searchCompletedAtNanos = System.nanoTime();

              if (forceAsyncPersistence.get()
                  || searchCompletedAtNanos - searchStartedAtNanos
                      >= searchTextUnitsHybridProperties.convertToAsyncAfter().toNanos()) {
                logger.debug("search was slow, we must persist result for eventual polling");
                SearchTextUnitsHybridResponse payload =
                    new SearchTextUnitsHybridResponse(results, null, null);
                String payloadJson = objectMapper.writeValueAsStringUnchecked(payload);
                structuredBlobStorage.put(
                    StructuredBlobStorage.Prefix.TEXT_UNIT_WS_SEARCH_ASYNC,
                    requestId.toString(),
                    payloadJson,
                    Retention.MIN_1_DAY);
              }
              return results;
            });

    try {
      List<TextUnitDTO> results =
          searchFuture.get(
              searchTextUnitsHybridProperties.convertToAsyncAfter().toNanos(),
              TimeUnit.NANOSECONDS);
      SearchTextUnitsHybridResponse response =
          new SearchTextUnitsHybridResponse(results, null, null);
      return ResponseEntity.ok(response);
    } catch (TimeoutException e) {
      forceAsyncPersistence.set(true);
      SearchTextUnitsHybridResponse response =
          new SearchTextUnitsHybridResponse(null, buildPollingToken(requestId), null);
      return ResponseEntity.accepted().body(response);
    } catch (ExecutionException e) {
      if (e.getCause() instanceof InvalidTextUnitSearchParameterException) {
        throw (InvalidTextUnitSearchParameterException) e.getCause();
      } else {
        throw new UncheckedExecutionException(e);
      }
    } catch (InterruptedException e) {
      searchFuture.cancel(true);
      Thread.currentThread().interrupt();
      throw new RuntimeException(e);
    }
  }

  @RequestMapping(
      method = RequestMethod.GET,
      value = "/api/textunits/search-hybrid/results/{requestId}")
  public ResponseEntity<?> searchTextUnitsHybridGetResults(@PathVariable UUID requestId) {

    ResponseEntity<SearchTextUnitsHybridResponse> response = null;
    Optional<String> storedResult =
        structuredBlobStorage.getString(
            StructuredBlobStorage.Prefix.TEXT_UNIT_WS_SEARCH_ASYNC, requestId.toString());

    if (storedResult.isEmpty()) {
      SearchTextUnitsHybridResponse searchTextUnitsHybridResponse =
          new SearchTextUnitsHybridResponse(null, buildPollingToken(requestId), null);
      response = ResponseEntity.accepted().body(searchTextUnitsHybridResponse);

    } else {
      SearchTextUnitsHybridResponse searchTextUnitsHybridResponse =
          objectMapper.readValueUnchecked(storedResult.get(), SearchTextUnitsHybridResponse.class);

      if (searchTextUnitsHybridResponse.error() == null) {
        response = ResponseEntity.ok(searchTextUnitsHybridResponse);
      } else if (searchTextUnitsHybridResponse.error().expected()) {
        response = ResponseEntity.badRequest().body(searchTextUnitsHybridResponse);
      } else {
        response = ResponseEntity.internalServerError().body(searchTextUnitsHybridResponse);
      }
    }

    return response;
  }

  private SearchTextUnitsHybridResponse.PollingToken buildPollingToken(UUID requestId) {
    return new SearchTextUnitsHybridResponse.PollingToken(
        requestId, searchTextUnitsHybridProperties.recommendedPollingDuration().toMillis());
  }

  void applySharedSearchAndCountParameters(TextUnitSearcherParameters textUnitSearcherParameters) {
    textUnitSearcherParameters.setRootLocaleExcluded(false);
  }

  /**
   * Return the total count of text units that a {@link #getTextUnitsWithGet(TextUnitSearchBody)}
   * search with the same parameters would return.
   */
  @RequestMapping(method = RequestMethod.GET, value = "/api/textunits/count")
  @ResponseStatus(HttpStatus.OK)
  public TextUnitAndWordCount getTextUnitsCount(TextUnitSearchBody textUnitSearchBody)
      throws InvalidTextUnitSearchParameterException {

    checkMandatoryParamatersForSearch(textUnitSearchBody);

    textUnitSearchBody.setLimit(null); // reset default value to count

    TextUnitSearcherParameters textUnitSearcherParameters =
        textUnitSearchBodyToTextUnitSearcherParameters(textUnitSearchBody);
    applySharedSearchAndCountParameters(textUnitSearcherParameters);

    TextUnitAndWordCount countTextUnitAndWordCount =
        textUnitSearcher.countTextUnitAndWordCount(textUnitSearcherParameters);
    return countTextUnitAndWordCount;
  }

  /**
   * Gets the translation history for a given text unit for a particular locale.
   *
   * @param tmTextUnitId required
   * @param bcp47Tag required
   * @return the translations that matches the search parameters
   * @throws InvalidTextUnitSearchParameterException
   */
  @RequestMapping(method = RequestMethod.GET, value = "/api/textunits/{tmTextUnitId}/history")
  @ResponseStatus(HttpStatus.OK)
  @JsonView(View.TranslationHistorySummary.class)
  public List<TMTextUnitVariant> getTextUnitHistory(
      @PathVariable Long tmTextUnitId,
      @RequestParam(value = "bcp47Tag", required = true) String bcp47Tag)
      throws InvalidTextUnitSearchParameterException {

    Locale locale = localeService.findByBcp47Tag(bcp47Tag);
    return tmHistoryService.findHistory(tmTextUnitId, locale.getId());
  }

  void checkMandatoryParamatersForSearch(TextUnitSearchBody textUnitSearchBody)
      throws InvalidTextUnitSearchParameterException {
    if (CollectionUtils.isEmpty(textUnitSearchBody.getRepositoryIds())
        && CollectionUtils.isEmpty(textUnitSearchBody.getRepositoryNames())
        && CollectionUtils.isEmpty(textUnitSearchBody.getTmTextUnitIds())) {
      throw new InvalidTextUnitSearchParameterException(
          "repositoryIds[], repositoryNames[] or tmTextUnitIds[] must be provided");
    }
  }

  TextUnitSearcherParameters textUnitSearchBodyToTextUnitSearcherParameters(
      TextUnitSearchBody textUnitSearchBody) throws InvalidTextUnitSearchParameterException {

    TextUnitSearcherParameters textUnitSearcherParameters = new TextUnitSearcherParameters();

    textUnitSearcherParameters.setSearchType(textUnitSearchBody.getSearchType());
    textUnitSearcherParameters.setRepositoryIds(textUnitSearchBody.getRepositoryIds());
    textUnitSearcherParameters.setRepositoryNames(textUnitSearchBody.getRepositoryNames());
    textUnitSearcherParameters.setTmTextUnitIds(textUnitSearchBody.getTmTextUnitIds());
    textUnitSearcherParameters.setTextSearch(textUnitSearchBody.getTextSearch());
    textUnitSearcherParameters.setName(textUnitSearchBody.getName());
    textUnitSearcherParameters.setSource(
        emptyOrString(textUnitSearchBody.getSource(), textUnitSearchBody.searchType));
    textUnitSearcherParameters.setTarget(
        emptyOrString(textUnitSearchBody.getTarget(), textUnitSearchBody.searchType));
    textUnitSearcherParameters.setAssetPath(textUnitSearchBody.getAssetPath());
    textUnitSearcherParameters.setAssetTextUnitUsages(textUnitSearchBody.getAssetTextUnitUsages());
    textUnitSearcherParameters.setPluralFormOther(textUnitSearchBody.getPluralFormOther());
    textUnitSearcherParameters.setPluralFormsFiltered(textUnitSearchBody.isPluralFormFiltered());
    textUnitSearcherParameters.setPluralFormsExcluded(textUnitSearchBody.isPluralFormExcluded());
    textUnitSearcherParameters.setLocaleTags(textUnitSearchBody.getLocaleTags());
    textUnitSearcherParameters.setUsedFilter(textUnitSearchBody.getUsedFilter());
    textUnitSearcherParameters.setStatusFilter(textUnitSearchBody.getStatusFilter());
    textUnitSearcherParameters.setGlossaryStatusFilter(
        textUnitSearchBody.getGlossaryStatusFilter());
    textUnitSearcherParameters.setDoNotTranslateFilter(
        textUnitSearchBody.getDoNotTranslateFilter());
    textUnitSearcherParameters.setTmTextUnitCreatedBefore(
        textUnitSearchBody.getTmTextUnitCreatedBefore());
    textUnitSearcherParameters.setTmTextUnitCreatedAfter(
        textUnitSearchBody.getTmTextUnitCreatedAfter());
    textUnitSearcherParameters.setTmTextUnitVariantCreatedBefore(
        textUnitSearchBody.getTmTextUnitVariantCreatedBefore());
    textUnitSearcherParameters.setTmTextUnitVariantCreatedAfter(
        textUnitSearchBody.getTmTextUnitVariantCreatedAfter());
    textUnitSearcherParameters.setBranchId(textUnitSearchBody.getBranchId());
    textUnitSearcherParameters.setLimit(textUnitSearchBody.getLimit());
    textUnitSearcherParameters.setOffset(textUnitSearchBody.getOffset());
    textUnitSearcherParameters.setOrderByTextUnitID(textUnitSearchBody.isOrderedByTextUnitId());

    return textUnitSearcherParameters;
  }

  /**
   * To search for the empty string, allow to pass \0000 unicode escape sequence to EXACT search. It
   * will convert that character into the empty string
   */
  String emptyOrString(String string, SearchType searchType) {
    return string != null && SearchType.EXACT.equals(searchType) && string.equals("\\u0000")
        ? ""
        : string;
  }

  /** Saves the current translation, optionally recording feedback on the exact reviewed variant. */
  // A waiting retry must see the acceptance receipt committed by the previous row-lock holder.
  @Transactional(isolation = Isolation.READ_COMMITTED)
  @RequestMapping(method = RequestMethod.POST, value = "/api/textunits")
  public TextUnitDTO saveTextUnit(@RequestBody TextUnitSaveRequest request) {
    // Receipt lookup must happen before baseline validation: an exact feedback retry must not
    // conflict merely because its successful first attempt (or a later edit) changed the target.
    java.util.function.Supplier<TextUnitDTO> write =
        () ->
            request.hasExpectedVariantId()
                ? saveGuard.save(
                    request.getTmTextUnitId(),
                    request.getLocaleId(),
                    request.getExpectedVariantId(),
                    () -> addTextUnit(request))
                : addTextUnit(request);
    if (!request.hasReviewFeedbackMetadata()) return write.get();
    return reviewFeedback.save(
        request,
        request.getReviewedVariantId(),
        request.getFeedbackOperationId(),
        request.getReviewFeedback(),
        write);
  }

  @RequestMapping(method = RequestMethod.GET, value = "/api/textunits/{id}/feedback-baseline")
  public ReviewFeedbackWS.Baseline feedbackBaseline(
      @PathVariable Long id, @RequestParam Long localeId, @RequestParam Long tmTextUnitVariantId) {
    var baseline = reviewFeedback.baseline(id, localeId, tmTextUnitVariantId);
    return new ReviewFeedbackWS.Baseline(baseline.target(), baseline.ai(), baseline.kind());
  }

  public TextUnitDTO addTextUnit(TextUnitDTO textUnitDTO) {
    userService.checkUserCanEditLocale(textUnitDTO.getLocaleId());

    logger.debug("Add TextUnit");
    textUnitDTO.setTarget(NormalizationUtils.normalize(textUnitDTO.getTarget()));
    // PM/admin Workbench "Save anyway" and direct status changes intentionally override integrity.
    if (!userService.isCurrentUserAdminOrPm()) {
      try {
        tmTextUnitIntegrityCheckService.checkTMTextUnitIntegrity(
            textUnitDTO.getTmTextUnitId(), textUnitDTO.getTarget(), textUnitDTO.getLocaleId());
      } catch (IntegrityCheckException exception) {
        throw new ResponseStatusException(
            HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage(), exception);
      }
    }
    TMTextUnitCurrentVariant addTMTextUnitCurrentVariant =
        tmService.addTMTextUnitCurrentVariant(
            textUnitDTO.getTmTextUnitId(),
            textUnitDTO.getLocaleId(),
            textUnitDTO.getTarget(),
            textUnitDTO.getTargetComment(),
            textUnitDTO.getStatus(),
            textUnitDTO.isIncludedInLocalizedFile());

    textUnitDTO.setTmTextUnitCurrentVariantId(addTMTextUnitCurrentVariant.getId());
    TMTextUnitVariant savedVariant = addTMTextUnitCurrentVariant.getTmTextUnitVariant();
    textUnitDTO.setTmTextUnitVariantId(savedVariant.getId());
    textUnitDTO.setTranslationCreatedByUsername(
        savedVariant.getCreatedByUser() == null
            ? null
            : savedVariant.getCreatedByUser().getUsername());
    return textUnitDTO;
  }

  /**
   * Imports translations asynchronously by default. Explicit UPSERT mode synchronously previews or
   * applies source identities and target translations on existing assets.
   */
  @RequestMapping(method = RequestMethod.POST, value = "/api/textunitsBatch")
  public Object importTextUnitBatch(@RequestBody String string) {

    ImportTextUnitsBatch importTextUnitsBatch = new ImportTextUnitsBatch();

    ObjectMapper objectMapper = ObjectMapper.withNoFailOnUnknownProperties();
    try {
      List<TextUnitDTO> textUnitDTOs =
          objectMapper.readValue(string, new TypeReference<List<TextUnitDTO>>() {});
      importTextUnitsBatch.setTextUnits(textUnitDTOs);
    } catch (Exception e) {
      logger.debug("can't convert to list, try new formatTextUnitBatchImporterServiceTest", e);
      try {
        importTextUnitsBatch = objectMapper.readValue(string, ImportTextUnitsBatch.class);
      } catch (Exception e2) {
        throw new IllegalArgumentException("Can't deserialize text unit batch", e2);
      }
    }

    if (importTextUnitsBatch == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Text unit batch is required");
    }
    if (importTextUnitsBatch.getMode() == ImportTextUnitsBatch.Mode.UPSERT) {
      textUnitUpsertService.requireCurrentAdmin();
      if (importTextUnitsBatch.isIntegrityCheckSkipped()
          || importTextUnitsBatch.isIntegrityCheckKeepStatusIfFailedAndSameTarget()) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "UPSERT does not support integrity-check bypass flags");
      }
      return textUnitUpsertService.upsert(
          importTextUnitsBatch.getTextUnits(), importTextUnitsBatch.isDryRun());
    }

    PollableFuture<Void> pollableFuture =
        textUnitBatchImporterService.asyncImportTextUnits(
            importTextUnitsBatch.getTextUnits(),
            fromLegacy(
                importTextUnitsBatch.isIntegrityCheckSkipped(),
                importTextUnitsBatch.isIntegrityCheckKeepStatusIfFailedAndSameTarget()),
            BulkImportLineageService.SOURCE_BATCH_API);
    return pollableFuture.getPollableTask();
  }

  /**
   * Deletes the TextUnit.
   *
   * <p>Corresponds to updating the TmTextUnitCurrentVariant entry. This doesn't remove the
   * translation from the system, it just removes it from being the current translation.
   *
   * @param textUnitId TextUnit id (maps to {@link TMTextUnitCurrentVariant#id})
   */
  @RequestMapping(method = RequestMethod.DELETE, value = "/api/textunits/{textUnitId}")
  public void deleteTMTextUnitCurrentVariant(@PathVariable Long textUnitId) {
    logger.debug("Delete textUnitId, id: {}", textUnitId);
    tmTextUnitCurrentVariantService.removeCurrentVariant(textUnitId);
  }

  @RequestMapping(
      method = RequestMethod.POST,
      value = "/api/textunits/current-variants/delete-batch")
  public DeleteTMTextUnitCurrentVariantsResponse deleteTMTextUnitCurrentVariants(
      @RequestBody DeleteTMTextUnitCurrentVariantsBody body) {
    int deletedCount =
        tmTextUnitCurrentVariantService.removeCurrentVariants(body.tmTextUnitCurrentVariantIds());
    return new DeleteTMTextUnitCurrentVariantsResponse(deletedCount);
  }

  @RequestMapping(
      method = RequestMethod.POST,
      value = "/api/textunits/current-variants/update-status-batch")
  public UpdateTMTextUnitCurrentVariantsStatusResponse updateTMTextUnitCurrentVariantsStatus(
      @RequestBody UpdateTMTextUnitCurrentVariantsStatusBody body) {
    int updatedCount =
        tmTextUnitCurrentVariantService.updateCurrentVariantStatuses(
            body.tmTextUnitCurrentVariantIds(), body.status(), body.includedInLocalizedFile());
    return new UpdateTMTextUnitCurrentVariantsStatusResponse(updatedCount);
  }

  @RequestMapping(method = RequestMethod.POST, value = "/api/textunits/check")
  public TMTextUnitIntegrityCheckResult checkTMTextUnit(
      @RequestBody TextUnitCheckBody textUnitCheckBody) {
    logger.debug("Checking TextUnit, id: {}", textUnitCheckBody.getTmTextUnitId());

    Stopwatch stopwatch = Stopwatch.createStarted();
    String resultTag = "error";
    TMTextUnitIntegrityCheckResult result = new TMTextUnitIntegrityCheckResult();
    try {
      tmTextUnitIntegrityCheckService.checkTMTextUnitIntegrity(
          textUnitCheckBody.getTmTextUnitId(),
          textUnitCheckBody.getContent(),
          textUnitCheckBody.getLocaleId());
      result.setCheckResult(true);
      resultTag = "success";
    } catch (IntegrityCheckException e) {
      logger.info(
          "Integrity check failed for string with tmTextUnitId: {}, contentLength: {}, failure: {}",
          textUnitCheckBody.getTmTextUnitId(),
          textUnitCheckBody.getContent() != null ? textUnitCheckBody.getContent().length() : 0,
          e.getMessage());
      result.setCheckResult(false);
      result.setFailureDetail(e.getMessage());
      resultTag = "failure";
    } finally {
      recordIntegrityCheckDuration(textUnitCheckBody.getTmTextUnitId(), resultTag, stopwatch);
    }

    return result;
  }

  private void recordIntegrityCheckDuration(
      Long tmTextUnitId, String resultTag, Stopwatch stopwatch) {
    Duration elapsed = stopwatch.elapsed();
    long elapsedMillis = elapsed.toMillis();
    meterRegistry
        .timer("TextUnitWS.integrityCheckDuration", Tags.of("result", resultTag))
        .record(elapsed);

    if (elapsedMillis >= INTEGRITY_CHECK_SLOW_LOG_THRESHOLD_MS) {
      logger.info(
          "Text unit integrity check completed: result={}, elapsedMs={}, tmTextUnitId={}",
          resultTag,
          elapsedMillis,
          tmTextUnitId);
    } else {
      logger.debug(
          "Text unit integrity check completed: result={}, elapsedMs={}, tmTextUnitId={}",
          resultTag,
          elapsedMillis,
          tmTextUnitId);
    }
  }

  /**
   * Bulk update of text unit statistics information.
   *
   * <p>This creates or updates TMTextUnit Statistics entries with the latest data provided for a
   * specific asset path in a specific repository.
   *
   * @param repositoryName The repository name for the text units in scope.
   * @param assetPath The asset path for the text units in scope.
   * @param textUnitStatistics A list of objects containing information used in matching the
   *     statistics with specific text units and the target information to update.
   * @return A pollable task.
   * @throws RepositoryNameNotFoundException If the name of the repository is not found in the
   *     database.
   * @throws AssetPathNotFoundException If the asset path is not found in the database.
   */
  @RequestMapping(method = RequestMethod.POST, value = "/api/textunits/statistics")
  public PollableTask importStatistics(
      @RequestParam(value = "repositoryName") String repositoryName,
      @RequestParam(value = "assetPath") String assetPath,
      @RequestBody List<ImportTextUnitStatisticsBody> textUnitStatistics)
      throws RepositoryNameNotFoundException, AssetPathNotFoundException {
    logger.debug("Import TextUnit Statistics");

    Repository repository = repositoryRepository.findByName(repositoryName);
    if (repository == null) {
      throw new RepositoryNameNotFoundException(
          String.format("Repository with name '%s' can not be found!", repositoryName));
    }

    Asset asset = assetRepository.findByPathAndRepositoryId(assetPath, repository.getId());
    if (asset == null) {
      throw new AssetPathNotFoundException(
          String.format("Asset with path '%s' can not be found!", assetPath));
    }

    PollableFuture<Void> pollableFuture =
        tmTextUnitStatisticService.importStatistics(
            repository.getSourceLocale(), asset, textUnitStatistics);

    return pollableFuture.getPollableTask();
  }

  @RequestMapping(
      method = RequestMethod.GET,
      value = "/api/assetTextUnits/{assetTextUnitId}/usages")
  public Set<String> getAssetTextUnitUsages(@PathVariable Long assetTextUnitId)
      throws AssetTextUnitWithIdNotFoundException {
    logger.debug("Get usages of asset text unit for id: {}", assetTextUnitId);
    AssetTextUnit assetTextUnit = assetTextUnitRepository.findById(assetTextUnitId).orElse(null);

    if (assetTextUnit == null) {
      throw new AssetTextUnitWithIdNotFoundException(assetTextUnitId);
    }

    return assetTextUnit.getUsages();
  }

  /**
   * Gets the GitBlame information that matches the search parameters.
   *
   * <p>It uses a filter logic. The dataset will be filtered down as more criteria are specified.
   *
   * @param repositoryIds mandatory if repositoryNames or tmTextUnitId not provided
   * @param repositoryNames mandatory if repositoryIds or tmTextUnitId not provided
   * @param tmTextUnitId mandatory if repositoryIds or repositoryNames not provided
   * @param usedFilter optional
   * @param statusFilter optional
   * @param doNotTranslateFilter optional
   * @param limit optional, default 10
   * @param offset optional, default 0
   * @return the GitBlame that matches the search parameters
   * @throws InvalidTextUnitSearchParameterException
   */
  @JsonView(View.GitBlameWithUsage.class)
  @RequestMapping(method = RequestMethod.GET, value = "/api/textunits/gitBlameWithUsages")
  public List<GitBlameWithUsage> getGitBlameWithUsages(
      @RequestParam(value = "repositoryIds[]", required = false) ArrayList<Long> repositoryIds,
      @RequestParam(value = "repositoryNames[]", required = false)
          ArrayList<String> repositoryNames,
      @RequestParam(value = "tmTextUnitId", required = false) Long tmTextUnitId,
      @RequestParam(value = "usedFilter", required = false) UsedFilter usedFilter,
      @RequestParam(value = "statusFilter", required = false) StatusFilter statusFilter,
      @RequestParam(value = "doNotTranslateFilter", required = false) Boolean doNotTranslateFilter,
      @RequestParam(value = "limit", required = false, defaultValue = "10") Integer limit,
      @RequestParam(value = "offset", required = false, defaultValue = "0") Integer offset)
      throws InvalidTextUnitSearchParameterException {

    logger.debug("getGitBlameWithUsages");

    if (CollectionUtils.isEmpty(repositoryIds)
        && CollectionUtils.isEmpty(repositoryNames)
        && tmTextUnitId == null) {
      throw new InvalidTextUnitSearchParameterException(
          "repositoryIds[], repositoryNames[] or tmTextUnitId must be provided");
    }

    TextUnitSearcherParameters textUnitSearcherParameters = new TextUnitSearcherParameters();
    textUnitSearcherParameters.setRepositoryIds(repositoryIds);
    textUnitSearcherParameters.setRepositoryNames(repositoryNames);
    textUnitSearcherParameters.setTmTextUnitIds(tmTextUnitId);
    textUnitSearcherParameters.setUsedFilter(usedFilter);
    textUnitSearcherParameters.setStatusFilter(statusFilter);
    textUnitSearcherParameters.setDoNotTranslateFilter(doNotTranslateFilter);

    textUnitSearcherParameters.setForRootLocale(true);
    textUnitSearcherParameters.setPluralFormsFiltered(false);
    textUnitSearcherParameters.setLimit(limit);
    textUnitSearcherParameters.setOffset(offset);

    List<GitBlameWithUsage> gitBlameWithUsages =
        gitBlameService.getGitBlameWithUsages(textUnitSearcherParameters);
    return gitBlameWithUsages;
  }

  /**
   * Save the GitBlame information of the text units.
   *
   * @param gitBlameWithUsages
   * @return
   */
  @RequestMapping(method = RequestMethod.POST, value = "/api/textunits/gitBlameWithUsagesBatch")
  public PollableTask saveGitBlameWithUsages(
      @RequestBody List<GitBlameWithUsage> gitBlameWithUsages) {
    logger.debug("saveGitBlameWithUsages");
    PollableFuture<Void> pollableFuture =
        gitBlameService.saveGitBlameWithUsages(gitBlameWithUsages);
    return pollableFuture.getPollableTask();
  }

  public record DeleteTMTextUnitCurrentVariantsBody(List<Long> tmTextUnitCurrentVariantIds) {}

  public record DeleteTMTextUnitCurrentVariantsResponse(int deletedCount) {}

  public record UpdateTMTextUnitCurrentVariantsStatusBody(
      List<Long> tmTextUnitCurrentVariantIds,
      TMTextUnitVariant.Status status,
      boolean includedInLocalizedFile) {}

  public record UpdateTMTextUnitCurrentVariantsStatusResponse(int updatedCount) {}
}
