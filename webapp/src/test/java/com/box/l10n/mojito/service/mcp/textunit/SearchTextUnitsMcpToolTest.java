package com.box.l10n.mojito.service.mcp.textunit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcherParameters;
import com.box.l10n.mojito.utils.ServerConfig;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

public class SearchTextUnitsMcpToolTest {

  private final RepositoryRepository repositoryRepository =
      Mockito.mock(RepositoryRepository.class);
  private final LocaleService localeService = Mockito.mock(LocaleService.class);
  private final TextUnitSearcher textUnitSearcher = Mockito.mock(TextUnitSearcher.class);
  private final ServerConfig serverConfig = Mockito.mock(ServerConfig.class);
  private final SearchTextUnitsMcpTool tool =
      new SearchTextUnitsMcpTool(
          ObjectMapper.withNoFailOnUnknownProperties(),
          repositoryRepository,
          localeService,
          textUnitSearcher,
          serverConfig);

  @Test
  public void executeSearchesTextUnitsWithRegexAndReturnsCompactMatches() {
    Repository repository = Mockito.mock(Repository.class);
    when(repository.getId()).thenReturn(7L);
    when(repository.getName()).thenReturn("sample-project");
    when(repositoryRepository.findByName("sample-project")).thenReturn(repository);

    Locale locale = Mockito.mock(Locale.class);
    when(locale.getId()).thenReturn(950L);
    when(locale.getBcp47Tag()).thenReturn("fr");
    when(localeService.findByBcp47Tag("fr")).thenReturn(locale);

    when(serverConfig.getUrl()).thenReturn("https://mojito.example.com/");

    TextUnitDTO dto = new TextUnitDTO();
    dto.setRepositoryName("sample-project");
    dto.setTmTextUnitId(101L);
    dto.setTmTextUnitCurrentVariantId(981L);
    dto.setTmTextUnitVariantId(982L);
    dto.setName("garden.notice");
    dto.setSource("source");
    dto.setComment("comment");
    dto.setTarget("bad\u0000target");
    dto.setTargetLocale("fr");
    dto.setTargetComment("target comment");
    dto.setStatus(TMTextUnitVariant.Status.APPROVED);
    dto.setIncludedInLocalizedFile(true);
    dto.setAssetId(42L);
    dto.setAssetTextUnitId(201L);
    dto.setAssetTextUnitUsages("line 15");
    dto.setAssetPath("lang-mojito/en.json");
    dto.setBranchId(12L);
    dto.setLastSuccessfulAssetExtractionId(33L);
    dto.setAssetExtractionId(33L);
    dto.setCreatedDate(ZonedDateTime.parse("2026-04-20T18:00:00Z"));

    when(textUnitSearcher.search(any(TextUnitSearcherParameters.class))).thenReturn(List.of(dto));

    Object result =
        tool.execute(
            new SearchTextUnitsMcpTool.Input(
                "sample-project", "fr", "target", "\\u0000", "regex", 25, 5, null));

    ArgumentCaptor<TextUnitSearcherParameters> captor =
        ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(textUnitSearcher).search(captor.capture());
    TextUnitSearcherParameters parameters = captor.getValue();

    assertThat(parameters.getRepositoryNames()).containsExactly("sample-project");
    assertThat(parameters.getLocaleTags()).containsExactly("fr");
    assertThat(parameters.getLimit()).isEqualTo(25);
    assertThat(parameters.getOffset()).isEqualTo(5);
    assertThat(parameters.getTextSearch()).isNotNull();
    assertThat(parameters.getTextSearch().getPredicates()).hasSize(1);
    assertThat(parameters.getTextSearch().getPredicates().get(0).getField().getJsonValue())
        .isEqualTo("target");
    assertThat(parameters.getTextSearch().getPredicates().get(0).getSearchType().name())
        .isEqualTo("REGEX");
    assertThat(parameters.getTextSearch().getPredicates().get(0).getValue()).isEqualTo("\\u0000");

    assertThat(result)
        .isEqualTo(
            new SearchTextUnitsMcpTool.SearchResult(
                new SearchTextUnitsMcpTool.RepositoryRef(7L, "sample-project"),
                new SearchTextUnitsMcpTool.LocaleRef(950L, "fr"),
                new SearchTextUnitsMcpTool.SearchQuery("target", "regex", "\\u0000", 25, 5),
                1,
                List.of(
                    new SearchTextUnitsMcpTool.TextUnitMatch(
                        "sample-project",
                        101L,
                        "https://mojito.example.com/text-units/101?locale=fr",
                        981L,
                        982L,
                        "garden.notice",
                        "source",
                        "comment",
                        "bad\u0000target",
                        "fr",
                        "target comment",
                        "APPROVED",
                        true,
                        true,
                        "lang-mojito/en.json",
                        42L,
                        201L,
                        "line 15",
                        12L,
                        ZonedDateTime.parse("2026-04-20T18:00:00Z")))));
  }

