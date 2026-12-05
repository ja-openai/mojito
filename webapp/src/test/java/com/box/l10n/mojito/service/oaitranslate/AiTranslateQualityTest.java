package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.AssetTextUnit;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.entity.TMTextUnitVariantComment;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.openai.OpenAIClient;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesRequest;
import com.box.l10n.mojito.openai.OpenAIClient.ResponsesResponse;
import com.box.l10n.mojito.openai.OpenAIClientPool;
import com.box.l10n.mojito.quartz.QuartzPollableTaskScheduler;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.assetcontent.AssetContentBlobStorage;
import com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.pollableTask.PollableTaskBlobStorage;
import com.box.l10n.mojito.service.pollableTask.PollableTaskService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.screenshot.ScreenshotService;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.box.l10n.mojito.service.tm.importer.BulkImportLineageService.ImportContext;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService.TextUnitDTOWithVariantComment;
import com.box.l10n.mojito.service.tm.search.StatusFilter;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.service.tm.textunitdtocache.TextUnitDTOsCacheService;
import com.fasterxml.jackson.databind.JsonNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import reactor.util.retry.Retry;

public class AiTranslateQualityTest {

  @Test
  public void virtualAssetUsesSharedBilingualContextWithoutRawTemplateOrBranch() {
    TextUnitDTO selected = documentTextUnit(99L, "New item", null);
    selected.setBranchId(null);
    selected.setAssetPath("virtual-copy");
    Fixture fixture = new Fixture("fr", selected);
    var provider = mock(AiTranslateDocumentContextProvider.class);
    fixture.service.aiTranslateDocumentContextProvider = provider;
    when(provider.load(any(), any(), any(), any()))
        .thenReturn(
            java.util.Optional.of(
                new AiTranslateDocumentContextProvider.Snapshot(
                    50L,
                    500L,
                    "UNKNOWN",
                    List.of(
                        new AiTranslateDocumentContextProvider.Unit(
                            1L,
                            -1,
                            null,
                            "Welcome",
                            null,
                            "Bienvenue chez vous",
                            "current",
                            null,
                            List.of(),
                            false),
                        documentUnit(selected, -1, null)),
                    2,
                    true,
                    null,
                    null)));
    fixture.respondWith(
        request ->
            response(
                "completed",
                "{\"targets\":[{\"tmTextUnitId\":99,\"target\":\"Nouvel élément\"}]}"));

    fixture.run(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, "ASSET");

    assertThat(fixture.requests).hasSize(1);
    JsonNode input = fixture.input(fixture.requests.getFirst());
    assertThat(input.at("/document/coverage").asText()).isEqualTo("complete");
    assertThat(input.at("/document/order").asText()).isEqualTo("UNKNOWN");
    assertThat(input.at("/document/units/0/existingTarget/content").asText())
        .isEqualTo("Bienvenue chez vous");
    assertThat(fixture.imported).hasSize(1);
    assertThat(selected.getTarget()).isEqualTo("Nouvel élément");
    verify(fixture.service.assetTextUnitRepository, never())
        .findByAssetExtractionId(any(Long.class));
  }

  @Test
  public void unavailableAssetContextDoesNotUseLegacySourcePrefix() {
    TextUnitDTO selected = documentTextUnit(99L, "New item", null);
    Fixture fixture = new Fixture("fr", selected);
    var provider = mock(AiTranslateDocumentContextProvider.class);
    fixture.service.aiTranslateDocumentContextProvider = provider;
    when(provider.load(any(), any(), any(), any())).thenReturn(java.util.Optional.empty());
    fixture.respondWith(
        request ->
            response(
                "completed",
                "{\"targets\":[{\"tmTextUnitId\":99,\"target\":\"Nouvel élément\"}]}"));

    fixture.run(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, "ASSET");

    JsonNode input = fixture.input(fixture.requests.getFirst());
    assertThat(input.at("/document/coverage").asText()).isEqualTo("unavailable");
    assertThat(input.at("/document/totalUnitCount").asInt()).isEqualTo(-1);
    assertThat(input.at("/document/units")).hasSize(1);
    assertThat(fixture.imported).hasSize(1);
    verify(fixture.service.assetTextUnitRepository, never())
        .findByAssetExtractionId(any(Long.class));
  }

  @Test
  public void genericGroupingKeepsDifferentExtractionsSeparateWithoutSourceHash() {
    TextUnitDTO first = documentTextUnit(1L, "First", null);
    TextUnitDTO second = documentTextUnit(2L, "Second", null);
    var groups =
        AiTranslateService.groupTextUnitsForTranslation(
            List.of(
                new AiTranslateService.TextUnitDTOWithVariantComments(first, Set.of()),
                new AiTranslateService.TextUnitDTOWithVariantComments(second, Set.of())),
            Map.of(
                1L,
                new AiTranslateDocumentContextProvider.Snapshot(
                    50L,
                    500L,
                    "UNKNOWN",
                    List.of(documentUnit(first, -1, null)),
                    1,
                    true,
                    null,
                    null),
                2L,
                new AiTranslateDocumentContextProvider.Snapshot(
                    50L,
                    501L,
                    "UNKNOWN",
                    List.of(documentUnit(second, -1, null)),
                    1,
                    true,
                    null,
                    null)));
    assertThat(groups).hasSize(2);
    var mixedAvailability =
        AiTranslateService.groupTextUnitsForTranslation(
            List.of(
                new AiTranslateService.TextUnitDTOWithVariantComments(first, Set.of()),
                new AiTranslateService.TextUnitDTOWithVariantComments(second, Set.of())),
            Map.of(
                1L,
                new AiTranslateDocumentContextProvider.Snapshot(
                    50L,
                    500L,
                    "UNKNOWN",
                    List.of(documentUnit(first, -1, null)),
                    1,
                    true,
                    null,
                    null),
                2L,
                new AiTranslateDocumentContextProvider.Snapshot(
                    50L, 500L, "UNKNOWN", List.of(), -1, false, null, null)));
    assertThat(mixedAvailability).hasSize(2);
  }

  @Test
  public void staleFirstSelectionDoesNotHideCurrentDocumentForNextSelection() {
    TextUnitDTO removed = documentTextUnit(1L, "Removed", null);
    removed.setAssetTextUnitId(101L);
    TextUnitDTO current = documentTextUnit(2L, "Current", null);
    Fixture fixture = new Fixture("fr", removed, current);
    String source = "{/* mojito-id: current */}\nCurrent";
    String revision = DigestUtils.md5Hex(source);
    var blobs = mock(AssetContentBlobStorage.class);
    when(blobs.get(50L, 5L, revision, false)).thenReturn(java.util.Optional.of(source));
    var queries = mock(AiTranslateDocumentContextQueries.class);
    when(queries.load(10L, 50L, 5L, 20L))
        .thenReturn(
            java.util.Optional.of(
                new AiTranslateDocumentContextQueries.Data(
                    new AiTranslateDocumentContextQueries.Metadata(
                        50L, 5L, 501L, revision, "guide.mdx"),
                    List.of(
                        new AiTranslateDocumentContextQueries.Row(
                            2L, "current", "Current", null, "Current", null, null, null, null,
                            null)),
                    Map.of())));
    fixture.service.aiTranslateDocumentContextProvider =
        new AiTranslateDocumentContextProvider(queries, blobs);
    fixture.respondWith(
        request -> {
          long id = fixture.input(request).at("/selectedTextUnitIds/0").asLong();
          return response(
              "completed",
              "{\"targets\":[{\"tmTextUnitId\":" + id + ",\"target\":\"Traduction\"}]}");
        });

    fixture.run(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, "ASSET");

    assertThat(fixture.requests)
        .extracting(fixture::input)
        .extracting(input -> input.at("/document/coverage").asText())
        .containsExactly("unavailable", "complete");
    verify(queries).load(10L, 50L, 5L, 20L);
  }

