package com.box.l10n.mojito.service.mcp.sourcechange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpServerService;
import com.box.l10n.mojito.service.mcp.McpToolRegistry;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeItemResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeItemStatus;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeSaveResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceChangeStatusPolicy;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeBundleMcpToolTest {
  private final SourceChangeService sourceChangeService = mock(SourceChangeService.class);
  private final ObjectMapper objectMapper = new ObjectMapper();
  private final SaveSourceChangeBundleMcpTool saveSourceChangeBundleMcpTool =
      new SaveSourceChangeBundleMcpTool(objectMapper, sourceChangeService);
  private final McpServerService mcpServerService =
      new McpServerService(new McpToolRegistry(List.of(saveSourceChangeBundleMcpTool)));

  @Test
  public void saveDeclaresItsDryRunAndBundleContract() {
    assertThat(saveSourceChangeBundleMcpTool.descriptor().readOnly()).isFalse();
    assertThat(saveSourceChangeBundleMcpTool.descriptor().dryRunByDefault()).isTrue();
    assertThat(saveSourceChangeBundleMcpTool.descriptor().parameters())
        .extracting(p -> p.name())
        .containsExactly("importId", "dryRun", "strings");
    assertThat(saveSourceChangeBundleMcpTool.descriptor().description())
        .contains("REUSE", "REPLACE", "SKIP", "CONFLICT", "INVALID", "later source push");
  }

  @Test
  public void statusPolicySchemaIsOptionalAndNullableWhileOriginalStatusRemainsRequired()
      throws Exception {
    JsonNode schema = objectMapper.valueToTree(SourceChangeMcpSupport.stringsSchema());
    JsonNode translation = schema.at("/items/properties/translations/items");
    assertThat(translation.at("/properties/statusPolicy/type"))
        .isEqualTo(objectMapper.readTree("[\"string\",\"null\"]"));
    assertThat(translation.at("/properties/statusPolicy/enum"))
        .isEqualTo(objectMapper.readTree("[\"KEEP\",\"NEEDS_REVIEW\",\"ACCEPTED\",null]"));
    assertThat(translation.path("required").toString())
        .contains("\"status\"", "\"includedInLocalizedFile\"", "\"decision\"")
        .doesNotContain("\"statusPolicy\"");
  }

  @Test
  public void retiredDestinationInstructionsAreRejectedBeforeSave() throws Exception {
    var fields =
        Map.of("existingTranslationPolicy", "OVERWRITE", "destinationFingerprint", "a".repeat(64));
    var schema =
        objectMapper.valueToTree(SourceChangeMcpSupport.stringsSchema()).at("/items/properties");
    for (var field : fields.entrySet()) {
      assertThat(schema.has(field.getKey())).isFalse();
      var input = arguments(",\"dryRun\":false");
      ((ObjectNode) input.at("/strings/0")).put(field.getKey(), field.getValue());
      assertThat(mcpServerService.callTool("source_change.save", input).error()).isTrue();
    }
    verify(sourceChangeService, never()).save(any());
  }

  @Test
  public void optionalStatusPoliciesReachTheServiceWithoutChangingBaselineStatus()
      throws Exception {
    when(sourceChangeService.save(any()))
        .thenReturn(result(true, SourceChangeItemStatus.PREVIEWED));
    for (String policy : List.of("omitted", "null", "KEEP", "NEEDS_REVIEW", "ACCEPTED")) {
      var input = arguments("");
      var translation = (ObjectNode) input.at("/strings/0/translations/0");
      if (policy.equals("null")) translation.putNull("statusPolicy");
      else if (!policy.equals("omitted")) translation.put("statusPolicy", policy);
      assertThat(saveSourceChangeBundleMcpTool.call(input).error()).isFalse();
    }
    var request = ArgumentCaptor.forClass(SourceChangeBundle.class);
    verify(sourceChangeService, org.mockito.Mockito.times(5)).save(request.capture());
    assertThat(request.getAllValues())
        .extracting(input -> input.strings().getFirst().translations().getFirst().statusPolicy())
        .containsExactly(
            null,
            null,
            SourceChangeStatusPolicy.KEEP,
            SourceChangeStatusPolicy.NEEDS_REVIEW,
            SourceChangeStatusPolicy.ACCEPTED);
    for (SourceChangeBundle input : request.getAllValues()) {
      var translation = input.strings().getFirst().translations().getFirst();
      assertThat(translation.status().name()).isEqualTo("APPROVED");
      assertThat(translation.includedInLocalizedFile()).isTrue();
    }
  }

  @Test
  public void unknownStatusPolicyDoesNotReachTheService() throws Exception {
    var input = arguments("");
    ((ObjectNode) input.at("/strings/0/translations/0")).put("statusPolicy", "IGNORE");
    assertThat(mcpServerService.callTool("source_change.save", input).error()).isTrue();
    verify(sourceChangeService, never()).save(any());
  }

  @Test
  public void omittedAndNullDryRunStaySafeAndBaselinesReachTheService() throws Exception {
    when(sourceChangeService.save(any()))
        .thenReturn(result(true, SourceChangeItemStatus.PREVIEWED));
    for (String extra : List.of("", ",\"dryRun\":null")) {
      var response = saveSourceChangeBundleMcpTool.call(arguments(extra));
      assertThat(response.error()).isFalse();
      assertThat(response.structuredContent().path("dryRun").asBoolean()).isTrue();
    }
    var request = ArgumentCaptor.forClass(SourceChangeBundle.class);
    verify(sourceChangeService, org.mockito.Mockito.times(2)).save(request.capture());
    for (SourceChangeBundle input : request.getAllValues()) {
      assertThat(input.dryRun()).isNull();
      assertThat(input.strings().getFirst().source()).isEqualTo("It's ready");
      assertThat(input.strings().getFirst().newSource()).isEqualTo("It’s ready");
      assertThat(input.strings().getFirst().translations().getFirst().tmTextUnitVariantId())
          .isEqualTo(7L);
      assertThat(input.strings().getFirst().translations().getFirst().newTarget())
          .isEqualTo("Prêt");
    }
  }

  @Test
  public void explicitFalseAppliesAndPartialResultsRetainReceipts() throws Exception {
    when(sourceChangeService.save(any()))
        .thenReturn(result(false, SourceChangeItemStatus.CONFLICT));

    var response = saveSourceChangeBundleMcpTool.call(arguments(",\"dryRun\":false"));

    var request = ArgumentCaptor.forClass(SourceChangeBundle.class);
    var order = inOrder(sourceChangeService);
    order.verify(sourceChangeService).requireCurrentAdmin();
    order.verify(sourceChangeService).save(request.capture());
    assertThat(request.getValue().dryRun()).isFalse();
    assertThat(response.structuredContent().at("/strings/0/status").asText()).isEqualTo("APPLIED");
    assertThat(response.structuredContent().at("/strings/1/status").asText()).isEqualTo("CONFLICT");
  }

  @Test
  public void saveAuthorizesMalformedInputBeforeConversion() {
    when(sourceChangeService.requireCurrentAdmin())
        .thenThrow(new AccessDeniedException("Admin role required"));
    var response =
        mcpServerService.callTool(
            "source_change.save", objectMapper.createObjectNode().put("strings", "malformed"));
    assertThat(response.error()).isTrue();
    assertThat(response.message()).isEqualTo("Admin role required");
    verify(sourceChangeService, never()).save(any());
  }

  @Test
  public void rejectsCoercedApplyAndMalformedBundlesBeforeService() throws Exception {
    for (String extra : List.of(",\"dryRun\":\"false\"", ",\"dryRun\":0")) {
      assertThat(mcpServerService.callTool("source_change.save", arguments(extra)).error())
          .isTrue();
    }
    assertThat(
            mcpServerService
                .callTool(
                    "source_change.save", objectMapper.createObjectNode().put("strings", "bad"))
                .error())
        .isTrue();
    verify(sourceChangeService, never()).save(any());
  }

  @Test
  public void rejectsUnsupportedProtectionAndReviewInstructionsBeforeSave() throws Exception {
    for (String policy : List.of("PRESERVE", "READ_ONLY")) {
      var input = arguments(",\"dryRun\":false");
      ((com.fasterxml.jackson.databind.node.ObjectNode) input.at("/strings/0/translations/0"))
          .put("updatePolicy", policy);
      assertThatThrownBy(() -> saveSourceChangeBundleMcpTool.call(input))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("updatePolicy");
    }
    assertThatThrownBy(
            () ->
                saveSourceChangeBundleMcpTool.call(
                    arguments(",\"dryRun\":false,\"reviewProject\":{\"name\":\"Review\"}")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("reviewProject");
    verify(sourceChangeService, never()).save(any());
  }

  @Test
  public void mapsServerValidationAndConflictFailuresWithoutLosingStatus() throws Exception {
    when(sourceChangeService.save(any()))
        .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many sources"));
    var invalid = saveSourceChangeBundleMcpTool.call(arguments(""));
    assertThat(invalid.error()).isTrue();
    assertThat(invalid.structuredContent().path("code").asText())
        .isEqualTo("SOURCE_CHANGE_INVALID_ARGUMENT");
    assertThat(invalid.structuredContent().at("/details/status").asInt()).isEqualTo(400);

    org.mockito.Mockito.doThrow(
            new ResponseStatusException(HttpStatus.CONFLICT, "Import payload changed"))
        .when(sourceChangeService)
        .save(any());
    var saved = saveSourceChangeBundleMcpTool.call(arguments(",\"dryRun\":false"));
    assertThat(saved.error()).isTrue();
    assertThat(saved.structuredContent().path("code").asText()).isEqualTo("SOURCE_CHANGE_CONFLICT");
  }

  private JsonNode arguments(String extra) throws Exception {
    return objectMapper.readTree(
        """
        {"importId":"27d72955-8375-4c99-bf4a-5c9bb0997c1a", "strings":[{
          "itemId":"one", "tmTextUnitId":3, "assetId":1, "assetPath":"messages.json",
          "repositoryName":"sample", "name":"ready", "source":"It's ready",
          "newSource":"It’s ready", "translations":[{
            "localeId":2,"locale":"fr","tmTextUnitCurrentVariantId":6,"tmTextUnitVariantId":7,
            "target":"Prêt","newTarget":"Prêt","status":"APPROVED",
            "includedInLocalizedFile":true,"decision":"REUSE"}]}]%s}
        """
            .formatted(extra));
  }

  private SourceChangeSaveResult result(boolean preview, SourceChangeItemStatus status) {
    return new SourceChangeSaveResult(
        "import-id",
        preview,
        List.of(
            new SourceChangeItemResult(
                "one",
                3L,
                8L,
                preview ? SourceChangeItemStatus.PREVIEWED : SourceChangeItemStatus.APPLIED,
                List.of(),
                null),
            new SourceChangeItemResult("two", 4L, null, status, List.of(), "Donor changed")));
  }
}