  @Test
  public void executeRejectsUnknownSearchType() {
    assertThatThrownBy(
            () ->
                tool.execute(
                    new SearchTextUnitsMcpTool.Input(
                        "sample-project", "fr", "target", "x", "wildcard", null, null, null)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Unsupported searchType: wildcard");
  }

  @Test
  public void executeRequiresRepository() {
    assertThatThrownBy(
            () ->
                tool.execute(
                    new SearchTextUnitsMcpTool.Input(
                        null, "fr", "target", "x", null, null, null, null)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("repository is required");
  }

  @Test
  public void batchOutputPreservesFullDtoIdentityAndPluralFields() {
    Repository repository = Mockito.mock(Repository.class);
    when(repository.getId()).thenReturn(1L);
    when(repository.getName()).thenReturn("sample-repository");
    when(repositoryRepository.findByName("sample-repository")).thenReturn(repository);
    Locale locale = Mockito.mock(Locale.class);
    when(locale.getId()).thenReturn(2L);
    when(locale.getBcp47Tag()).thenReturn("fr");
    when(localeService.findByBcp47Tag("fr")).thenReturn(locale);
    TextUnitDTO dto = new TextUnitDTO();
    dto.setAssetId(3L);
    dto.setName("items.one");
    dto.setSource("One item");
    dto.setComment("Cart item count");
    dto.setLocaleId(2L);
    dto.setTargetLocale("fr");
    dto.setTarget("Un article");
    dto.setTargetComment("Reviewed count");
    dto.setStatus(TMTextUnitVariant.Status.APPROVED);
    dto.setIncludedInLocalizedFile(true);
    dto.setTmTextUnitId(4L);
    dto.setTmTextUnitCurrentVariantId(5L);
    dto.setTmTextUnitVariantId(6L);
    dto.setPluralForm("one");
    dto.setPluralFormOther("items.other");
    when(textUnitSearcher.search(any())).thenReturn(List.of(dto));
    var mapper = ObjectMapper.withNoFailOnUnknownProperties();
    var input =
        new SearchTextUnitsMcpTool.Input(
            "sample-repository", "fr", "stringId", "items.one", "exact", 10, 0, "batch");

    var response = tool.call(mapper.valueToTree(input));

    var stored = response.structuredContent().at("/textUnits/0");
    assertThat(stored.path("name").asText()).isEqualTo("items.one");
    assertThat(stored.path("source").asText()).isEqualTo("One item");
    assertThat(stored.path("comment").asText()).isEqualTo("Cart item count");
    assertThat(stored.path("localeId").asLong()).isEqualTo(2L);
    assertThat(stored.path("assetId").asLong()).isEqualTo(3L);
    assertThat(stored.path("tmTextUnitId").asLong()).isEqualTo(4L);
    assertThat(stored.path("tmTextUnitCurrentVariantId").asLong()).isEqualTo(5L);
    assertThat(stored.path("tmTextUnitVariantId").asLong()).isEqualTo(6L);
    assertThat(stored.path("target").asText()).isEqualTo("Un article");
    assertThat(stored.path("targetComment").asText()).isEqualTo("Reviewed count");
    assertThat(stored.path("status").asText()).isEqualTo("APPROVED");
    assertThat(stored.path("includedInLocalizedFile").asBoolean()).isTrue();
    assertThat(stored.path("pluralForm").asText()).isEqualTo("one");
    assertThat(stored.path("pluralFormOther").asText()).isEqualTo("items.other");
    assertThat(response.structuredContent().has("matches")).isFalse();
    TextUnitDTO roundTrip = mapper.convertValue(stored, TextUnitDTO.class);
    assertThat(roundTrip.getName()).isEqualTo(dto.getName());
    assertThat(roundTrip.getPluralForm()).isEqualTo(dto.getPluralForm());
    assertThat(roundTrip.getPluralFormOther()).isEqualTo(dto.getPluralFormOther());
    var parameters = ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(textUnitSearcher).search(parameters.capture());
    assertThat(parameters.getValue().isOrderedByTextUnitID()).isTrue();
    assertThat(parameters.getValue().getLocaleTags()).containsExactly("fr");
  }

  @Test
  public void batchWithoutLocaleSearchesAllConfiguredTargetLocales() {
    Repository repository = Mockito.mock(Repository.class);
    when(repository.getId()).thenReturn(1L);
    when(repository.getName()).thenReturn("sample-repository");
    when(repositoryRepository.findByName("sample-repository")).thenReturn(repository);
    when(textUnitSearcher.search(any())).thenReturn(List.of());

    Object result =
        tool.execute(
            new SearchTextUnitsMcpTool.Input(
                "sample-repository", null, "source", "item", "contains", 25, 50, "batch"));

    assertThat(result).isInstanceOf(SearchTextUnitsMcpTool.SearchBatchResult.class);
    assertThat(((SearchTextUnitsMcpTool.SearchBatchResult) result).locale()).isNull();
    var parameters = ArgumentCaptor.forClass(TextUnitSearcherParameters.class);
    verify(textUnitSearcher).search(parameters.capture());
    assertThat(parameters.getValue().getLocaleTags()).isNull();
    assertThat(parameters.getValue().isRootLocaleExcluded()).isTrue();
    assertThat(parameters.getValue().isOrderedByTextUnitID()).isTrue();
    assertThat(parameters.getValue().getOffset()).isEqualTo(50);
    assertThat(parameters.getValue().getLimit()).isEqualTo(25);
    verifyNoInteractions(localeService);
  }

  @Test
  public void compactOutputStillRequiresLocale() {
    assertThatThrownBy(
            () ->
                tool.execute(
                    new SearchTextUnitsMcpTool.Input(
                        "sample-repository", null, "source", "item", "contains", null, null, null)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("locale is required");
    verifyNoInteractions(repositoryRepository, localeService, textUnitSearcher);
  }

  @Test
  public void rejectsUnknownOutputFormatBeforeSearching() {
    assertThatThrownBy(
            () ->
                tool.execute(
                    new SearchTextUnitsMcpTool.Input(
                        "sample-repository",
                        "fr",
                        "source",
                        "item",
                        "contains",
                        null,
                        null,
                        "csv")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("outputFormat must be compact or batch");
    verifyNoInteractions(repositoryRepository, localeService, textUnitSearcher);
  }
}