  @Test
  public void glossaryOnlySkipsDocumentLookupForUnmatchedAssets() {
    TextUnitDTO excluded = documentTextUnit(10L, "Cancel", null);
    excluded.setAssetId(51L);
    TextUnitDTO selected = documentTextUnit(20L, "Save file", null);
    Fixture fixture = new Fixture("fr", excluded, selected);
    documentContext(fixture, List.of(documentUnit(selected, 0, null)));
    fixture.respondWith(
        request ->
            response(
                "completed", "{\"targets\":[{\"tmTextUnitId\":20,\"target\":\"Enregistrer\"}]}"));
    PollableTask task = new PollableTask();
    task.setId(30L);
    fixture.service.aiTranslateNoBatch(
        fixture.translationInput(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, "ASSET", false, "file"),
        task);

    verify(fixture.service.aiTranslateDocumentContextProvider, never()).load(51L, 5L, 10L, 20L);
    verify(fixture.service.aiTranslateDocumentContextProvider).load(50L, 5L, 10L, 20L);
    assertThat(fixture.requests).hasSize(1);
  }

  @Test
  public void initialDocumentTranslationGroupsWithoutScreenshotsAndMapsOnlySelectedIds() {
    TextUnitDTO first = documentTextUnit(10L, "Welcome", null);
    TextUnitDTO inserted = documentTextUnit(90L, "New paragraph", null);
    TextUnitDTO last = documentTextUnit(20L, "Continue", null);
    Fixture fixture = new Fixture("fr", last, first, inserted);
    documentContext(
        fixture,
        List.of(
            documentUnit(first, 0, "heading:1"),
            documentUnit(inserted, 1, "paragraph:0"),
            documentUnit(last, 2, "paragraph:0")));
    fixture.respondWith(
        request ->
            response(
                "completed",
                """
        {"targets":[{"tmTextUnitId":20,"target":"Continuer"},
                    {"tmTextUnitId":90,"target":"Nouveau paragraphe"},
                    {"tmTextUnitId":10,"target":"Bienvenue"}]}
        """));

    fixture.run(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, "ASSET");

    assertThat(fixture.requests).hasSize(1);
    JsonNode input = fixture.input(fixture.requests.getFirst());
    assertThat(input.path("selectedTextUnitIds"))
        .extracting(JsonNode::asLong)
        .containsExactly(10L, 90L, 20L);
    assertThat(input.at("/document/units"))
        .extracting(n -> n.path("source").asText())
        .containsExactly("Welcome", "New paragraph", "Continue");
    assertThat(input.has("textUnitsToTranslate")).isFalse();
    assertThat(first.getTarget()).isEqualTo("Bienvenue");
    assertThat(inserted.getTarget()).isEqualTo("Nouveau paragraphe");
    assertThat(last.getTarget()).isEqualTo("Continuer");
    assertThat(fixture.imported).hasSize(3);
    verify(fixture.service.assetTextUnitRepository, never())
        .findByAssetExtractionId(any(Long.class));
  }

  @Test
  public void incrementalDocumentKeepsEditedNeighborsAsReferenceAndRejectsExtraOutput() {
    for (boolean extraNeighbor : List.of(false, true)) {
      TextUnitDTO selected = documentTextUnit(90L, "A new step", null);
      TextUnitDTO neighbor = documentTextUnit(10L, "Welcome", "Bienvenue chez vous");
      Fixture fixture = new Fixture("fr", selected);
      documentContext(
          fixture,
          List.of(
              documentUnit(neighbor, 0, "heading:1"), documentUnit(selected, 1, "paragraph:0")));
      fixture.respondWith(
          request ->
              response(
                  "completed",
                  extraNeighbor
                      ? "{\"targets\":[{\"tmTextUnitId\":90,\"target\":\"Une nouvelle étape\"},{\"tmTextUnitId\":10,\"target\":\"Salut\"}]}"
                      : "{\"targets\":[{\"tmTextUnitId\":90,\"target\":\"Une nouvelle étape\"}]}"));

      fixture.run(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, "ASSET");

      JsonNode input = fixture.input(fixture.requests.getFirst());
      assertThat(input.path("selectedTextUnitIds"))
          .extracting(JsonNode::asLong)
          .containsExactly(90L);
      assertThat(input.at("/document/units/0/existingTarget/content").asText())
          .isEqualTo("Bienvenue chez vous");
      assertThat(neighbor.getTarget()).isEqualTo("Bienvenue chez vous");
      assertThat(fixture.imported).hasSize(extraNeighbor ? 0 : 1);
      assertThat(selected.getTarget()).isEqualTo(extraNeighbor ? null : "Une nouvelle étape");
    }
  }

  @Test
  public void oversizedLaterDocumentSelectionWaitsForEarlierSubmittedRequest() throws Exception {
    TextUnitDTO first = documentTextUnit(10L, "Welcome", null);
    TextUnitDTO oversized = documentTextUnit(20L, "Large text ".repeat(4000), null);
    first.setComment("s:00000000-0000-0000-0000-000000000001");
    oversized.setComment("s:00000000-0000-0000-0000-000000000002");
    Fixture fixture = new Fixture("fr", first, oversized);
    documentContext(
        fixture,
        List.of(documentUnit(first, 0, "heading:1"), documentUnit(oversized, 1, "paragraph:0")));
    CountDownLatch submitted = new CountDownLatch(1);
    CompletableFuture<ResponsesResponse> response = new CompletableFuture<>();
    when(fixture.provider.getResponses(any(), any()))
        .thenAnswer(
            invocation -> {
              fixture.requests.add(invocation.getArgument(0));
              submitted.countDown();
              return response;
            });
    CompletableFuture<Void> translation =
        CompletableFuture.runAsync(
            () -> fixture.run(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, "ASSET"));
    try {
      assertThat(submitted.await(5, TimeUnit.SECONDS)).isTrue();
      assertThatThrownBy(() -> translation.get(100, TimeUnit.MILLISECONDS))
          .isInstanceOf(TimeoutException.class);
      response.completeExceptionally(new IllegalStateException("Provider failed"));
      assertThatThrownBy(() -> translation.get(5, TimeUnit.SECONDS))
          .hasCauseInstanceOf(IllegalArgumentException.class)
          .hasRootCauseMessage("Selected document text unit 20 exceeds the request size limit");
    } finally {
      response.completeExceptionally(new IllegalStateException("Test cleanup"));
    }
    assertThat(fixture.requests).hasSize(1);
    assertThat(fixture.imported).isEmpty();
  }

  @Test
  public void documentRepairNarrowsSelectionAndRetainsSharedContext() {
    TextUnitDTO first = documentTextUnit(10L, "Welcome", null);
    TextUnitDTO second = documentTextUnit(20L, "Continue", null);
    Fixture fixture = new Fixture("fr", first, second);
    documentContext(
        fixture,
        List.of(documentUnit(first, 0, "heading:1"), documentUnit(second, 1, "paragraph:0")));
    fixture.respondWith(
        request ->
            response(
                "completed",
                """
        {"targets":[{"tmTextUnitId":10,"target":"Bienvenue"},{"tmTextUnitId":20,"target":"Continuer"}]}
        """));
    fixture.run(AiTranslateType.TARGET_ONLY_DOCUMENT_V1, "ASSET");
    ResponsesRequest original = fixture.requests.getFirst();
    var evaluation = AiTranslateCandidateValidation.evaluate(first, "Bienvenue", "fr");
    ResponsesRequest repair =
        fixture.service.buildRepairRequest(
            original, AiTranslateType.TARGET_ONLY_DOCUMENT_V1, first, "Bienvenue", evaluation);
    assertThat(fixture.input(repair).path("selectedTextUnitIds"))
        .extracting(JsonNode::asLong)
        .containsExactly(10L);
    assertThat(fixture.input(repair).path("document"))
        .isEqualTo(fixture.input(original).path("document"));
  }

  private static TextUnitDTO documentTextUnit(long id, String source, String target) {
    TextUnitDTO unit = textUnit(id, source);
    unit.setComment(null);
    unit.setTarget(target);
    unit.setAssetId(50L);
    unit.setBranchId(5L);
    unit.setAssetExtractionId(500L);
    unit.setAssetPath("guide.mdx");
    return unit;
  }

  private static AiTranslateDocumentContextProvider.Unit documentUnit(
      TextUnitDTO unit, int position, String structure) {
    return new AiTranslateDocumentContextProvider.Unit(
        unit.getTmTextUnitId(),
        position,
        structure,
        unit.getSource(),
        unit.getComment(),
        unit.getTarget(),
        unit.getTarget() == null ? "missing" : "current",
        null,
        List.of(),
        false);
  }

