package com.box.l10n.mojito.rest.asset;

import static com.box.l10n.mojito.quartz.QuartzSchedulerManager.DEFAULT_SCHEDULER_NAME;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.PushRun;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.TMXliff;
import com.box.l10n.mojito.okapi.asset.UnsupportedAssetFilterTypeException;
import com.box.l10n.mojito.quartz.QuartzJobInfo;
import com.box.l10n.mojito.quartz.QuartzPollableTaskScheduler;
import com.box.l10n.mojito.rest.View;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.security.RepositoryTokenAccess;
import com.box.l10n.mojito.service.NormalizationUtils;
import com.box.l10n.mojito.service.asset.AssetRepository;
import com.box.l10n.mojito.service.asset.AssetService;
import com.box.l10n.mojito.service.assetExtraction.LeveragingType;
import com.box.l10n.mojito.service.pollableTask.PollableFuture;
import com.box.l10n.mojito.service.pushrun.PushRunRepository;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.tm.AssetLocalizeAsyncJobEligibility;
import com.box.l10n.mojito.service.tm.AssetLocalizeAsyncJobSubmissionService;
import com.box.l10n.mojito.service.tm.AssetLocalizeFanoutService;
import com.box.l10n.mojito.service.tm.GenerateLocalizedAssetJob;
import com.box.l10n.mojito.service.tm.GenerateMultiLocalizedAssetJob;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMXliffRepository;
import com.fasterxml.jackson.annotation.JsonView;
import com.google.common.base.MoreObjects;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * @author aloison
 */
@RestController
public class AssetWS {

  /** logger */
  static Logger logger = LoggerFactory.getLogger(AssetWS.class);

  @Autowired RepositoryTokenAccess repositoryTokenAccess;

  @Autowired RepositoryRepository repositoryRepository;

  @Autowired AssetRepository assetRepository;

  @Autowired RepositoryLocaleRepository repositoryLocaleRepository;

  @Autowired TMService tmService;

  @Autowired AssetService assetService;

  @Autowired TMXliffRepository tmXliffRepository;

  @Autowired PushRunRepository pushRunRepository;

  @Autowired QuartzPollableTaskScheduler quartzPollableTaskScheduler;

  @Autowired(required = false)
  AssetLocalizeAsyncJobSubmissionService assetLocalizeAsyncJobSubmissionService;

  @Autowired(required = false)
  AssetLocalizeFanoutService assetLocalizeFanoutService;

  @Autowired MeterRegistry meterRegistry;

  @Value("${l10n.assetWS.quartz.schedulerName:" + DEFAULT_SCHEDULER_NAME + "}")
  String schedulerName;

  @Value("${l10n.org.async-job-queue.enabled:false}")
  boolean asyncJobQueueEnabled;

  @Value("${l10n.org.async-job-queue.asset-localize.enabled:false}")
  boolean asyncJobQueueAssetLocalizeEnabled;

  @Value("${l10n.org.async-job-queue.asset-localize.producer-enabled:true}")
  boolean asyncJobQueueAssetLocalizeProducerEnabled = true;

  @Value("${l10n.org.async-job-queue.asset-localize.fanout-enabled:false}")
  boolean asyncJobQueueAssetLocalizeFanoutEnabled;

  /**
   * Gets the list of {@link Asset} for a given {@link Repository} and other optional filters
   *
   * @param repositoryId {@link Repository#id}
   * @param path {@link Asset#path}
   * @param deleted
   * @param virtualContent
   * @return the list of {@link Asset} for a given {@link Repository}
   */
  @JsonView(View.AssetSummary.class)
  @RequestMapping(value = "/api/assets", method = RequestMethod.GET)
  public List<Asset> getAssets(
      @RequestParam(value = "repositoryId") Long repositoryId,
      @RequestParam(value = "path", required = false) String path,
      @RequestParam(value = "deleted", required = false) Boolean deleted,
      @RequestParam(value = "virtual", required = false) Boolean virtual,
      @RequestParam(value = "branchId", required = false) Long branchId) {

    if (repositoryTokenAccess.isScoped()) {
      repositoryTokenAccess.requireBranch(repositoryId, branchId);
    }
    return assetService.findAll(repositoryId, path, deleted, virtual, branchId);
  }

