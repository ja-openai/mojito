package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.openai.OpenAIClient;
import com.box.l10n.mojito.service.assetTextUnit.AssetTextUnitRepository;
import com.box.l10n.mojito.service.blobstorage.StructuredBlobStorage;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.tm.TMTextUnitVariantRepository;
import com.box.l10n.mojito.service.tm.search.StatusFilter;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

public class AiTranslateLegacyBatchServiceTest {

  @Test
  public void batchRequestsCarryIdentityGlossaryProtectionAndPerStringPluralGuidance() {
    TextUnitSearcher textUnitSearcher = mock(TextUnitSearcher.class);
    RepositoryRepository repositoryRepository = mock(RepositoryRepository.class);
    RepositoryService repositoryService = mock(RepositoryService.class);
    OpenAIClient openAIClient = mock(OpenAIClient.class);
    AiTranslateLocalePromptSuffixService localePromptSuffixService =
        mock(AiTranslateLocalePromptSuffixService.class);
    when(localePromptSuffixService.getLocalePromptSuffix("fr-FR")).thenReturn("Use formal French.");
    ObjectMapper mapper = new ObjectMapper();
    AiTranslateService.configureObjectMapper(mapper);
    AiTranslateLegacyBatchService service =
        new AiTranslateLegacyBatchService(
            textUnitSearcher,
            repositoryRepository,
            repositoryService,
            mock(StructuredBlobStorage.class),
            new AiTranslateConfigurationProperties(),
            new AiTranslateAutomationConfigService(
                mock(AiTranslateAutomationConfigRepository.class),
                mapper,
                repositoryRepository,
                mock(LocaleService.class),
                mock(RepositoryAiTranslateRecommendationRepository.class),
                mock(AiTranslateRecommendationService.class)),
            openAIClient,
            mapper,
            mock(AssetTextUnitRepository.class),
            mock(TMTextUnitVariantRepository.class),
            mock(GlossaryService.class),
            localePromptSuffixService);
    Repository repository = new Repository();
    repository.setId(77L);
    repository.setName("product");
    Locale locale = new Locale();
    locale.setId(88L);
    locale.setBcp47Tag("fr-FR");
    RepositoryLocale repositoryLocale = new RepositoryLocale();
    repositoryLocale.setRepository(repository);
    repositoryLocale.setLocale(locale);
    TextUnitDTO textUnit = new TextUnitDTO();
    textUnit.setTmTextUnitId(42L);
    textUnit.setSource("Open ChatGPT");
    textUnit.setTargetLocale("fr-FR");
    TextUnitDTO pluralTextUnit = new TextUnitDTO();
    pluralTextUnit.setTmTextUnitId(43L);
    pluralTextUnit.setSource(
        "{count, plural, one {# ChatGPT workspace} other {# ChatGPT workspaces}}");
    pluralTextUnit.setTargetLocale("fr-FR");
    when(repositoryRepository.findByName("product")).thenReturn(repository);
    when(repositoryService.getRepositoryLocalesWithoutRootLocale(repository))
        .thenReturn(Set.of(repositoryLocale));
    when(textUnitSearcher.search(any())).thenReturn(List.of(textUnit, pluralTextUnit));
    when(openAIClient.uploadFile(any()))
        .thenReturn(
            new OpenAIClient.UploadFileResponse(
                "file", "file-id", "batch", "batch.jsonl", 1, 0L, "processed", null));
    when(openAIClient.createBatch(any())).thenReturn(mock(OpenAIClient.CreateBatchResponse.class));

    var result =
        service.createBatches(
            new AiTranslateService.AiTranslateInput(
                "product",
                null,
                100,
                null,
                true,
                null,
                "Keep sentences concise.",
                "NONE",
                AiTranslateType.TARGET_ONLY_NEW.name(),
                StatusFilter.FOR_TRANSLATION.name(),
                null,
                null,
                null,
                null,
                "ChatGPT",
                "Product name",
                null,
                null,
                true,
                true,
                false,
                false,
                null));

    assertThat(result.batchCreationErrors()).isEmpty();
    ArgumentCaptor<OpenAIClient.UploadFileRequest> upload =
        ArgumentCaptor.forClass(OpenAIClient.UploadFileRequest.class);
    verify(openAIClient).uploadFile(upload.capture());
    JsonNode uploadJson = mapper.valueToTree(upload.getValue());
    List<JsonNode> batchLines = batchLines(mapper, uploadJson);
    assertThat(batchLines).hasSize(2);
    JsonNode batchLine = batchLines.getFirst();
    assertThat(batchLine.at("/body/messages/0/content").asText())
        .isEqualTo(
            AiTranslateType.TARGET_ONLY_NEW.getPrompt()
                + " Use formal French. Keep sentences concise.");
    assertThat(batchLines.getLast().get("custom_id").asText()).isEqualTo("43");
    assertThat(batchLines.getLast().at("/body/messages/0/content").asText())
        .contains(
            "Plural requirements for target locale fr-FR:",
            "cardinal plural rules have 3 categories: one, many, other");
    String pluralPrompt = batchLines.getLast().at("/body/messages/0/content").asText();
    assertThat(pluralPrompt.indexOf("Use formal French."))
        .isLessThan(pluralPrompt.indexOf("Plural requirements for target locale fr-FR:"));
    assertThat(pluralPrompt.indexOf("Plural requirements for target locale fr-FR:"))
        .isLessThan(pluralPrompt.indexOf("Keep sentences concise."));
    verify(localePromptSuffixService).getLocalePromptSuffix("fr-FR");
    assertThat(batchLine.get("custom_id").asText()).isEqualTo("42");
    assertThat(batchLine.at("/body/service_tier").isMissingNode()).isTrue();
    assertThat(batchLine.at("/body/reasoning_effort").asText()).isEqualTo("max");
    JsonNode input =
        mapper.readValueUnchecked(
            batchLine.at("/body/messages/1/content").asText(), JsonNode.class);
    assertThat(input.get("locale").asText()).isEqualTo("fr-FR");
    assertThat(input.at("/textUnitsToTranslate/0/tmTextUnitId").asLong()).isEqualTo(42L);
    assertThat(input.at("/textUnitsToTranslate/0/source").asText()).isEqualTo("Open ChatGPT");
    assertThat(input.at("/textUnitsToTranslate/0/glossaryTerms/0/doNotTranslate").asBoolean())
        .isTrue();
    assertThat(input.at("/textUnitsToTranslate/0/glossaryTerms/0/termTarget").asText())
        .isEqualTo("ChatGPT");

    when(localePromptSuffixService.getLocalePromptSuffix("fr-FR")).thenReturn(null);
    service.createBatches(
        new AiTranslateService.AiTranslateInput(
            "product",
            null,
            100,
            null,
            true,
            "gpt-4.1",
            null,
            "NONE",
            AiTranslateType.TARGET_ONLY.name(),
            StatusFilter.FOR_TRANSLATION.name(),
            null,
            null,
            null,
            null,
            "ChatGPT",
            "Product name",
            null,
            null,
            true,
            true,
            false,
            false,
            null));

    verify(openAIClient, times(2)).uploadFile(upload.capture());
    JsonNode legacyUpload = mapper.valueToTree(upload.getValue());
    List<JsonNode> legacyBatchLines = batchLines(mapper, legacyUpload);
    assertThat(legacyBatchLines).hasSize(2);
    JsonNode legacyBatchLine = legacyBatchLines.getFirst();
    assertThat(legacyBatchLine.at("/body/messages/0/content").asText())
        .isEqualTo(AiTranslateType.TARGET_ONLY.getPrompt());
    assertThat(legacyBatchLines.getLast().at("/body/messages/0/content").asText())
        .contains(
            "Plural requirements for target locale fr-FR:",
            "cardinal plural rules have 3 categories: one, many, other");
    assertThat(legacyBatchLine.at("/body/reasoning_effort").isMissingNode()).isTrue();
    JsonNode legacyInput =
        mapper.readValueUnchecked(
            legacyBatchLine.at("/body/messages/1/content").asText(), JsonNode.class);
    assertThat(legacyInput.get("source").asText()).isEqualTo("Open ChatGPT");
    assertThat(legacyInput.has("textUnitsToTranslate")).isFalse();
  }