  private static void documentContext(
      Fixture fixture, List<AiTranslateDocumentContextProvider.Unit> units) {
    var provider = mock(AiTranslateDocumentContextProvider.class);
    fixture.service.aiTranslateDocumentContextProvider = provider;
    when(provider.load(any(), any(), any(), any()))
        .thenReturn(
            java.util.Optional.of(
                new AiTranslateDocumentContextProvider.Snapshot(
                    50L, 501L, "MDX_BLOCKS", units, units.size(), true, 5L, "source-revision")));
  }

  @Test
  public void releasedSelectorsKeepTheirPromptAndOutputContract() {
    // Hash the complete runtime prompt, including the shared quality instructions.
    assertThat(DigestUtils.sha256Hex(AiTranslateType.fromString("TARGET_ONLY_NEW").getPrompt()))
        .isEqualTo("f79209561c69f9f06ba5e3076ff589f56872e0e6d515c6c7e017705242d33e59");
    assertThat(DigestUtils.sha256Hex(AiTranslateType.TARGET_ONLY.getPrompt()))
        .isEqualTo("094613290ee331704b551025113c27ba244c9a05a34e5ca709174b20323a26de");
    assertThat(DigestUtils.sha256Hex(AiTranslateType.TARGET_WITH_CONFIDENCE.getPrompt()))
        .isEqualTo("a1d376f0ddc7bd52f5b79792e5040e22795e396b97ec8507fba845b740adc30a");
    var output =
        new AiTranslateType.CompletionMultiTextUnitOutput(
            List.of(new AiTranslateType.CompletionMultiTextUnitOutput.Target(7L, "Saluer")), null);
    for (AiTranslateType type :
        List.of(AiTranslateType.TARGET_ONLY_NEW, AiTranslateType.TARGET_ONLY_DOCUMENT_V1)) {
      assertThat(type.getOutputJsonSchemaClass())
          .isEqualTo(AiTranslateType.CompletionMultiTextUnitOutput.class);
      assertThat(type.getTargetWithMetadata(7L, output).targetComment())
          .isEqualTo("ai-translate with " + type.name());
    }
  }

  @Test
  public void omittedContextDefaultsToUsagesInNoBatchAndLegacyBatchPayloads() {
    assertContextPayload(null, null, List.of("Cancel"));
  }

  @Test
  public void repositoryAssetOverrideReachesNoBatchAndLegacyBatchPayloads() {
    assertContextPayload("ASSET", null, List.of("Help", "Title", "Cancel"));
  }

  @Test
  public void repositoryPrefixOverrideReachesNoBatchAndLegacyBatchPayloads() {
    assertContextPayload("ID_PREFIX", null, List.of("Title"));
  }

  @Test
  public void explicitContextOverridesRepositoryModeInNoBatchAndLegacyBatchPayloads() {
    assertContextPayload("ASSET", "USAGES", List.of("Cancel"));
  }

  @Test
  public void explicitNoneOmitsContextInNoBatchAndLegacyBatchPayloads() {
    assertContextPayload("ASSET", "NONE", List.of());
  }

  private void assertContextPayload(
      String repositoryMode, String requestedMode, List<String> expectedSources) {
    for (AiTranslateType type :
        List.of(AiTranslateType.TARGET_ONLY_NEW, AiTranslateType.TARGET_ONLY_DOCUMENT_V1)) {
      for (boolean batch : List.of(false, true)) {
        String mode = requestedMode == null ? repositoryMode : requestedMode;
        if (type == AiTranslateType.TARGET_ONLY_DOCUMENT_V1 && !batch && "ASSET".equals(mode)) {
          continue;
        }
        assertTextUnitsInput(type, batch, repositoryMode, requestedMode, expectedSources);
      }
    }
  }

  private void assertTextUnitsInput(
      AiTranslateType type,
      boolean batch,
      String repositoryMode,
      String requestedMode,
      List<String> expectedSources) {
    TextUnitDTO current = documentTextUnit(1L, "Save", null);
    current.setAssetTextUnitId(1L);
    current.setAssetExtractionId(10L);
    Fixture fixture = new Fixture("fr", current);
    AiTranslateAutomationConfigEntity config = new AiTranslateAutomationConfigEntity();
    config.setRelatedStringsTypeByRepositoryIdJson(
        fixture.mapper.writeValueAsStringUnchecked(
            repositoryMode == null ? Map.of(99L, "NONE") : Map.of(10L, repositoryMode)));
    when(fixture.automationConfigRepository.findFirstByOrderByIdAsc()).thenReturn(config);
    AssetExtraction extraction = new AssetExtraction();
    extraction.setId(10L);
    when(fixture.service.assetTextUnitRepository.findByAssetExtractionId(10L))
        .thenReturn(
            List.of(
                contextTextUnit(1L, extraction, "screen.save", "Save", "form.ts:1"),
                contextTextUnit(2L, extraction, "toolbar.cancel", "Cancel", "form.ts:2"),
                contextTextUnit(3L, extraction, "screen.title", "Title", "title.ts:1"),
                contextTextUnit(4L, extraction, "footer.help", "Help", "footer.ts:1")));

    fixture.service.aiTranslateDocumentContextProvider =
        mock(AiTranslateDocumentContextProvider.class);
    JsonNode input;
    if (batch) {
      input = fixture.batchInput(type, requestedMode);
    } else {
      fixture.respondWithSourcesAsTargets();
      fixture.run(type, requestedMode);
      assertThat(fixture.requests).hasSize(1);
      ResponsesRequest original = fixture.requests.getFirst();
      assertThat(original.instructions()).isEqualTo(type.getPrompt());
      input = fixture.input(original);
      ResponsesRequest repair =
          fixture.service.buildRepairRequest(
              original,
              type,
              current,
              "Enregistrer",
              AiTranslateCandidateValidation.evaluate(current, "Enregistrer", "fr"));
      assertThat(fixture.input(repair)).isEqualTo(input);
      assertThat(repair.instructions()).startsWith(type.getPrompt());
    }

    verify(fixture.service.aiTranslateDocumentContextProvider, never())
        .load(any(), any(), any(), any());
    assertThat(input.has("document")).isFalse();
    assertThat(input.at("/textUnitsToTranslate/0/relatedStrings"))
        .as("related context in %s payload", batch ? "legacy batch" : "no-batch")
        .extracting(related -> related.path("source").asText())
        .containsExactlyElementsOf(expectedSources);
  }

  private AssetTextUnit contextTextUnit(
      long id, AssetExtraction extraction, String name, String source, String usage) {
    AssetTextUnit textUnit = new AssetTextUnit();
    textUnit.setId(id);
    textUnit.setAssetExtraction(extraction);
    textUnit.setName(name);
    textUnit.setContent(source);
    textUnit.setComment("Source context");
    textUnit.setUsages(Set.of(usage));
    return textUnit;
  }

  @Test
  public void singleTargetTypesNeverShareOutputAcrossStringsWithTheSameScreenshot() {
    for (AiTranslateType type : AiTranslateType.values()) {
      if (type.supportsMultipleTextUnits()) {
        continue;
      }
      Fixture fixture = new Fixture();
      fixture.respondWith(
          request -> {
            JsonNode input = fixture.input(request);
            assertThat(input.has("textUnitsToTranslate")).isFalse();
            String target = input.get("source").asText().equals("Save") ? "Enregistrer" : "Annuler";
            Object output =
                switch (type) {
                  case WITH_REVIEW ->
                      new AiTranslateType.CompletionOutput(
                          input.get("source").asText(),
                          new AiTranslateType.CompletionOutput.Target(target, "", 100),
                          null,
                          null,
                          null,
                          null);
                  case TARGET_WITH_CONFIDENCE ->
                      new AiTranslateType.WithConfidenceCompletionOutput(target, 100);
                  default -> new AiTranslateType.SimpleCompletionOutput(target);
                };
            return response("completed", fixture.mapper.writeValueAsStringUnchecked(output));
          });

      fixture.run(type);

      assertThat(fixture.requests).as(type.name()).hasSize(2);
      assertThat(fixture.textUnits)
          .extracting(TextUnitDTO::getTarget)
          .containsExactly("Enregistrer", "Annuler");
      assertThat(fixture.imported).hasSize(2);
      assertThat(fixture.requests)
          .allSatisfy(request -> assertThat(request.serviceTier()).isEqualTo("default"));
    }
  }