  /**
   * Creates the source asset and kicks off extraction process
   *
   * @param sourceAsset The source asset to be imported
   * @return The created asset
   * @throws java.util.concurrent.ExecutionException
   * @throws java.lang.InterruptedException
   */
  @RequestMapping(value = "/api/assets", method = RequestMethod.POST)
  public SourceAsset importSourceAsset(@RequestBody SourceAsset sourceAsset) throws Throwable {
    if (repositoryTokenAccess.isScoped()) {
      if (sourceAsset.getBranchCreatedByUsername() != null
          || (sourceAsset.getBranchNotifiers() != null
              && !sourceAsset.getBranchNotifiers().isEmpty())
          || sourceAsset.getPushRunName() != null) {
        throw new AccessDeniedException(
            "Source upload cannot assign users, notifiers or run tracking");
      }
      if (sourceAsset.getRepositoryId() == null) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A repository ID is required");
      }
    }
    logger.debug("Importing source asset");

    meterRegistry
        .counter(
            "assetWS.importSourceAsset",
            Tags.of(
                "repositoryId", sourceAsset.getRepositoryId().toString(),
                "branch", MoreObjects.firstNonNull(sourceAsset.getBranch(), " - ")))
        .increment();

    Repository repository =
        repositoryRepository
            .findNoGraphById(sourceAsset.getRepositoryId())
            .orElseThrow(
                () -> new RepositoryWithIdNotFoundException(sourceAsset.getRepositoryId()));

    if (repositoryTokenAccess.isScoped()) {
      repositoryTokenAccess.requireRepository(repository);
    }
    PushRun pushRun =
        StringUtils.isNotBlank(sourceAsset.getPushRunName())
            ? getOrCreatePushRun(sourceAsset.getPushRunName(), repository)
            : null;

    String normalizedContent = NormalizationUtils.normalize(sourceAsset.getContent());
    LeveragingType leveragingType =
        MoreObjects.firstNonNull(sourceAsset.getLeveragingType(), LeveragingType.LEGACY_SOURCE);
    PollableFuture<Asset> assetFuture =
        assetService.addOrUpdateAssetAndProcessIfNeeded(
            sourceAsset.getRepositoryId(),
            sourceAsset.getPath(),
            normalizedContent,
            sourceAsset.isExtractedContent(),
            sourceAsset.getBranch(),
            sourceAsset.getBranchCreatedByUsername(),
            sourceAsset.getBranchNotifiers(),
            pushRun != null ? pushRun.getId() : null,
            sourceAsset.getFilterConfigIdOverride(),
            sourceAsset.getFilterOptions(),
            leveragingType);

    try {
      sourceAsset.setAddedAssetId(assetFuture.get().getId());
    } catch (ExecutionException ee) {
      throw ee.getCause();
    }

    sourceAsset.setPollableTask(assetFuture.getPollableTask());