  private static List<JsonNode> batchLines(ObjectMapper mapper, JsonNode uploadJson) {
    return uploadJson
        .at("/fileContent/value")
        .asText()
        .lines()
        .map(line -> mapper.readValueUnchecked(line, JsonNode.class))
        .toList();
  }

  @Test
  public void multiTextUnitBatchOmitsUntranslatedGlossaryTerms() {
    assertBatchOmitsUntranslatedGlossaryTerms(AiTranslateType.TARGET_ONLY_NEW);
  }

  @Test
  public void singleTextUnitBatchOmitsUntranslatedGlossaryTerms() {
    assertBatchOmitsUntranslatedGlossaryTerms(AiTranslateType.TARGET_ONLY);
  }

  private void assertBatchOmitsUntranslatedGlossaryTerms(AiTranslateType translateType) {
    TextUnitSearcher textUnitSearcher = mock(TextUnitSearcher.class);
    RepositoryRepository repositoryRepository = mock(RepositoryRepository.class);
    RepositoryService repositoryService = mock(RepositoryService.class);
    OpenAIClient openAIClient = mock(OpenAIClient.class);
    GlossaryService glossaryService = mock(GlossaryService.class);
    ObjectMapper mapper = new ObjectMapper();
    AiTranslateService.configureObjectMapper(mapper);
    AiTranslateLegacyBatchService service =
        new AiTranslateLegacyBatchService(
            textUnitSearcher,
            repositoryRepository,
            repositoryService,
            mock(StructuredBlobStorage.class),
            new AiTranslateConfigurationProperties(),
            new AiTranslateAutomationConfigService(
                mock(AiTranslateAutomationConfigRepository.class),
                mapper,
                repositoryRepository,
                mock(LocaleService.class),
                mock(RepositoryAiTranslateRecommendationRepository.class),
                mock(AiTranslateRecommendationService.class)),
            openAIClient,
            mapper,
            mock(AssetTextUnitRepository.class),
            mock(TMTextUnitVariantRepository.class),
            glossaryService,
            mock(AiTranslateLocalePromptSuffixService.class));
    Repository repository = new Repository();
    repository.setId(77L);
    repository.setName("product");
    Locale locale = new Locale();
    locale.setId(88L);
    locale.setBcp47Tag("he");
    RepositoryLocale repositoryLocale = new RepositoryLocale();
    repositoryLocale.setRepository(repository);
    repositoryLocale.setLocale(locale);
    TextUnitDTO textUnit = new TextUnitDTO();
    textUnit.setTmTextUnitId(42L);
    textUnit.setSource("Create Save Submit Open ChatGPT Codex");
    textUnit.setTargetLocale("he");
    textUnit.setSource(textUnit.getSource() + " news");
    GlossaryService.GlossaryTrie glossaryTrie = new GlossaryService.GlossaryTrie();
    glossaryTrie.addTerm(batchGlossaryTerm(7L, "new", "חדש", false));
    glossaryTrie.addTerm(batchGlossaryTerm(1L, "Create", null, false));
    glossaryTrie.addTerm(batchGlossaryTerm(2L, "Save", "", false));
    glossaryTrie.addTerm(batchGlossaryTerm(3L, "Submit", " \t ", false));
    glossaryTrie.addTerm(batchGlossaryTerm(4L, "Open", "פתיחה", false));
    glossaryTrie.addTerm(batchGlossaryTerm(5L, "ChatGPT", null, true));
    glossaryTrie.addTerm(batchGlossaryTerm(6L, "Codex", " \t ", true));
    when(repositoryRepository.findByName("product")).thenReturn(repository);
    when(repositoryService.getRepositoryLocalesWithoutRootLocale(repository))
        .thenReturn(Set.of(repositoryLocale));
    when(textUnitSearcher.search(any())).thenReturn(List.of(textUnit));
    when(glossaryService.loadLinkedGlossaryTrieForLocale(77L, "he")).thenReturn(glossaryTrie);
    when(openAIClient.uploadFile(any()))
        .thenReturn(
            new OpenAIClient.UploadFileResponse(
                "file", "file-id", "batch", "batch.jsonl", 1, 0L, "processed", null));
    when(openAIClient.createBatch(any())).thenReturn(mock(OpenAIClient.CreateBatchResponse.class));

    var result =
        service.createBatches(
            new AiTranslateService.AiTranslateInput(
                "product",
                null,
                100,
                null,
                true,
                null,
                null,
                "NONE",
                translateType.name(),
                StatusFilter.FOR_TRANSLATION.name(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                false,
                false,
                false,
                null));

    assertThat(result.batchCreationErrors()).isEmpty();
    ArgumentCaptor<OpenAIClient.UploadFileRequest> upload =
        ArgumentCaptor.forClass(OpenAIClient.UploadFileRequest.class);
    verify(openAIClient).uploadFile(upload.capture());
    List<JsonNode> batchLines = batchLines(mapper, mapper.valueToTree(upload.getValue()));
    assertThat(batchLines).hasSize(1);
    JsonNode input =
        mapper.readValueUnchecked(
            batchLines.getFirst().at("/body/messages/1/content").asText(), JsonNode.class);
    assertThat(input.path("locale").asText()).isEqualTo("he");
    JsonNode glossaryTerms =
        translateType == AiTranslateType.TARGET_ONLY_NEW
            ? input.at("/textUnitsToTranslate/0/glossaryTerms")
            : input.path("glossaryTerms");
    assertThat(glossaryTerms)
        .extracting(term -> term.path("term").asText())
        .containsExactly("Open", "ChatGPT", "Codex");
    assertThat(glossaryTerms)
        .extracting(term -> term.path("termTarget").asText())
        .containsExactly("פתיחה", "ChatGPT", "Codex");
    assertThat(glossaryTerms)
        .extracting(term -> term.path("doNotTranslate").asBoolean())
        .containsExactly(false, true, true);
  }

  private static GlossaryService.GlossaryTerm batchGlossaryTerm(
      long id, String source, String target, boolean doNotTranslate) {
    return new GlossaryService.GlossaryTerm(
        id,
        1L,
        "Core",
        source,
        source,
        "Source description",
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

  @Test
  public void emptyLocaleSkipsGlossaryBlobStorageAndProviderRequests() {
    TextUnitSearcher textUnitSearcher = mock(TextUnitSearcher.class);
    RepositoryRepository repositoryRepository = mock(RepositoryRepository.class);
    RepositoryService repositoryService = mock(RepositoryService.class);
    StructuredBlobStorage structuredBlobStorage = mock(StructuredBlobStorage.class);
    OpenAIClient openAIClient = mock(OpenAIClient.class);
    GlossaryService glossaryService = mock(GlossaryService.class);
    AiTranslateLocalePromptSuffixService localePromptSuffixService =
        mock(AiTranslateLocalePromptSuffixService.class);
    AiTranslateLegacyBatchService legacyBatchService =
        new AiTranslateLegacyBatchService(
            textUnitSearcher,
            repositoryRepository,
            repositoryService,
            structuredBlobStorage,
            new AiTranslateConfigurationProperties(),
            new AiTranslateAutomationConfigService(
                mock(AiTranslateAutomationConfigRepository.class),
                new ObjectMapper(),
                repositoryRepository,
                mock(LocaleService.class),
                mock(RepositoryAiTranslateRecommendationRepository.class),
                mock(AiTranslateRecommendationService.class)),
            openAIClient,
            mock(ObjectMapper.class),
            mock(AssetTextUnitRepository.class),
            mock(TMTextUnitVariantRepository.class),
            glossaryService,
            localePromptSuffixService);

    Repository repository = new Repository();
    repository.setId(77L);
    repository.setName("product-repository");
    Locale locale = new Locale();
    locale.setId(88L);
    locale.setBcp47Tag("fr-FR");
    RepositoryLocale repositoryLocale = new RepositoryLocale();
    repositoryLocale.setRepository(repository);
    repositoryLocale.setLocale(locale);

    when(repositoryRepository.findByName("product-repository")).thenReturn(repository);
    when(repositoryService.getRepositoryLocalesWithoutRootLocale(repository))
        .thenReturn(Set.of(repositoryLocale));
    when(textUnitSearcher.search(any())).thenReturn(List.of());

    AiTranslateLegacyBatchService.LegacyBatchCreationResult result =
        legacyBatchService.createBatches(
            new AiTranslateService.AiTranslateInput(
                "product-repository",
                null,
                100,
                null,
                true,
                null,
                null,
                "NONE",
                AiTranslateType.WITH_REVIEW.name(),
                StatusFilter.FOR_TRANSLATION.name(),
                null,
                null,
                null,
                "Core",
                null,
                null,
                null,
                null,
                false,
                false,
                false,
                false,
                null));

    assertEquals(List.of(), result.createdBatches());
    assertEquals(List.of("fr-FR"), result.skippedLocales());
    assertEquals(List.of(), result.batchCreationErrors());
    verifyNoInteractions(
        glossaryService, localePromptSuffixService, structuredBlobStorage, openAIClient);
  }
}