  @Test
  public void multiTargetOutputKeepsScreenshotGroupingAndMapsReorderedIds() {
    Fixture fixture = new Fixture();
    fixture.respondWith(
        request ->
            response(
                "completed",
                """
        {"targets":[{"tmTextUnitId":2,"target":"Annuler"},{"tmTextUnitId":1,"target":"Enregistrer"}]}
        """));

    fixture.run(AiTranslateType.TARGET_ONLY_NEW);

    assertThat(fixture.requests).hasSize(1);
    assertThat(fixture.input(fixture.requests.getFirst()).get("textUnitsToTranslate").size())
        .isEqualTo(2);
    assertThat(fixture.textUnits)
        .extracting(TextUnitDTO::getTarget)
        .containsExactly("Enregistrer", "Annuler");
    assertThat(fixture.imported).hasSize(2);
  }

  @Test
  public void pluralGuidanceOnlyGroupsPluralStringsSharingTheSameScreenshot() {
    Fixture fixture =
        new Fixture(
            "ar",
            textUnit(1L, "{count, plural, one {# item} other {# items}}"),
            textUnit(2L, "Cancel"),
            textUnit(3L, "{count, plural, one {# file} other {# files}}"));
    fixture.respondWithSourcesAsTargets();

    fixture.run(AiTranslateType.TARGET_ONLY_NEW);

    assertThat(fixture.requests).hasSize(2);
    ResponsesRequest pluralRequest = fixture.requests.getFirst();
    assertThat(fixture.input(pluralRequest).get("textUnitsToTranslate"))
        .extracting(unit -> unit.get("tmTextUnitId").asLong())
        .containsExactly(1L, 3L);
    assertThat(pluralRequest.instructions())
        .contains(
            "Plural requirements for target locale ar:",
            "cardinal plural rules have 6 categories: zero, one, two, few, many, other");
    ResponsesRequest plainRequest = fixture.requests.getLast();
    assertThat(fixture.input(plainRequest).at("/textUnitsToTranslate/0/source").asText())
        .isEqualTo("Cancel");
    assertThat(plainRequest.instructions()).isEqualTo(AiTranslateType.TARGET_ONLY_NEW.getPrompt());
    assertThat(fixture.imported).hasSize(3);
  }

  @Test
  public void cardinalAndOrdinalStringsReceiveSeparateLocalePluralGuidance() {
    Fixture fixture =
        new Fixture(
            "en-US",
            textUnit(1L, "{count, plural, one {# item} other {# items}}"),
            textUnit(2L, "{rank, selectordinal, one {#st} other {#th}}"));
    fixture.respondWithSourcesAsTargets();

    fixture.run(AiTranslateType.TARGET_ONLY_NEW);

    assertThat(fixture.requests).hasSize(2);
    assertThat(fixture.requests.getFirst().instructions())
        .contains("cardinal plural rules have 2 categories: one, other")
        .doesNotContain("ordinal plural rules");
    assertThat(fixture.requests.getLast().instructions())
        .contains("ordinal plural rules have 4 categories: one, two, few, other")
        .doesNotContain("cardinal plural rules");
    assertThat(fixture.imported).hasSize(2);
  }

  @Test
  public void invalidGroupNeverImportsOrMutatesAnyTarget() {
    for (String output :
        List.of(
            "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\"Enregistrer\"}]}",
            "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\"Enregistrer\"},{\"tmTextUnitId\":2,\"target\":\"Annuler\"},{\"tmTextUnitId\":3,\"target\":\"Unexpected\"}]}",
            "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\"Enregistrer\"},{\"tmTextUnitId\":1,\"target\":\"Annuler\"}]}",
            "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\"Enregistrer\"},{\"tmTextUnitId\":2,\"target\":\"\"}]}",
            "{\"targets\":[{\"tmTextUnitId\":1,\"target\":\"Enregistrer\"},{\"tmTextUnitId\":null,\"target\":\"Annuler\"}]}")) {
      Fixture fixture = new Fixture();
      fixture.respondWith(request -> response("completed", output));

      fixture.run(AiTranslateType.TARGET_ONLY_NEW);

      assertThat(fixture.imported).isEmpty();
      assertThat(fixture.textUnits)
          .allSatisfy(textUnit -> assertThat(textUnit.getTarget()).isNull());
      verify(fixture.lineage)
          .markNoBatchFailed(any(), anyString(), anyString(), any(), anyString());
    }
  }

  @Test
  public void incompleteResponseWithValidJsonDoesNotImport() {
    Fixture fixture = new Fixture();
    fixture.respondWith(
        request ->
            response(
                "incomplete",
                """
        {"targets":[{"tmTextUnitId":1,"target":"Enregistrer"},{"tmTextUnitId":2,"target":"Annuler"}]}
        """));

    fixture.run(AiTranslateType.TARGET_ONLY_NEW);

    assertThat(fixture.imported).isEmpty();
    assertThat(fixture.textUnits).allSatisfy(textUnit -> assertThat(textUnit.getTarget()).isNull());
    verify(fixture.lineage).markNoBatchFailed(any(), anyString(), anyString(), any(), anyString());
  }

  @Test
  public void emptyCandidatePreservesExistingTranslationAndReviewAttribution() {
    for (String target : Arrays.asList(null, "", " \n\t", "\u00a0")) {
      TextUnitDTO textUnit = textUnit(1L, "Save");
      textUnit.setTarget("Previous translation");
      textUnit.setTargetComment("Human context");
      textUnit.setStatus(Status.APPROVED);
      textUnit.setTranslatorIdentity("translator");
      textUnit.setReviewerIdentity("reviewer");

      var prepared =
          AiTranslateService.prepareForTextUnitDTOForImport(
              "response",
              AiTranslateType.TARGET_ONLY,
              Status.REVIEW_NEEDED,
              textUnit,
              new AiTranslateType.SimpleCompletionOutput(target),
              "request",
              false);

      assertThat(prepared.error()).contains("empty target");
      assertThat(textUnit.getTarget()).isEqualTo("Previous translation");
      assertThat(textUnit.getTargetComment()).isEqualTo("Human context");
      assertThat(textUnit.getStatus()).isEqualTo(Status.APPROVED);
      assertThat(textUnit.getTranslatorIdentity()).isEqualTo("translator");
      assertThat(textUnit.getReviewerIdentity()).isEqualTo("reviewer");
    }
  }

  @Test
  public void intentionallyBlankSourceCanRemainBlank() {
    for (String source : List.of("", " \n", "\u00a0")) {
      TextUnitDTO textUnit = textUnit(1L, source);
      var prepared =
          AiTranslateService.prepareForTextUnitDTOForImport(
              "response",
              AiTranslateType.TARGET_ONLY,
              Status.REVIEW_NEEDED,
              textUnit,
              new AiTranslateType.SimpleCompletionOutput(source),
              "request",
              false);
      assertThat(prepared.error()).isNull();
    }
  }

