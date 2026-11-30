package com.box.l10n.mojito.rest.sourcechange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.WSTestBase;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.client.HttpClientErrorException;

public class SourceChangeBundleWSTest extends WSTestBase {
  @MockitoBean SourceChangeService sourceChangeService;

  @Test
  public void saveMapsEditInstructionsAndReturnsAllReceiptFields() throws Exception {
    var mapper = new ObjectMapper();
    var translation =
        new SourceChangeModels.SourceChangeTranslation(
            2L,
            "fr",
            7L,
            8L,
            "Solde",
            "financial context",
            Status.APPROVED,
            true,
            "Solde disponible",
            SourceChangeModels.SourceChangeDecision.REPLACE,
            SourceChangeModels.SourceChangeStatusPolicy.NEEDS_REVIEW);
    var source =
        new SourceChangeModels.SourceChangeItem(
            "balance",
            3L,
            4L,
            "ledger.json",
            "sample",
            "wallet.balance",
            "Balance",
            "available funds",
            "one",
            "Balances",
            "Available balance",
            List.of(translation));
    var bundle = new SourceChangeModels.SourceChangeBundle("bundle-id", true, List.of(source));
    var targetResult =
        new SourceChangeModels.SourceChangeTranslationResult(
            2L,
            "fr",
            9L,
            10L,
            SourceChangeModels.SourceChangeDecision.REPLACE,
            "Solde disponible",
            Status.REVIEW_NEEDED,
            false,
            "Target needs review",
            SourceChangeModels.SourceChangeTranslationOutcome.ADDED);
    var sourceResult =
        new SourceChangeModels.SourceChangeItemResult(
            "balance",
            3L,
            9L,
            SourceChangeModels.SourceChangeItemStatus.PREVIEWED,
            List.of(targetResult),
            null);
    var receipt =
        new SourceChangeModels.SourceChangeSaveResult("bundle-id", true, List.of(sourceResult));
    when(sourceChangeService.save(bundle)).thenReturn(receipt);

    var saved =
        authenticatedRestTemplate.postForObject(
            "/api/source-change-bundles/save", bundle, JsonNode.class);
    verify(sourceChangeService).save(bundle);
    assertThat(mapper.treeToValue(saved, SourceChangeModels.SourceChangeSaveResult.class))
        .isEqualTo(receipt);
  }

  @Test
  public void onlyLiteralFalseReachesTheServiceAsApplyIntent() {
    var mapper = new ObjectMapper();
    when(sourceChangeService.save(any()))
        .thenReturn(new SourceChangeModels.SourceChangeSaveResult("bundle", true, List.of()));
    for (String mode : List.of("", ",\"dryRun\":null", ",\"dryRun\":true", ",\"dryRun\":false")) {
      var input = mapper.readTreeUnchecked("{\"importId\":\"bundle\",\"strings\":[]" + mode + "}");
      authenticatedRestTemplate.postForObject(
          "/api/source-change-bundles/save", input, JsonNode.class);
    }
    var requests = ArgumentCaptor.forClass(SourceChangeModels.SourceChangeBundle.class);
    verify(sourceChangeService, times(4)).save(requests.capture());
    assertThat(requests.getAllValues())
        .extracting(SourceChangeModels.SourceChangeBundle::dryRun)
        .containsExactly(null, null, true, false);
  }

  @Test
  public void malformedSaveReturnsBadRequestBeforeReachingTheWriteService() {
    for (var request :
        List.of(
            Map.of("dryRun", "false", "strings", List.of()),
            Map.of("dryRun", 0, "strings", List.of()),
            Map.of("dryRun", false, "reviewProject", Map.of("name", "Review")),
            Map.of(
                "dryRun",
                false,
                "strings",
                List.of(Map.of("existingTranslationPolicy", "OVERWRITE"))),
            Map.of(
                "dryRun",
                false,
                "strings",
                List.of(Map.of("destinationFingerprint", "a".repeat(64)))),
            Map.of(
                "dryRun",
                false,
                "strings",
                List.of(Map.of("translations", List.of(Map.of("decision", 1))))),
            Map.of(
                "dryRun",
                false,
                "strings",
                List.of(Map.of("translations", List.of(Map.of("statusPolicy", 2))))),
            Map.of(
                "dryRun",
                false,
                "strings",
                List.of(Map.of("translations", List.of(Map.of("updatePolicy", "READ_ONLY"))))))) {
      var error =
          assertThrows(
              HttpClientErrorException.class,
              () ->
                  authenticatedRestTemplate.postForObject(
                      "/api/source-change-bundles/save", request, String.class));
      assertThat(error.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
    verify(sourceChangeService, never()).save(any());
  }
}