    return sourceAsset;
  }

  /**
   * Localizes the payload content with translations of a given {@link Asset}.
   *
   * <p>This is usually to translate an asset that was slightly modified (for example during
   * development or when using different branches) compared to the asset version stored in the
   * database (usually synchronized with a CI tool).
   *
   * @param assetId {@link Asset#id}
   * @param localeId {@link Locale#id}
   * @param localizedAssetBody the payload to be localized with optional parameters
   * @return the localized payload as a {@link LocalizedAssetBody}
   */
  @RequestMapping(value = "/api/assets/{assetId}/localized/{localeId}", method = RequestMethod.POST)
  public LocalizedAssetBody getLocalizedAssetForContent(
      @PathVariable("assetId") long assetId,
      @PathVariable("localeId") long localeId,
      @RequestBody LocalizedAssetBody localizedAssetBody)
      throws UnsupportedAssetFilterTypeException {

    if (repositoryTokenAccess.isScoped()) {
      validateAssetId(assetId, localizedAssetBody.getAssetId());
      repositoryTokenAccess.requireExport(assetId, localizedAssetBody.getPullRunName());
    }
    logger.debug(
        "Localizing content payload with asset id = {}, and locale id = {}", assetId, localeId);

    Asset asset = assetRepository.getReferenceById(assetId);

    RepositoryLocale repositoryLocale =
        repositoryLocaleRepository.findByRepositoryIdAndLocaleId(
            asset.getRepository().getId(), localeId);

    meterRegistry
        .counter(
            "assetWS.getLocalizedAssetForContent",
            Tags.of("repositoryId", asset.getRepository().getId().toString()))
        .increment();

    String normalizedContent = NormalizationUtils.normalize(localizedAssetBody.getContent());

    TMService.LocalizedResult result;
    try {
      result =
          tmService.generateLocalizedWithProgress(
              asset,
              normalizedContent,
              repositoryLocale,
              localizedAssetBody.getOutputBcp47tag(),
              localizedAssetBody.getFilterConfigIdOverride(),
              localizedAssetBody.getFilterOptions(),
              localizedAssetBody.getStatus(),
              localizedAssetBody.getInheritanceMode(),
              localizedAssetBody.getPullRunName(),
              localizedAssetBody.isPullWithNoSource(),
              localizedAssetBody.getPullWithNoSourceBranches(),
              localizedAssetBody.isIncludeProgress());
    } catch (IllegalArgumentException | UnsupportedAssetFilterTypeException e) {
      if (isPullWithNoSourceRequested(localizedAssetBody)) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
      }
      throw e;
    }

    localizedAssetBody.setContent(result.content());
    localizedAssetBody.setProgress(result.progress());

    if (localizedAssetBody.getOutputBcp47tag() != null) {
      localizedAssetBody.setBcp47Tag(localizedAssetBody.getOutputBcp47tag());
    } else {
      localizedAssetBody.setBcp47Tag(repositoryLocale.getLocale().getBcp47Tag());
    }

    return localizedAssetBody;
  }

  private boolean isPullWithNoSourceRequested(LocalizedAssetBody localizedAssetBody) {
    return localizedAssetBody.isPullWithNoSource()
        || (localizedAssetBody.getPullWithNoSourceBranches() != null
            && !localizedAssetBody.getPullWithNoSourceBranches().isEmpty());
  }

  @RequestMapping(value = "/api/assets/{assetId}/localized", method = RequestMethod.POST)
  public PollableTask getLocalizedAssetForContentAsync(
      @PathVariable("assetId") long assetId, @RequestBody LocalizedAssetBody localizedAssetBody)
      throws UnsupportedAssetFilterTypeException {

    if (repositoryTokenAccess.isScoped()) {
      repositoryTokenAccess.requireExport(assetId, localizedAssetBody.getPullRunName());
    }
    validateAssetId(assetId, localizedAssetBody.getAssetId());
    if (localizedAssetBody.getAssetId() == null) {
      localizedAssetBody.setAssetId(assetId);
    }

    Asset asset = assetRepository.getReferenceById(assetId);
    String repositoryId = asset.getRepository().getId().toString();
    recordLocalizedAssetMetric(
        () ->
            meterRegistry
                .counter(
                    "assetWS.getLocalizedAssetForContentAsync",
                    Tags.of("repositoryId", repositoryId))
                .increment());

    localizedAssetBody.setProgress(null);
    QuartzJobInfo<LocalizedAssetBody, LocalizedAssetBody> quartzJobInfo =
        QuartzJobInfo.newBuilder(GenerateLocalizedAssetJob.class)
            .withInlineInput(false)
            .withInput(localizedAssetBody)
            .withScheduler(schedulerName)
            .build();
    PollableFuture<LocalizedAssetBody> localizedAssetBodyPollableFuture =
        scheduleLocalizedAssetJob(quartzJobInfo);
    return localizedAssetBodyPollableFuture.getPollableTask();
  }

  PollableFuture<LocalizedAssetBody> scheduleLocalizedAssetJob(
      QuartzJobInfo<LocalizedAssetBody, LocalizedAssetBody> quartzJobInfo) {
    boolean useAsyncQueue =
        isAssetLocalizeAsyncQueueEnabled()
            && AssetLocalizeAsyncJobEligibility.isEligible(quartzJobInfo.getInput());
    String route = useAsyncQueue ? "assetlocalize" : "quartz";
    long startNanos = System.nanoTime();
    PollableFuture<LocalizedAssetBody> pollableFuture;
    try {
      if (useAsyncQueue) {
        if (assetLocalizeAsyncJobSubmissionService == null) {
          throw new IllegalStateException(
              "Asset localize async queue is enabled but the submission service is unavailable");
        }
        pollableFuture = assetLocalizeAsyncJobSubmissionService.scheduleJob(quartzJobInfo);
      } else {
        pollableFuture = quartzPollableTaskScheduler.scheduleJob(quartzJobInfo);
      }
    } catch (RuntimeException e) {
      recordLocalizedAssetAsyncSchedule(route, "failed", System.nanoTime() - startNanos);
      throw e;
    }
    // Diagnostics cannot turn an acknowledged admission into a failed scheduling attempt.
    recordLocalizedAssetAsyncSchedule(route, "succeeded", System.nanoTime() - startNanos);
    return pollableFuture;
  }

  private boolean isAssetLocalizeAsyncQueueEnabled() {
    return asyncJobQueueEnabled
        && asyncJobQueueAssetLocalizeEnabled
        && asyncJobQueueAssetLocalizeProducerEnabled;
  }

  private void recordLocalizedAssetAsyncSchedule(String route, String result, long durationNanos) {
    Tags tags = Tags.of("route", route, "result", result);
    recordLocalizedAssetMetric(
        () ->
            meterRegistry
                .counter("assetWS.getLocalizedAssetForContentAsync.schedule", tags)
                .increment());
    recordLocalizedAssetMetric(
        () ->
            meterRegistry
                .timer("assetWS.getLocalizedAssetForContentAsync.schedule.latency", tags)
                .record(durationNanos, TimeUnit.NANOSECONDS));
  }

  private void recordLocalizedAssetMetric(Runnable recording) {
    try {
      recording.run();
    } catch (Throwable failure) {
      rethrowJvmFatal(failure);
      try {
        logger.warn("Failed to record localized asset scheduling metric", failure);
      } catch (Throwable loggingFailure) {
        rethrowJvmFatal(loggingFailure);
        // Do not recurse into diagnostics or reject accepted work when logging also fails.
      }
    }
  }

  private static void rethrowJvmFatal(Throwable failure) {
    if (failure instanceof VirtualMachineError || failure instanceof ThreadDeath) {
      throw (Error) failure;
    }
    Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
    ArrayDeque<Throwable> pending = new ArrayDeque<>();
    pending.add(failure);
    while (!pending.isEmpty()) {
      Throwable current = pending.removeFirst();
      if (!visited.add(current)) {
        continue;
      }
      if (current instanceof VirtualMachineError || current instanceof ThreadDeath) {
        throw (Error) current;
      }
      if (current.getCause() != null) {
        pending.addLast(current.getCause());
      }
      for (Throwable suppressed : current.getSuppressed()) {
        pending.addLast(suppressed);
      }
    }
  }

  /**
   * Localizes the payload content with translations of a given {@link Asset} in parallel.
   *
   * @param assetId
   * @param multiLocalizedAssetBody
   * @return
   */
  @RequestMapping(value = "/api/assets/{assetId}/localized/parallel", method = RequestMethod.POST)
  public PollableTask getLocalizedAssetForContentParallel(
      @PathVariable("assetId") long assetId,
      @RequestBody MultiLocalizedAssetBody multiLocalizedAssetBody) {

    if (repositoryTokenAccess.isScoped()) {
      repositoryTokenAccess.requireExport(assetId, multiLocalizedAssetBody.getPullRunName());
    }
    validateAssetId(assetId, multiLocalizedAssetBody.getAssetId());
    if (multiLocalizedAssetBody.getAssetId() == null) {
      multiLocalizedAssetBody.setAssetId(assetId);
    }

    multiLocalizedAssetBody.setSchedulerName(schedulerName);

    Asset asset = assetRepository.getReferenceById(assetId);
    meterRegistry
        .counter(
            "assetWS.getLocalizedAssetForContentParallel",
            Tags.of(
                "repositoryId",
                asset.getRepository().getId().toString(),
                "repositoryName",
                asset.getRepository().getName()))
        .increment();

    if (isAssetLocalizeAsyncQueueEnabled()
        && asyncJobQueueAssetLocalizeFanoutEnabled
        && multiLocalizedAssetBody.getPullRunName() == null) {
      if (assetLocalizeFanoutService == null) {
        throw new IllegalStateException("Durable asset fanout service is unavailable");
      }
      return assetLocalizeFanoutService.schedule(multiLocalizedAssetBody);
    }

    QuartzJobInfo<MultiLocalizedAssetBody, MultiLocalizedAssetBody> quartzJobInfo =
        QuartzJobInfo.newBuilder(GenerateMultiLocalizedAssetJob.class)
            .withInlineInput(false)
            .withInput(multiLocalizedAssetBody)
            .withScheduler(multiLocalizedAssetBody.getSchedulerName())
            .build();
    PollableFuture<MultiLocalizedAssetBody> multiLocalizedAssetBodyPollableFuture =
        quartzPollableTaskScheduler.scheduleJob(quartzJobInfo);
    return multiLocalizedAssetBodyPollableFuture.getPollableTask();
  }

  private static void validateAssetId(long pathAssetId, Long bodyAssetId) {
    if (bodyAssetId != null && bodyAssetId.longValue() != pathAssetId) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Body assetId must match path assetId");
    }
  }

  /**
   * Pseudo localizes the payload content with translations of a given {@link Asset}.
   *
   * @param assetId {@link Asset#id}
   * @param localizedAssetBody the payload to be localized with optional parameters
   * @return the pseudo localized payload as a {@link LocalizedAssetBody}
   */
  @RequestMapping(value = "/api/assets/{assetId}/pseudo", method = RequestMethod.POST)
  public LocalizedAssetBody getPseudoLocalizedAssetForContent(
      @PathVariable("assetId") long assetId, @RequestBody LocalizedAssetBody localizedAssetBody)
      throws UnsupportedAssetFilterTypeException {

    logger.debug("Pseudo localizing content payload with asset id = {}", assetId);

    Asset asset = assetRepository.getReferenceById(assetId);
    String normalizedContent = NormalizationUtils.normalize(localizedAssetBody.getContent());

    String generateLocalized =
        tmService.generatePseudoLocalized(
            asset, normalizedContent, localizedAssetBody.getFilterConfigIdOverride());

    localizedAssetBody.setContent(generateLocalized);
    localizedAssetBody.setProgress(null);

    return localizedAssetBody;
  }

  // TODO(P1) It would be nice to put this to be POST on .../localized/{localeId}
  // but it won't backward compatible so... The URL is taken by another POST
  // that is used as a GET because we needed to send the paylaod. Here would
  // be the logic URL usage
  @RequestMapping(
      value = "/api/assets/{assetId}/localized/{localeId}/import",
      method = RequestMethod.POST)
  public ImportLocalizedAssetBody importLocalizedAsset(
      @PathVariable("assetId") long assetId,
      @PathVariable("localeId") long localeId,
      @RequestBody ImportLocalizedAssetBody importLocalizedAssetBody) {

    logger.debug("Import localized asset with id = {}, and locale id = {}", assetId, localeId);
    String normalizedContent = NormalizationUtils.normalize(importLocalizedAssetBody.getContent());

    PollableFuture<Void> pollableFuture =
        tmService.importLocalizedAssetAsync(
            assetId,
            normalizedContent,
            localeId,
            importLocalizedAssetBody.getStatusForEqualTarget(),
            importLocalizedAssetBody.getFilterConfigIdOverride(),
            importLocalizedAssetBody.getFilterOptions());

    importLocalizedAssetBody.setPollableTask(pollableFuture.getPollableTask());

    return importLocalizedAssetBody;
  }

  /**
   * Exports all the translations (used and unused) of an {@link Asset} into XLIFF.
   *
   * @param assetId {@link Asset#id}
   * @param tmXliffId {@link TMXliff#id}
   * @return an XLIFF that contains all the translations of the {@link Asset}
   */
  @RequestMapping(
      method = RequestMethod.GET,
      value = "/api/assets/{assetId}/xliffExport/{tmXliffId}")
  @ResponseStatus(HttpStatus.OK)
  public XliffExportBody xliffExport(
      @PathVariable("assetId") long assetId, @PathVariable("tmXliffId") long tmXliffId) {
    TMXliff tmXliff = tmXliffRepository.findById(tmXliffId).orElse(null);
    XliffExportBody xliffExportBody = new XliffExportBody();
    xliffExportBody.setTmXliffId(tmXliffId);
    xliffExportBody.setContent(tmXliff.getContent());
    return xliffExportBody;
  }

  /**
   * Exports all the translations (used and unused) of an {@link Asset} into XLIFF asynchronously
   *
   * @param assetId {@link Asset#id}
   * @param bcp47tag bcp47 tag of translations to be exported
   * @param xliffExportBody
   * @return a {@link PollableTask} that generates XLIFF asynchronously in a {@link XliffExportBody}
   */
  @RequestMapping(method = RequestMethod.POST, value = "/api/assets/{assetId}/xliffExport")
  public XliffExportBody xliffExportAsync(
      @PathVariable("assetId") long assetId,
      @RequestParam("bcp47tag") String bcp47tag,
      @RequestBody XliffExportBody xliffExportBody) {
    TMXliff tmXliff = tmService.createTMXliff(assetId, bcp47tag, null, null);
    PollableFuture<String> pollableFuture =
        tmService.exportAssetAsXLIFFAsync(
            tmXliff.getId(), assetId, bcp47tag, PollableTask.INJECT_CURRENT_TASK);
    xliffExportBody.setTmXliffId(tmXliff.getId());
    xliffExportBody.setPollableTask(pollableFuture.getPollableTask());
    return xliffExportBody;
  }

  /**
   * Deletes one {@link Asset} by the {@link Asset#id}
   *
   * @param assetId
   * @return
   */
  @RequestMapping(value = "/api/assets/{assetId}", method = RequestMethod.DELETE)
  public void deleteAssetById(@PathVariable Long assetId) throws AssetWithIdNotFoundException {
    logger.debug("Deleting asset [{}]", assetId);

    Asset asset = assetRepository.findById(assetId).orElse(null);

    if (asset == null) {
      throw new AssetWithIdNotFoundException(assetId);
    }

    assetService.deleteAsset(asset);
  }

  /**
   * Deletes multiple {@link Asset} by the list of {@link Asset#id} for a given branch name
   *
   * @param ids
   * @return
   */
  @RequestMapping(value = "/api/assets", method = RequestMethod.DELETE)
  public PollableTask deleteAssetsOfBranches(
      @RequestParam(value = "branchId", required = false) Long branchId,
      @RequestBody Set<Long> ids) {
    if (repositoryTokenAccess.isScoped()) {
      repositoryTokenAccess.requireCleanup(branchId, ids);
    }
    logger.debug("Deleting assets: {} for branch id: {}", ids.toString(), branchId);
    PollableFuture<Void> pollableFuture = assetService.asyncDeleteAssetsOfBranch(ids, branchId);
    return pollableFuture.getPollableTask();
  }

  /**
   * Returns list of {@link Asset#id} for a given {@link Repository}
   *
   * @param repositoryId
   * @param deleted
   * @return
   */
  @RequestMapping(value = "/api/assets/ids", method = RequestMethod.GET)
  public Set<Long> getAssetIds(
      @RequestParam(value = "repositoryId", required = true) Long repositoryId,
      @RequestParam(value = "deleted", required = false) Boolean deleted,
      @RequestParam(value = "virtual", required = false) Boolean virtual,
      @RequestParam(value = "branchId", required = false) Long branchId) {

    // not the best to fetch the whole asset (especially for old one that have content, though with
    // branch that
    // will change. Wanted to use spring project but it is not working for some reason. Since soon
    // asset won't have
    // content anymore this actually ok.
    if (repositoryTokenAccess.isScoped()) {
      repositoryTokenAccess.requireBranch(repositoryId, branchId);
    }
    return assetService.findAllAssetIds(repositoryId, null, deleted, virtual, branchId);
  }

  private PushRun getOrCreatePushRun(String pushRunName, Repository repository) {
    PushRun pushRun;

    Optional<PushRun> existingPushRun =
        pushRunRepository.findByNameAndRepository(pushRunName, repository);
    if (existingPushRun.isPresent()) {
      pushRun = existingPushRun.get();
    } else {
      PushRun newPushRun = new PushRun();
      newPushRun.setName(pushRunName);
      newPushRun.setRepository(repository);
      pushRun = pushRunRepository.save(newPushRun);
    }

    return pushRun;
  }
}
