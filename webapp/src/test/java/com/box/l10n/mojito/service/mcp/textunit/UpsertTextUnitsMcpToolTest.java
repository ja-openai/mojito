package com.box.l10n.mojito.service.mcp.textunit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpServerService;
import com.box.l10n.mojito.service.mcp.McpToolRegistry;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService.Result;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService.RowResult;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

public class UpsertTextUnitsMcpToolTest {

  private final TextUnitUpsertService service = mock(TextUnitUpsertService.class);
  private final ObjectMapper mapper = ObjectMapper.withNoFailOnUnknownProperties();
  private final UpsertTextUnitsMcpTool tool = new UpsertTextUnitsMcpTool(mapper, service);
  private final McpServerService server = new McpServerService(new McpToolRegistry(List.of(tool)));

  @Test
  public void descriptorReusesTheDtoShapeAndExplainsStrictDestinationIds() {
    assertThat(tool.descriptor().name()).isEqualTo("text_unit.upsert");
    assertThat(tool.descriptor().readOnly()).isFalse();
    assertThat(tool.descriptor().dryRunByDefault()).isTrue();
    assertThat(tool.descriptor().description())
        .contains("strict destination", "clear tmTextUnitId", "REVIEW_NEEDED", "later source push");
    var rows =
        tool.descriptor().parameters().stream()
            .filter(parameter -> parameter.name().equals("textUnits"))
            .findFirst()
            .orElseThrow();
    assertThat(rows.jsonSchema()).containsEntry("maxItems", TextUnitUpsertService.MAX_TEXT_UNITS);
    @SuppressWarnings("unchecked")
    var item = (Map<String, Object>) rows.jsonSchema().get("items");
    assertThat(item.get("required")).isEqualTo(List.of("assetId", "name", "source"));
    assertThat(item.get("additionalProperties")).isEqualTo(true);
  }

  @Test
  public void acceptsSearchDtoFieldsAndDefaultsToPreview() throws Exception {
    when(service.upsert(anyList(), eq(true))).thenReturn(result(true));

    var response = tool.call(arguments(null));

    var rows = rowsCaptor();
    var order = inOrder(service);
    order.verify(service).requireCurrentAdmin();
    order.verify(service).upsert(rows.capture(), eq(true));
    var row = rows.getValue().getFirst();
    assertThat(row.getAssetId()).isEqualTo(1L);
    assertThat(row.getName()).isEqualTo("greeting");
    assertThat(row.getSource()).isEqualTo("Hello");
    assertThat(row.getTarget()).isEqualTo("Bonjour");
    assertThat(row.getTmTextUnitId()).isEqualTo(3L);
    assertThat(row.getTmTextUnitVariantId()).isEqualTo(4L);
    assertThat(response.error()).isFalse();
    assertThat(response.structuredContent().path("dryRun").asBoolean()).isTrue();
  }

  @Test
  public void nullDryRunAlsoPreviews() throws Exception {
    when(service.upsert(anyList(), eq(true))).thenReturn(result(true));
    var arguments = (com.fasterxml.jackson.databind.node.ObjectNode) arguments(null);
    arguments.putNull("dryRun");

    tool.call(arguments);

    verify(service).upsert(anyList(), eq(true));
  }

  @Test
  public void explicitFalseAppliesAndReturnsTheReceipt() throws Exception {
    when(service.upsert(anyList(), eq(false))).thenReturn(result(false));

    var response = tool.call(arguments(false));

    verify(service).upsert(anyList(), eq(false));
    assertThat(response.error()).isFalse();
    assertThat(response.structuredContent().path("dryRun").asBoolean()).isFalse();
    assertThat(response.structuredContent().at("/textUnits/0/tmTextUnitId").asLong()).isEqualTo(3L);
    assertThat(response.structuredContent().at("/textUnits/0/translationAction").asText())
        .isEqualTo("UPDATED");
  }

  @Test
  public void unauthorizedMalformedInputFailsBeforeConversion() {
    when(service.requireCurrentAdmin()).thenThrow(new AccessDeniedException("Admin role required"));

    var response =
        server.callTool(
            "text_unit.upsert", mapper.createObjectNode().put("textUnits", "not-an-array"));

    assertThat(response.error()).isTrue();
    assertThat(response.message()).isEqualTo("Admin role required");
    verify(service, never()).upsert(anyList(), anyBoolean());
  }

  @Test
  public void reportsStaleDestinationAsStructuredConflict() throws Exception {
    when(service.upsert(anyList(), eq(false)))
        .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Destination variant changed"));

    var response = tool.call(arguments(false));

    assertThat(response.error()).isTrue();
    assertThat(response.structuredContent().path("code").asText())
        .isEqualTo("TEXT_UNIT_UPSERT_CONFLICT");
    assertThat(response.structuredContent().at("/details/status").asInt()).isEqualTo(409);
    assertThat(response.structuredContent().toString()).doesNotContain("Bonjour");
  }

  @Test
  public void reportsIntegrityFailureWithoutOfferingAnOverride() throws Exception {
    when(service.upsert(anyList(), eq(false)))
        .thenThrow(
            new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_ENTITY, "Translation failed integrity checks"));

    var response = tool.call(arguments(false));

    assertThat(response.error()).isTrue();
    assertThat(response.structuredContent().path("code").asText())
        .isEqualTo("TEXT_UNIT_UPSERT_INTEGRITY_FAILED");
  }

  private JsonNode arguments(Boolean dryRun) throws Exception {
    var arguments =
        (com.fasterxml.jackson.databind.node.ObjectNode)
            mapper.readTree(
                """
        {"textUnits": [{
          "assetId": 1, "name": "greeting", "source": "Hello", "comment": null,
          "tmTextUnitId": 3, "tmTextUnitVariantId": 4, "tmTextUnitCurrentVariantId": 5,
          "localeId": 2, "targetLocale": "fr", "target": "Bonjour",
          "status": "APPROVED", "includedInLocalizedFile": true,
          "assetTextUnitUsages": "screen.tsx:8", "textUnitLink": "https://example.com/text-units/3"
        }]}
        """);
    if (dryRun != null) arguments.put("dryRun", dryRun);
    return arguments;
  }

  private Result result(boolean dryRun) {
    return new Result(dryRun, List.of(new RowResult(0, 3L, 5L, 6L, 2L, "EXISTING", "UPDATED")));
  }

  @SuppressWarnings({"unchecked", "rawtypes"})
  private static ArgumentCaptor<List<TextUnitDTO>> rowsCaptor() {
    return ArgumentCaptor.forClass((Class) List.class);
  }
}
