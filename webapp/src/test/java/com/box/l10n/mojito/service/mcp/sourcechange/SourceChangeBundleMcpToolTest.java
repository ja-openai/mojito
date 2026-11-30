package com.box.l10n.mojito.service.mcp.sourcechange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.mcp.McpServerService;
import com.box.l10n.mojito.service.mcp.McpToolRegistry;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ExistingTranslationPolicy;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ExportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ImportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ItemStatus;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.Result;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ReviewResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.TranslationStatusPolicy;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeBundleMcpToolTest {
  private final SourceChangeService service = mock(SourceChangeService.class);
  private final ObjectMapper mapper = ObjectMapper.withNoFailOnUnknownProperties();
  private final ExportSourceChangeBundleMcpTool export =
      new ExportSourceChangeBundleMcpTool(mapper, service);
  private final SaveSourceChangeBundleMcpTool save =
      new SaveSourceChangeBundleMcpTool(mapper, service);
  private final McpServerService server =
      new McpServerService(new McpToolRegistry(List.of(export, save)));

  @Test
  public void toolsDeclareTheirSafetyAndSharedBundleContract() {
    assertThat(export.descriptor().readOnly()).isTrue();
    assertThat(save.descriptor().readOnly()).isFalse();
    assertThat(save.descriptor().dryRunByDefault()).isTrue();
    assertThat(save.descriptor().parameters())
        .extracting(p -> p.name())
        .containsExactly("importId", "dryRun", "strings", "reviewProject");
    assertThat(save.descriptor().description())
        .contains("REUSE", "REPLACE", "SKIP", "CONFLICT", "INVALID", "FAILED", "later source push");
  }

  @Test
  public void statusPolicySchemaIsOptionalAndNullableWhileOriginalStatusRemainsRequired()
      throws Exception {
    JsonNode schema = mapper.valueToTree(SourceChangeMcpSupport.stringsSchema());
    JsonNode translation = schema.at("/items/properties/translations/items");
    assertThat(translation.at("/properties/statusPolicy/type"))
        .isEqualTo(mapper.readTree("[\"string\",\"null\"]"));
    assertThat(translation.at("/properties/statusPolicy/enum"))
        .isEqualTo(mapper.readTree("[\"KEEP\",\"NEEDS_REVIEW\",\"ACCEPTED\",null]"));
    assertThat(translation.path("required").toString())
        .contains("\"status\"", "\"includedInLocalizedFile\"", "\"decision\"")
        .doesNotContain("\"statusPolicy\"");
  }

  @Test
  public void destinationPolicyAndFingerprintAreOptionalAndReachTheSharedService()
      throws Exception {
    JsonNode schema = mapper.valueToTree(SourceChangeMcpSupport.stringsSchema()).path("items");
    assertThat(schema.at("/properties/existingTranslationPolicy/enum"))
        .isEqualTo(mapper.readTree("[\"KEEP_EXISTING\",\"OVERWRITE\",null]"));
    assertThat(schema.path("required").toString())
        .doesNotContain("existingTranslationPolicy", "destinationFingerprint");
    when(service.save(any())).thenReturn(result(true, ItemStatus.PREVIEWED, "NONE"));
    var input = arguments("");
    var source = (ObjectNode) input.at("/strings/0");
    source.put("existingTranslationPolicy", "OVERWRITE");
    source.put("destinationFingerprint", "a".repeat(64));
    assertThat(save.call(input).error()).isFalse();
    var request = ArgumentCaptor.forClass(ImportRequest.class);
    verify(service).save(request.capture());
    assertThat(request.getValue().strings().getFirst().existingTranslationPolicy())
        .isEqualTo(ExistingTranslationPolicy.OVERWRITE);
    assertThat(request.getValue().strings().getFirst().destinationFingerprint())
        .isEqualTo("a".repeat(64));
  }

  @Test
  public void unknownDestinationPolicyDoesNotReachTheService() throws Exception {
    var input = arguments("");
    ((ObjectNode) input.at("/strings/0")).put("existingTranslationPolicy", "IGNORE");
    assertThat(server.callTool("source_change.save", input).error()).isTrue();
    verify(service, never()).save(any());
  }

  @Test
  public void optionalStatusPoliciesReachTheServiceWithoutChangingBaselineStatus()
      throws Exception {
    when(service.save(any())).thenReturn(result(true, ItemStatus.PREVIEWED, "NONE"));
    for (String policy : List.of("omitted", "null", "KEEP", "NEEDS_REVIEW", "ACCEPTED")) {
      var input = arguments("");
      var translation = (ObjectNode) input.at("/strings/0/translations/0");
      if (policy.equals("null")) translation.putNull("statusPolicy");
      else if (!policy.equals("omitted")) translation.put("statusPolicy", policy);
      assertThat(save.call(input).error()).isFalse();
    }
    var request = ArgumentCaptor.forClass(ImportRequest.class);
    verify(service, org.mockito.Mockito.times(5)).save(request.capture());
    assertThat(request.getAllValues())
        .extracting(input -> input.strings().getFirst().translations().getFirst().statusPolicy())
        .containsExactly(
            null,
            null,
            TranslationStatusPolicy.KEEP,
            TranslationStatusPolicy.NEEDS_REVIEW,
            TranslationStatusPolicy.ACCEPTED);
    for (ImportRequest input : request.getAllValues()) {
      var translation = input.strings().getFirst().translations().getFirst();
      assertThat(translation.status().name()).isEqualTo("APPROVED");
      assertThat(translation.includedInLocalizedFile()).isTrue();
    }
  }

  @Test
  public void unknownStatusPolicyDoesNotReachTheService() throws Exception {
    var input = arguments("");
    ((ObjectNode) input.at("/strings/0/translations/0")).put("statusPolicy", "IGNORE");
    assertThat(server.callTool("source_change.save", input).error()).isTrue();
    verify(service, never()).save(any());
  }

  @Test
  public void exportAuthorizesBeforeConvertingAndReturnsEditableBundle() throws Exception {
    when(service.export(any())).thenReturn(new ImportRequest("import-id", true, List.of(), null));

    var response = export.call(mapper.readTree("{\"tmTextUnitIds\":[3,4],\"locales\":[\"fr\"]}"));

    var request = ArgumentCaptor.forClass(ExportRequest.class);
    var order = inOrder(service);
    order.verify(service).requireCurrentAdmin();
    order.verify(service).export(request.capture());
    assertThat(request.getValue().tmTextUnitIds()).containsExactly(3L, 4L);
    assertThat(request.getValue().locales()).containsExactly("fr");
    assertThat(response.structuredContent().path("importId").asText()).isEqualTo("import-id");
    assertThat(response.structuredContent().path("dryRun").asBoolean()).isTrue();
  }

  @Test
  public void omittedAndNullDryRunStaySafeAndBaselinesReachTheService() throws Exception {
    when(service.save(any())).thenReturn(result(true, ItemStatus.PREVIEWED, "NONE"));
    for (String extra : List.of("", ",\"dryRun\":null")) {
      var response = save.call(arguments(extra));
      assertThat(response.error()).isFalse();
      assertThat(response.structuredContent().path("dryRun").asBoolean()).isTrue();
    }
    var request = ArgumentCaptor.forClass(ImportRequest.class);
    verify(service, org.mockito.Mockito.times(2)).save(request.capture());
    for (ImportRequest input : request.getAllValues()) {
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
    when(service.save(any())).thenReturn(result(false, ItemStatus.CONFLICT, "FAILED"));

    var response = save.call(arguments(",\"dryRun\":false"));

    var request = ArgumentCaptor.forClass(ImportRequest.class);
    var order = inOrder(service);
    order.verify(service).requireCurrentAdmin();
    order.verify(service).save(request.capture());
    assertThat(request.getValue().dryRun()).isFalse();
    assertThat(response.structuredContent().at("/strings/0/status").asText()).isEqualTo("APPLIED");
    assertThat(response.structuredContent().at("/strings/1/status").asText()).isEqualTo("CONFLICT");
    assertThat(response.structuredContent().at("/reviewProject/status").asText())
        .isEqualTo("FAILED");
  }

  @Test
  public void bothToolsAuthorizeMalformedInputBeforeConversion() {
    when(service.requireCurrentAdmin()).thenThrow(new AccessDeniedException("Admin role required"));
    for (String name : List.of("source_change.export", "source_change.save")) {
      var response = server.callTool(name, mapper.createObjectNode().put("strings", "malformed"));
      assertThat(response.error()).isTrue();
      assertThat(response.message()).isEqualTo("Admin role required");
    }
    verify(service, never()).export(any());
    verify(service, never()).save(any());
  }

  @Test
  public void rejectsCoercedApplyAndMalformedBundlesBeforeService() throws Exception {
    for (String extra : List.of(",\"dryRun\":\"false\"", ",\"dryRun\":0")) {
      assertThat(server.callTool("source_change.save", arguments(extra)).error()).isTrue();
    }
    assertThat(
            server
                .callTool("source_change.save", mapper.createObjectNode().put("strings", "bad"))
                .error())
        .isTrue();
    verify(service, never()).save(any());
  }

  @Test
  public void mapsServerValidationAndConflictFailuresWithoutLosingStatus() throws Exception {
    when(service.export(any()))
        .thenThrow(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many sources"));
    var exported = export.call(mapper.readTree("{\"tmTextUnitIds\":[1]}"));
    assertThat(exported.error()).isTrue();
    assertThat(exported.structuredContent().path("code").asText())
        .isEqualTo("SOURCE_CHANGE_INVALID_ARGUMENT");
    assertThat(exported.structuredContent().at("/details/status").asInt()).isEqualTo(400);

    when(service.save(any()))
        .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Import payload changed"));
    var saved = save.call(arguments(",\"dryRun\":false"));
    assertThat(saved.error()).isTrue();
    assertThat(saved.structuredContent().path("code").asText()).isEqualTo("SOURCE_CHANGE_CONFLICT");
  }

  private JsonNode arguments(String extra) throws Exception {
    return mapper.readTree(
        """
        {"importId":"27d72955-8375-4c99-bf4a-5c9bb0997c1a", "strings":[{
          "itemId":"one", "tmTextUnitId":3, "assetId":1, "assetPath":"messages.json",
          "repositoryName":"sample", "name":"ready", "source":"It's ready",
          "newSource":"It’s ready", "translations":[{
            "localeId":2,"locale":"fr","tmTextUnitCurrentVariantId":6,"tmTextUnitVariantId":7,
            "target":"Prêt","newTarget":"Prêt","status":"APPROVED",
            "includedInLocalizedFile":true,"updatePolicy":"NORMAL","decision":"REUSE"}]}]%s}
        """
            .formatted(extra));
  }

  private Result result(boolean preview, ItemStatus status, String reviewStatus) {
    return new Result(
        "import-id",
        preview,
        List.of(
            new SourceResult(
                "one",
                3L,
                8L,
                preview ? ItemStatus.PREVIEWED : ItemStatus.APPLIED,
                List.of(),
                null),
            new SourceResult("two", 4L, null, status, List.of(), "Donor changed")),
        new ReviewResult(reviewStatus, List.of(), null));
  }
}
