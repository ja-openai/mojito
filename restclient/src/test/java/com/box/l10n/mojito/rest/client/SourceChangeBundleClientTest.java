package com.box.l10n.mojito.rest.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeBundle;
import com.box.l10n.mojito.rest.client.sourcechange.SourceChangeModels.SourceChangeTranslationOutcome;
import com.box.l10n.mojito.rest.resttemplate.AuthenticatedRestTemplate;
import com.box.l10n.mojito.rest.resttemplate.AuthenticatedRestTemplateTest;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.junit4.SpringRunner;
import org.springframework.test.web.client.MockRestServiceServer;

@RunWith(SpringRunner.class)
@SpringBootTest(classes = {AuthenticatedRestTemplateTest.class, SourceChangeBundleClient.class})
public class SourceChangeBundleClientTest {
  @Autowired SourceChangeBundleClient sourceChangeBundleClient;
  @Autowired AuthenticatedRestTemplate authenticatedRestTemplate;
  private MockRestServiceServer server;

  @Before
  public void bindTransport() {
    server = MockRestServiceServer.bindTo(authenticatedRestTemplate.getRestTemplate()).build();
  }

  @Test
  public void bundleCanBePreviewedAndExplicitlyApplied() {
    String export = "{\"importId\":\"batch\",\"dryRun\":true,\"strings\":[]}";
    String apply = "{\"importId\":\"batch\",\"dryRun\":false,\"strings\":[]}";
    var saveUrl = requestTo(endsWith("/api/source-change-bundles/save"));
    server
        .expect(saveUrl)
        .andExpect(content().json(export))
        .andRespond(withSuccess(export, MediaType.APPLICATION_JSON));
    server
        .expect(saveUrl)
        .andExpect(content().json(apply))
        .andRespond(withSuccess(apply, MediaType.APPLICATION_JSON));

    var bundle = new SourceChangeBundle("batch", true, List.of());
    assertThat(sourceChangeBundleClient.save(bundle).dryRun()).isTrue();
    assertThat(
            sourceChangeBundleClient
                .save(new SourceChangeBundle(bundle.importId(), false, bundle.strings()))
                .dryRun())
        .isFalse();
    server.verify();
  }

  @Test
  public void applyingAnAdaptedTargetReportsAnAddition() throws Exception {
    String edited =
        """
        {"importId":"00000000-0000-4000-8000-000000000001","dryRun":false,"strings":[{
          "itemId":"one","tmTextUnitId":1,"assetId":2,"assetPath":"labels.json","repositoryName":"sample",
          "name":"open","source":"Open","newSource":"Open folder","translations":[{
            "localeId":3,"locale":"fr","tmTextUnitCurrentVariantId":4,"tmTextUnitVariantId":5,
            "target":"Ouvrir","status":"APPROVED","includedInLocalizedFile":true,
            "newTarget":"Ouvrir le dossier","decision":"REPLACE"
        }]}]}
        """;
    String result =
        """
        {"importId":"00000000-0000-4000-8000-000000000001","dryRun":false,"strings":[{
          "itemId":"one","tmTextUnitId":1,"newTmTextUnitId":6,"status":"APPLIED","translations":[{
            "localeId":3,"locale":"fr","tmTextUnitId":6,"tmTextUnitVariantId":7,"action":"REPLACE",
            "target":"Ouvrir le dossier","status":"REVIEW_NEEDED","includedInLocalizedFile":true,"outcome":"ADDED"
        }]}]}
        """;
    server
        .expect(requestTo(endsWith("/api/source-change-bundles/save")))
        .andExpect(content().json(edited))
        .andRespond(withSuccess(result, MediaType.APPLICATION_JSON));

    var bundle = new ObjectMapper().readValue(edited, SourceChangeBundle.class);
    var saved =
        sourceChangeBundleClient.save(bundle).strings().getFirst().translations().getFirst();
    assertThat(saved.target()).isEqualTo("Ouvrir le dossier");
    assertThat(saved.outcome()).isEqualTo(SourceChangeTranslationOutcome.ADDED);
    server.verify();
  }
}