  @Test
  public void inputConversionsPreserveGlossaryProtectionAndSourceIdentity() {
    var single =
        new AiTranslateType.CompletionInput(
            "fr-FR",
            "Open ChatGPT",
            "Button",
            null,
            List.of(
                new AiTranslateType.CompletionInput.GlossaryTerm(
                    "ChatGPT", "Product", "ChatGPT", null, true)),
            List.of());

    var multi = AiTranslateType.CompletionMultiTextUnitInput.from(42L, single);

    assertThat(multi.textUnitsToTranslate().getFirst().tmTextUnitId()).isEqualTo(42L);
    assertThat(multi.textUnitsToTranslate().getFirst().glossaryTerms().getFirst().doNotTranslate())
        .isTrue();
    assertThat(AiTranslateType.CompletionInput.from(multi)).isEqualTo(single);
    assertThatThrownBy(
            () ->
                AiTranslateType.CompletionInput.from(
                    new AiTranslateType.CompletionMultiTextUnitInput(
                        "fr-FR",
                        List.of(
                            multi.textUnitsToTranslate().getFirst(),
                            multi.textUnitsToTranslate().getFirst()))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void requestsOmitUntranslatedGlossaryMatchesAndPreserveHebrewAndDntTargets() {
    for (AiTranslateType type : AiTranslateType.values()) {
      TextUnitDTO unit = textUnit(1L, "Create Open Cancel Save ChatGPT Codex");
      unit.setTarget("יצירה פתיחה ביטול שמירה ChatGPT Codex");
      Fixture fixture = new Fixture("he", unit);
      unit.setSource(unit.getSource() + " news");
      var glossary = new GlossaryService.GlossaryTrie();
      glossary.addTerm(glossaryTerm(7L, "new", "חדש", false));
      glossary.addTerm(glossaryTerm(1L, "Create", null, false));
      glossary.addTerm(glossaryTerm(2L, "Open", "", false));
      glossary.addTerm(glossaryTerm(3L, "Cancel", " \n\t\u00a0", false));
      glossary.addTerm(glossaryTerm(4L, "Save", "שמירה", false));
      glossary.addTerm(glossaryTerm(5L, "ChatGPT", null, true));
      glossary.addTerm(glossaryTerm(6L, "Codex", " \n\t\u00a0", true));
      when(fixture.service.glossaryService.loadLinkedGlossaryTrieForLocale(10L, "he"))
          .thenReturn(glossary);
      assertThat(glossary.findTerms(unit.getSource())).hasSize(7);
      fixture.respondWith(
          request -> {
            Object output =
                switch (type) {
                  case TARGET_ONLY_NEW, TARGET_ONLY_DOCUMENT_V1 ->
                      new AiTranslateType.CompletionMultiTextUnitOutput(
                          List.of(
                              new AiTranslateType.CompletionMultiTextUnitOutput.Target(
                                  unit.getTmTextUnitId(), unit.getTarget())),
                          null);
                  case WITH_REVIEW ->
                      new AiTranslateType.CompletionOutput(
                          unit.getSource(),
                          new AiTranslateType.CompletionOutput.Target(unit.getTarget(), "", 100),
                          null,
                          null,
                          null,
                          null);
                  case TARGET_WITH_CONFIDENCE ->
                      new AiTranslateType.WithConfidenceCompletionOutput(unit.getTarget(), 100);
                  default -> new AiTranslateType.SimpleCompletionOutput(unit.getTarget());
                };
            return response("completed", fixture.mapper.writeValueAsStringUnchecked(output));
          });

      fixture.run(type);

      assertThat(fixture.requests).as(type.name()).hasSize(1);
      JsonNode input = fixture.input(fixture.requests.getFirst());
      JsonNode requestedUnit =
          type.supportsMultipleTextUnits() ? input.at("/textUnitsToTranslate/0") : input;
      assertThat(requestedUnit.at("/existingTarget/content").asText())
          .isEqualTo("יצירה פתיחה ביטול שמירה ChatGPT Codex");
      JsonNode terms = requestedUnit.get("glossaryTerms");
      assertThat(terms)
          .extracting(term -> term.get("term").asText())
          .containsExactly("Save", "ChatGPT", "Codex");
      assertThat(terms)
          .extracting(term -> term.get("termTarget").asText())
          .containsExactly("שמירה", "ChatGPT", "Codex");
      assertThat(terms)
          .extracting(term -> term.get("doNotTranslate").asBoolean())
          .containsExactly(false, true, true);
      assertThat(fixture.imported).hasSize(1);
    }
  }

  @Test
  public void statedConfidenceDoesNotBypassSourceIdentity() {
    var output =
        new AiTranslateType.CompletionOutput(
            "Delete",
            new AiTranslateType.CompletionOutput.Target("Supprimer", "", 100),
            null,
            null,
            null,
            new AiTranslateType.CompletionOutput.ReviewRequired(false, ""));

    assertThatThrownBy(
            () ->
                AiTranslateService.validateCompletionOutput(
                    AiTranslateType.WITH_REVIEW, List.of(textUnit(1L, "Save")), output))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("requested source");
  }

  @Test
  public void messageFormatValidationIsDisabledByDefaultForOnlineTranslations() {
    for (TextUnitDTO unit : pluralTextUnitsMissingArabicForms()) {
      Fixture fixture = new Fixture("ar", unit);
      fixture.respondWith(
          request ->
              response(
                  "completed",
                  fixture.mapper.writeValueAsStringUnchecked(
                      new AiTranslateType.SimpleCompletionOutput(unit.getSource()))));

      fixture.run(AiTranslateType.TARGET_ONLY);

      assertThat(fixture.configuration.isMessageFormatValidationEnabled()).isFalse();
      assertThat(fixture.requests).hasSize(1);
      assertThat(fixture.imported).hasSize(1);
      assertThat(unit.getTarget()).isEqualTo(unit.getSource());
      assertThat(fixture.imported.getFirst().tmTextUnitVariantComment().getSeverity())
          .isEqualTo(TMTextUnitVariantComment.Severity.INFO);
      assertThat(fixture.imported.getFirst().tmTextUnitVariantComment().getContent())
          .doesNotContain("MessageFormat review findings");
      verify(fixture.lineage, never())
          .markNoBatchTextUnitFailed(any(), anyString(), any(), anyString());
    }
  }

  @Test
  public void disabledMessageFormatValidationImportsOriginalAndExistingRepairBatches() {
    for (boolean repair : List.of(false, true)) {
      for (TextUnitDTO unit : pluralTextUnitsMissingArabicForms()) {
        Fixture fixture = new Fixture("ar", unit);

        var result =
            fixture.importBatch(
                batchLine(fixture, unit.getTmTextUnitId(), unit.getSource()), repair);

        assertThat(result.repairs()).isEmpty();
        assertThat(result.errors()).isEmpty();
        assertThat(fixture.imported).hasSize(1);
        assertThat(fixture.imported.getFirst().textUnitDTO().getTarget())
            .isEqualTo(unit.getSource());
        assertThat(fixture.imported.getFirst().tmTextUnitVariantComment().getSeverity())
            .isEqualTo(TMTextUnitVariantComment.Severity.INFO);
        assertThat(fixture.imported.getFirst().tmTextUnitVariantComment().getContent())
            .doesNotContain("MessageFormat review findings");
      }
    }
  }

  @Test
  public void disabledMessageFormatValidationStillRejectsInvalidBatchResponses() {
    for (boolean repair : List.of(false, true)) {
      for (boolean empty : List.of(false, true)) {
        Fixture fixture = new Fixture("fr", textUnit(1L, "Save"));
        String output = batchLine(fixture, 1L, empty ? "" : "Enregistrer");
        if (!empty) {
          output = output.replace("\"finish_reason\":\"stop\"", "\"finish_reason\":\"length\"");
        }

        var result = fixture.importBatch(output, repair);

        assertThat(fixture.imported).isEmpty();
        assertThat(result.repairs()).isEmpty();
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().getFirst())
            .contains(empty ? "empty target" : "did not complete successfully");
      }
    }
  }

  @Test
  public void disabledMessageFormatValidationDoesNotAddPlaceholderWarnings() {
    Fixture fixture = new Fixture("fr", textUnit(1L, "Hello {name}"));
    fixture.respondWith(
        request ->
            response(
                "completed",
                fixture.mapper.writeValueAsStringUnchecked(
                    new AiTranslateType.SimpleCompletionOutput("Bonjour"))));

    fixture.run(AiTranslateType.TARGET_ONLY);

    assertThat(fixture.requests).hasSize(1);
    assertThat(fixture.imported).hasSize(1);
    assertThat(fixture.imported.getFirst().textUnitDTO().getTarget()).isEqualTo("Bonjour");
    assertThat(fixture.imported.getFirst().tmTextUnitVariantComment().getSeverity())
        .isEqualTo(TMTextUnitVariantComment.Severity.INFO);
    assertThat(fixture.imported.getFirst().tmTextUnitVariantComment().getContent())
        .doesNotContain("MessageFormat review findings", "name");
  }

  private static List<TextUnitDTO> pluralTextUnitsMissingArabicForms() {
    TextUnitDTO icu = textUnit(1L, "{count, plural, one {# item} other {# items}}");
    TextUnitDTO mf2 =
        textUnit(
            2L, ".input {$count :integer}\n.match $count\none {{One item}}\n* {{{$count} items}}");
    mf2.setMessageFormat("MF2");
    return List.of(icu, mf2);
  }

  @Test
  public void batchQueuesOnlyInvalidCandidatesAndSecondFailureIsTerminal() {
    for (boolean repair : List.of(false, true)) {
      TextUnitDTO first = textUnit(1L, "{count, plural, one {# item} other {# items}}");
      first.setTarget("Human translation");
      first.setStatus(Status.APPROVED);
      Fixture fixture =
          new Fixture("ar", first, textUnit(2L, "{count, plural, one {# file} other {# files}}"));
      fixture.configuration.setMessageFormatValidationEnabled(true);
      var result =
          fixture.importBatch(
              batchLine(fixture, 1L, first.getSource())
                  + "\n"
                  + batchLine(fixture, 2L, arabicTarget("count")),
              repair);
      assertThat(fixture.imported)
          .extracting(t -> t.textUnitDTO().getTmTextUnitId())
          .containsExactly(2L);
      assertThat(first.getTarget()).isEqualTo("Human translation");
      assertThat(first.getStatus()).isEqualTo(Status.APPROVED);
      if (repair) {
        assertThat(result.repairs()).isEmpty();
        assertThat(result.errors()).hasSize(1);
        assertThat(result.errors().getFirst()).contains("tmTextUnitId 1");
      } else {
        assertThat(result.repairs())
            .extracting(AiTranslateService.BatchRepairCandidate::tmTextUnitId)
            .containsExactly(1L);
        assertThat(result.errors()).isEmpty();
      }
    }
  }

  @Test
  public void batchRejectsDuplicateAndUnexpectedIdsBeforeMutation() {
    for (long id : List.of(1L, 3L)) {
      Fixture fixture = new Fixture();
      String output = batchLine(fixture, 1L, "Save") + "\n" + batchLine(fixture, id, "Cancel");
      assertThatThrownBy(() -> fixture.importBatch(output, false))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("unrequested or duplicate");
      assertThat(fixture.imported).isEmpty();
      assertThat(fixture.textUnits).allSatisfy(t -> assertThat(t.getTarget()).isNull());
    }
  }

  private static String batchLine(Fixture fixture, long id, String target) {
    String output =
        fixture.mapper.writeValueAsStringUnchecked(
            new AiTranslateType.SimpleCompletionOutput(target));
    return fixture.mapper.writeValueAsStringUnchecked(
        java.util.Map.of(
            "id",
            "response-" + id,
            "custom_id",
            Long.toString(id),
            "response",
            java.util.Map.of(
                "status_code",
                200,
                "body",
                java.util.Map.of(
                    "choices",
                    List.of(
                        java.util.Map.of(
                            "finish_reason",
                            "stop",
                            "message",
                            java.util.Map.of("role", "assistant", "content", output)))))));
  }

  private static String arabicTarget(String name) {
    return "{"
        + name
        + ", plural, zero {No items} one {One item} two {Two items}"
        + " few {# items} many {# items} other {# items}}";
  }

  @Test
  public void repairsOnlyTheFailedStringAndKeepsTheOriginalContext() {
    Fixture fixture =
        new Fixture(
            "ar",
            textUnit(1L, "{count, plural, one {# item} other {# items}}"),
            textUnit(2L, "{count, plural, one {# file} other {# files}}"));
    fixture.configuration.setMessageFormatValidationEnabled(true);
    fixture.respondWith(
        request -> {
          var input =
              fixture.mapper.convertValue(
                  fixture.input(request), AiTranslateType.CompletionMultiTextUnitInput.class);
          boolean repair = fixture.requests.size() == 2;
          if (repair) {
            assertThat(input.textUnitsToTranslate())
                .extracting(AiTranslateType.CompletionMultiTextUnitInput.TextUnit::tmTextUnitId)
                .containsExactly(1L);
            assertThat(input.textUnitsToTranslate().getFirst().sourceDescription()).isNotBlank();
            assertThat(request.instructions())
                .contains(
                    "Plural requirements for target locale ar",
                    AiTranslateCandidateValidation.REPAIR_INSTRUCTION);
            assertThat(request.input().getLast().content().getFirst())
                .isInstanceOf(OpenAIClient.ResponsesRequest.InputMessage.Text.class);
            String feedback =
                ((OpenAIClient.ResponsesRequest.InputMessage.Text)
                        request.input().getLast().content().getFirst())
                    .text();
            assertThat(feedback).contains("diagnostics", "target", "count");
          }
          return response(
              "completed",
              fixture.mapper.writeValueAsStringUnchecked(
                  new AiTranslateType.CompletionMultiTextUnitOutput(
                      input.textUnitsToTranslate().stream()
                          .map(
                              unit ->
                                  new AiTranslateType.CompletionMultiTextUnitOutput.Target(
                                      unit.tmTextUnitId(),
                                      repair || unit.tmTextUnitId() == 2L
                                          ? arabicTarget("count")
                                          : unit.source()))
                          .toList(),
                      null)));
        });

    fixture.run(AiTranslateType.TARGET_ONLY_NEW);

    assertThat(fixture.requests).hasSize(2);
    assertThat(fixture.imported).hasSize(2);
    verify(fixture.lineage)
        .markNoBatchTextUnitFailed(
            any(), anyString(), org.mockito.ArgumentMatchers.eq(1L), anyString());
    verify(fixture.lineage, never())
        .markNoBatchTextUnitFailed(
            any(), anyString(), org.mockito.ArgumentMatchers.eq(2L), anyString());
  }

  @Test
  public void unresolvedRepairPreservesHumanTargetStatusAndAttribution() {
    TextUnitDTO unit = textUnit(1L, "{count, plural, one {# item} other {# items}}");
    unit.setTarget("Human translation");
    unit.setTargetComment("Human context");
    unit.setStatus(Status.APPROVED);
    unit.setTranslatorIdentity("translator");
    unit.setReviewerIdentity("reviewer");
    Fixture fixture = new Fixture("ar", unit);
    fixture.configuration.setMessageFormatValidationEnabled(true);
    fixture.respondWith(
        request ->
            response(
                "completed",
                fixture.mapper.writeValueAsStringUnchecked(
                    new AiTranslateType.SimpleCompletionOutput(unit.getSource()))));

    fixture.run(AiTranslateType.TARGET_ONLY);

    assertThat(fixture.requests).hasSize(2);
    assertThat(fixture.imported).isEmpty();
    assertThat(unit.getTarget()).isEqualTo("Human translation");
    assertThat(unit.getTargetComment()).isEqualTo("Human context");
    assertThat(unit.getStatus()).isEqualTo(Status.APPROVED);
    assertThat(unit.getTranslatorIdentity()).isEqualTo("translator");
    assertThat(unit.getReviewerIdentity()).isEqualTo("reviewer");
  }

  @Test
  public void warningsAreImportedAsReviewFindingsWithoutRetry() {
    Fixture fixture = new Fixture("fr", textUnit(1L, "Hello {name}"));
    fixture.configuration.setMessageFormatValidationEnabled(true);
    fixture.respondWith(
        request ->
            response(
                "completed",
                fixture.mapper.writeValueAsStringUnchecked(
                    new AiTranslateType.SimpleCompletionOutput("Bonjour"))));

    fixture.run(AiTranslateType.TARGET_ONLY);

    assertThat(fixture.requests).hasSize(1);
    assertThat(fixture.imported).hasSize(1);
    assertThat(fixture.imported.getFirst().tmTextUnitVariantComment().getSeverity())
        .isEqualTo(TMTextUnitVariantComment.Severity.WARNING);
    assertThat(fixture.imported.getFirst().tmTextUnitVariantComment().getContent())
        .contains("name");
  }

  @Test
  public void sourceDefectDoesNotCauseRepairOrImport() {
    Fixture fixture = new Fixture("ar", textUnit(1L, "{count, plural, one {item}"));
    fixture.configuration.setMessageFormatValidationEnabled(true);
    fixture.respondWith(
        request ->
            response(
                "completed",
                fixture.mapper.writeValueAsStringUnchecked(
                    new AiTranslateType.SimpleCompletionOutput("Item"))));

    fixture.run(AiTranslateType.TARGET_ONLY);

    assertThat(fixture.requests).hasSize(1);
    assertThat(fixture.imported).isEmpty();
    assertThat(fixture.textUnits.getFirst().getTarget()).isNull();
  }

  @Test
  public void invalidRepairResponseCannotMutateTheCandidate() {
    for (String failure : List.of("incomplete", "wrong-id", "empty")) {
      TextUnitDTO unit = textUnit(1L, "{count, plural, one {# item} other {# items}}");
      unit.setTarget("Human translation");
      Fixture fixture = new Fixture("ar", unit);
      fixture.configuration.setMessageFormatValidationEnabled(true);
      fixture.respondWith(
          request -> {
            if (fixture.requests.size() == 1) {
              return response(
                  "completed",
                  fixture.mapper.writeValueAsStringUnchecked(
                      new AiTranslateType.CompletionMultiTextUnitOutput(
                          List.of(
                              new AiTranslateType.CompletionMultiTextUnitOutput.Target(
                                  1L, unit.getSource())),
                          null)));
            }
            return response(
                failure.equals("incomplete") ? "incomplete" : "completed",
                fixture.mapper.writeValueAsStringUnchecked(
                    new AiTranslateType.CompletionMultiTextUnitOutput(
                        List.of(
                            new AiTranslateType.CompletionMultiTextUnitOutput.Target(
                                failure.equals("wrong-id") ? 2L : 1L,
                                failure.equals("empty") ? "" : arabicTarget("count"))),
                        null)));
          });

      fixture.run(AiTranslateType.TARGET_ONLY_NEW);

      assertThat(fixture.requests).hasSize(2);
      assertThat(fixture.imported).isEmpty();
      assertThat(unit.getTarget()).isEqualTo("Human translation");
    }
  }

  @Test
  public void repairRequestRetainsScreenshotAndProviderSettings() {
    TextUnitDTO unit = textUnit(1L, "{count, plural, one {# item} other {# items}}");
    Fixture fixture = new Fixture("ar", unit);
    String payload =
        fixture.mapper.writeValueAsStringUnchecked(
            new AiTranslateType.CompletionMultiTextUnitInput(
                "ar",
                List.of(
                    new AiTranslateType.CompletionMultiTextUnitInput.TextUnit(
                        1L, unit.getSource(), "Description", null, List.of(), List.of()),
                    new AiTranslateType.CompletionMultiTextUnitInput.TextUnit(
                        2L, "Peer", "Peer description", null, List.of(), List.of()))));
    ResponsesRequest original =
        ResponsesRequest.builder()
            .model("model")
            .reasoningEffort("high")
            .textVerbosity("low")
            .serviceTier("default")
            .instructions("Locale and source instructions")
            .addJsonSchema(AiTranslateType.CompletionMultiTextUnitOutput.class)
            .addUserText(payload)
            .addUserImageUrl("https://example.com/screenshot.png")
            .addMetadata("request", "original")
            .build();

    ResponsesRequest repair =
        fixture.service.buildRepairRequest(
            original,
            AiTranslateType.TARGET_ONLY_NEW,
            unit,
            unit.getSource(),
            AiTranslateCandidateValidation.evaluate(unit, unit.getSource(), "ar"));

    assertThat(repair.input().get(1)).isEqualTo(original.input().get(1));
    assertThat(repair.model()).isEqualTo(original.model());
    assertThat(repair.reasoning()).isEqualTo(original.reasoning());
    assertThat(repair.text()).isEqualTo(original.text());
    assertThat(repair.serviceTier()).isEqualTo(original.serviceTier());
    assertThat(repair.metadata()).isEqualTo(original.metadata());
    assertThat(fixture.input(repair).get("textUnitsToTranslate")).hasSize(1);
    assertThat(fixture.input(repair).at("/textUnitsToTranslate/0/sourceDescription").asText())
        .isEqualTo("Description");
  }

  @Test
  public void mf2MissingFormsAreRepairedBeforeImport() {
    TextUnitDTO unit =
        textUnit(
            1L, ".input {$count :integer}\n.match $count\none {{One item}}\n* {{{$count} items}}");
    unit.setMessageFormat("MF2");
    Fixture fixture = new Fixture("ar", unit);
    fixture.configuration.setMessageFormatValidationEnabled(true);
    String target =
        ".input {$count :integer}\n.match $count\nzero {{No items}}\none {{One item}}"
            + "\ntwo {{Two items}}\nfew {{{$count} items}}\nmany {{{$count} items}}\n* {{{$count} items}}";
    fixture.respondWith(
        request ->
            response(
                "completed",
                fixture.mapper.writeValueAsStringUnchecked(
                    new AiTranslateType.SimpleCompletionOutput(
                        fixture.requests.size() == 1 ? unit.getSource() : target))));

    fixture.run(AiTranslateType.TARGET_ONLY);

    assertThat(fixture.requests).hasSize(2);
    assertThat(fixture.imported).hasSize(1);
    assertThat(unit.getTarget()).isEqualTo(target);
  }

  private static GlossaryService.GlossaryTerm glossaryTerm(
      long id, String source, String target, boolean doNotTranslate) {
    return new GlossaryService.GlossaryTerm(
        id,
        1L,
        "Product terminology",
        source,
        source,
        "Source glossary description",
        null,
        null,
        null,
        null,
        null,
        null,
        target,
        null,
        doNotTranslate,
        false,
        List.of());
  }

  private static TextUnitDTO textUnit(long id, String source) {
    TextUnitDTO textUnit = new TextUnitDTO();
    textUnit.setTmTextUnitId(id);
    textUnit.setSource(source);
    textUnit.setComment("s:00000000-0000-0000-0000-000000000001");
    return textUnit;
  }

  private static ResponsesResponse response(String status, String output) {
    return new ResponsesResponse(
        "response-id",
        "response",
        1L,
        status,
        null,
        null,
        "model",
        List.of(
            new ResponsesResponse.Output(
                "message",
                "message",
                "completed",
                List.of(new ResponsesResponse.Content("output_text", output)),
                "assistant")),
        null,
        null);
  }

  private static class Fixture {
    final ObjectMapper mapper = new ObjectMapper();
    final AiTranslateConfigurationProperties configuration =
        new AiTranslateConfigurationProperties();
    final AiTranslateAutomationConfigRepository automationConfigRepository =
        mock(AiTranslateAutomationConfigRepository.class);
    final AiTranslateAutomationConfigService automationConfigService;
    final OpenAIClient provider = mock(OpenAIClient.class);
    final OpenAIClientPool pool = mock(OpenAIClientPool.class);
    final AiTranslateTextUnitAttemptService lineage = mock(AiTranslateTextUnitAttemptService.class);
    final List<TextUnitDTO> textUnits;
    final List<ResponsesRequest> requests = new ArrayList<>();
    final StructuredBlobStorage blobs = mock(StructuredBlobStorage.class);
    final AiTranslateBatchRepairService batchRepairs = mock(AiTranslateBatchRepairService.class);
    List<TextUnitDTOWithVariantComment> imported = List.of();
    final AiTranslateService service;

    Fixture() {
      this("fr-FR", textUnit(1L, "Save"), textUnit(2L, "Cancel"));
    }

    Fixture(String localeTag, TextUnitDTO... textUnits) {
      this.textUnits = List.of(textUnits);
      this.textUnits.forEach(unit -> unit.setTargetLocale(localeTag));
      AiTranslateService.configureObjectMapper(mapper);
      Repository repository = new Repository();
      repository.setId(10L);
      repository.setName("test");
      Locale locale = new Locale();
      locale.setId(20L);
      locale.setBcp47Tag(localeTag);
      RepositoryLocale repositoryLocale = new RepositoryLocale();
      repositoryLocale.setLocale(locale);
      repositoryLocale.setRepository(repository);
      RepositoryRepository repositories = mock(RepositoryRepository.class);
      when(repositories.findByName("test")).thenReturn(repository);
      automationConfigService =
          new AiTranslateAutomationConfigService(
              automationConfigRepository,
              mapper,
              repositories,
              mock(LocaleService.class),
              mock(RepositoryAiTranslateRecommendationRepository.class),
              mock(AiTranslateRecommendationService.class));
      RepositoryService repositoryService = mock(RepositoryService.class);
      when(repositoryService.getRepositoryLocalesWithoutRootLocale(repository))
          .thenReturn(Set.of(repositoryLocale));
      TextUnitSearcher searcher = mock(TextUnitSearcher.class);
      when(searcher.search(any())).thenReturn(this.textUnits);
      TMTextUnitVariantRepository variants = mock(TMTextUnitVariantRepository.class);
      when(variants.findAllByIdIn(anyList()))
          .thenReturn(
              this.textUnits.stream()
                  .map(
                      unit -> {
                        unit.setTmTextUnitVariantId(unit.getTmTextUnitId() + 1000);
                        var variant = new com.box.l10n.mojito.entity.TMTextUnitVariant();
                        variant.setId(unit.getTmTextUnitVariantId());
                        variant.setTmTextUnitVariantComments(Set.of());
                        return variant;
                      })
                  .toList());
      TextUnitBatchImporterService importer = mock(TextUnitBatchImporterService.class);
      when(importer.importTextUnitsWithVariantComment(
              anyList(), any(), any(), (ImportContext) any()))
          .thenAnswer(
              invocation -> {
                imported = List.copyOf(invocation.getArgument(0));
                return List.of();
              });
      when(pool.submit(any()))
          .thenAnswer(
              invocation -> {
                Function<OpenAIClient, CompletableFuture<ResponsesResponse>> action =
                    invocation.getArgument(0);
                return action.apply(provider);
              });
      service =
          new AiTranslateService(
              searcher,
              repositories,
              repositoryService,
              importer,
              blobs,
              configuration,
              automationConfigService,
              provider,
              pool,
              mapper,
              Retry.backoff(1, Duration.ofMillis(1)),
              mock(QuartzPollableTaskScheduler.class),
              mock(PollableTaskBlobStorage.class),
              mock(PollableTaskService.class),
              mock(TextUnitDTOsCacheService.class),
              mock(AssetTextUnitRepository.class),
              variants,
              mock(GlossaryService.class),
              new SimpleMeterRegistry(),
              mock(ScreenshotService.class),
              mock(AiTranslateScreenshotService.class),
              mock(AiTranslateLegacyBatchService.class),
              mock(AiTranslateLocalePromptSuffixService.class),
              new AiTranslateSourcePromptRuleService(
                  mock(AiTranslateSourcePromptRuleRepository.class)),
              lineage);
      service.batchRepairService = batchRepairs;
    }

    void respondWith(Function<ResponsesRequest, ResponsesResponse> response) {
      when(provider.getResponses(any(), any()))
          .thenAnswer(
              invocation -> {
                ResponsesRequest request = invocation.getArgument(0);
                requests.add(request);
                return CompletableFuture.completedFuture(response.apply(request));
              });
    }

    void respondWithSourcesAsTargets() {
      respondWith(
          request -> {
            AiTranslateType.CompletionMultiTextUnitInput input =
                mapper.convertValue(
                    input(request), AiTranslateType.CompletionMultiTextUnitInput.class);
            return response(
                "completed",
                mapper.writeValueAsStringUnchecked(
                    new AiTranslateType.CompletionMultiTextUnitOutput(
                        input.textUnitsToTranslate().stream()
                            .map(
                                unit ->
                                    new AiTranslateType.CompletionMultiTextUnitOutput.Target(
                                        unit.tmTextUnitId(),
                                        input.locale().equals("ar")
                                                && unit.source().contains(", plural,")
                                            ? arabicTarget("count")
                                            : unit.source().contains("selectordinal")
                                                ? "{rank, selectordinal, one {#st} two {#nd} few {#rd} other {#th}}"
                                                : unit.source()))
                            .toList(),
                        null)));
          });
    }

    JsonNode input(ResponsesRequest request) {
      return mapper.readValueUnchecked(
          ((ResponsesRequest.InputMessage.Text) request.input().getFirst().content().getFirst())
              .text(),
          JsonNode.class);
    }

    AiTranslateService.BatchImportResult importBatch(String output, boolean repair) {
      var batch =
          mapper.readValueUnchecked(
              "{\"id\":\"batch\",\"input_file_id\":\"input\",\"output_file_id\":\"output\",\"metadata\":{\"textUnitDTOs\":\"snapshot\""
                  + (repair ? ",\"repairAttempt\":\"1\"" : "")
                  + "}}",
              OpenAIClient.RetrieveBatchResponse.class);
      when(batchRepairs.getRequestedTextUnitIds(any()))
          .thenReturn(
              textUnits.stream()
                  .map(TextUnitDTO::getTmTextUnitId)
                  .collect(java.util.stream.Collectors.toSet()));
      when(blobs.getString(StructuredBlobStorage.Prefix.AI_TRANSLATE_WS, "snapshot"))
          .thenReturn(
              java.util.Optional.of(
                  mapper.writeValueAsStringUnchecked(
                      new AiTranslateService.AiTranslateBlobStorage(
                          textUnits.stream()
                              .map(
                                  unit ->
                                      new AiTranslateService.TextUnitDTOWithVariantComments(
                                          unit, Set.of()))
                              .toList()))));
      when(provider.downloadFileContent(any()))
          .thenReturn(new OpenAIClient.DownloadFileContentResponse(output));
      PollableTask task = new PollableTask();
      task.setId(30L);
      return service.importBatchForRepair(
          batch, AiTranslateType.TARGET_ONLY, Status.REVIEW_NEEDED, task);
    }

    void run(AiTranslateType type) {
      run(type, "NONE");
    }

    void run(AiTranslateType type, String relatedStringsType) {
      PollableTask task = new PollableTask();
      task.setId(30L);
      service.aiTranslateNoBatch(translationInput(type, relatedStringsType, false), task);
    }

    JsonNode batchInput(AiTranslateType type, String relatedStringsType) {
      AiTranslateLegacyBatchService batchService =
          new AiTranslateLegacyBatchService(
              service.textUnitSearcher,
              service.repositoryRepository,
              service.repositoryService,
              blobs,
              configuration,
              automationConfigService,
              provider,
              mapper,
              service.assetTextUnitRepository,
              service.tmTextUnitVariantRepository,
              service.glossaryService,
              mock(AiTranslateLocalePromptSuffixService.class));
      when(provider.uploadFile(any()))
          .thenReturn(
              new OpenAIClient.UploadFileResponse(
                  "file", "file-id", "batch", "batch.jsonl", 1, 0L, "processed", null));
      when(provider.createBatch(any())).thenReturn(mock(OpenAIClient.CreateBatchResponse.class));

      var result = batchService.createBatches(translationInput(type, relatedStringsType, true));

      assertThat(result.batchCreationErrors()).isEmpty();
      ArgumentCaptor<OpenAIClient.UploadFileRequest> upload =
          ArgumentCaptor.forClass(OpenAIClient.UploadFileRequest.class);
      verify(provider).uploadFile(upload.capture());
      JsonNode uploadJson = mapper.valueToTree(upload.getValue());
      List<String> lines = uploadJson.at("/fileContent/value").asText().lines().toList();
      assertThat(lines).hasSize(1);
      JsonNode batchLine = mapper.readValueUnchecked(lines.getFirst(), JsonNode.class);
      assertThat(batchLine.at("/body/messages/0/content").asText()).isEqualTo(type.getPrompt());
      assertThat(batchLine.at("/body/response_format/json_schema/name").asText())
          .isEqualTo("request_json_format");
      return mapper.readValueUnchecked(
          batchLine.at("/body/messages/1/content").asText(), JsonNode.class);
    }

    private AiTranslateService.AiTranslateInput translationInput(
        AiTranslateType type, String relatedStringsType, boolean batch) {
      return translationInput(type, relatedStringsType, batch, null);
    }

    private AiTranslateService.AiTranslateInput translationInput(
        AiTranslateType type,
        String relatedStringsType,
        boolean batch,
        String requiredGlossaryTerm) {
      return new AiTranslateService.AiTranslateInput(
          "test",
          null,
          100,
          null,
          batch,
          null,
          null,
          relatedStringsType,
          type.name(),
          StatusFilter.FOR_TRANSLATION.name(),
          Status.REVIEW_NEEDED.name(),
          null,
          null,
          null,
          requiredGlossaryTerm,
          null,
          null,
          null,
          false,
          false,
          requiredGlossaryTerm != null,
          false,
          null);
    }
  }
}
