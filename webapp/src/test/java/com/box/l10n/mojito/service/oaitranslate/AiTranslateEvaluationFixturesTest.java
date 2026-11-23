package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class AiTranslateEvaluationFixturesTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  @Test
  public void loadsAllOriginalFixtureFamiliesAndUsesProductionContextProviders() {
    var strategies = AiTranslateEvaluationFixtures.load(fixture("strategy_cases.json"));
    var challenges = AiTranslateEvaluationFixtures.load(fixture("challenge_cases.json"));
    var documents = AiTranslateEvaluationFixtures.load(fixture("mdx-fixtures/manifest.json"));
    assertThat(strategies).hasSize(6);
    assertThat(challenges).hasSize(12);
    assertThat(documents).hasSize(2);
    for (var scenarios : List.of(strategies, challenges, documents)) {
      for (var scenario : scenarios) {
        for (String locale : scenario.locales()) {
          for (String mode : List.of("NONE", "USAGES", "ID_PREFIX", "ASSET")) {
            var input = AiTranslateEvaluationFixtures.prepare(scenario, locale, mode, false);
            assertThat(input.units()).isNotEmpty();
            assertThat(input.fixtureHashes()).isNotEmpty();
            if (mode.equals("ASSET")) {
              assertThat(input.documents()).hasSize(input.units().size());
              assertThat(input.documents().values()).allMatch(snapshot -> snapshot.complete());
            } else assertThat(input.documents()).isEmpty();
          }
        }
      }
    }
  }

  @Test
  public void rejectsDuplicateIdentityAndSelectedAnswerLeakage() throws Exception {
    ObjectNode data = dataset();
    ((ObjectNode) data.at("/cases/0/units/1")).put("id", 1);
    Path duplicate = write(data);
    assertThatThrownBy(() -> AiTranslateEvaluationFixtures.load(duplicate))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Duplicate unit ID");
    data = dataset();
    ((ObjectNode) data.at("/cases/0/targets/fr")).put("1", "An answer");
    Path leaked = write(data);
    assertThatThrownBy(() -> AiTranslateEvaluationFixtures.load(leaked))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Selected answer leaked");
  }

  @Test
  public void rejectsMissingSelectedUnitAndInvalidProbeScope() throws Exception {
    ObjectNode data = dataset();
    ((ArrayNode) data.at("/cases/0/selected_ids")).add(99);
    Path missing = write(data);
    assertThatThrownBy(() -> AiTranslateEvaluationFixtures.load(missing))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Selected ID outside");
    data = dataset();
    ObjectNode locale = ((ObjectNode) data.at("/cases/0")).putObject("checks").putObject("fr");
    locale.putArray("2").addObject().put("kind", "contains").put("value", "Answer");
    Path invalid = write(data);
    assertThatThrownBy(() -> AiTranslateEvaluationFixtures.load(invalid))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Reference outside");
  }

  @Test
  public void evaluatorOnlyFactsAndReferenceAnswersStayOutOfSelectedInputs() throws Exception {
    var scenario = AiTranslateEvaluationFixtures.load(write(dataset())).getFirst();
    var input = AiTranslateEvaluationFixtures.prepare(scenario, "fr", "ASSET", false);
    String generated = JSON.writeValueAsString(List.of(input.units(), input.documents()));
    assertThat(generated)
        .contains("Context target")
        .doesNotContain("SECRET_RUBRIC", "ORACLE_FACT", "WRONG_SENSE_CHECK");
    assertThat(input.rubric()).containsExactly("SECRET_RUBRIC");
    assertThat(input.checks().toString()).contains("WRONG_SENSE_CHECK");
    assertThat(input.units().getFirst().input().existingTarget()).isNull();
  }

  @Test
  public void visualPairWithoutImagesHasIdenticalRequestsAndNoCaseLabels() {
    var pair =
        AiTranslateEvaluationFixtures.load(fixture("challenge_cases.json")).stream()
            .filter(
                scenario ->
                    scenario.id().equals("visual_open_status")
                        || scenario.id().equals("visual_open_action"))
            .toList();
    assertThat(pair).hasSize(2);
    var mapper = new com.box.l10n.mojito.json.ObjectMapper();
    AiTranslateService.configureObjectMapper(mapper);
    var generation = new AiTranslateGeneration(mapper);
    var settings =
        new AiTranslateGeneration.Settings(
            "fr",
            "example-model",
            AiTranslateType.TARGET_ONLY_NEW,
            "medium",
            "low",
            "default",
            null,
            null);
    for (String mode : List.of("NONE", "USAGES", "ID_PREFIX", "ASSET")) {
      List<String> requests =
          pair.stream()
              .map(
                  scenario -> {
                    var input = AiTranslateEvaluationFixtures.prepare(scenario, "fr", mode, false);
                    String generationData =
                        mapper.writeValueAsStringUnchecked(
                            List.of(input.units(), input.documents()));
                    assertThat(generationData)
                        .doesNotContain("visual_open_status", "visual_open_action");
                    var planned =
                        generation.prepare(
                            settings, input.units(), input.documents(), input.screenshotDataUrls());
                    assertThat(planned).hasSize(1);
                    return mapper.writeValueAsStringUnchecked(planned.getFirst().request());
                  })
              .toList();
      assertThat(requests.getFirst())
          .as("paired requests without screenshots in %s", mode)
          .isEqualTo(requests.getLast())
          .doesNotContain("visual_open_status", "visual_open_action");
    }
  }

  @Test
  public void virtualHistoricalTargetIsLabeledAndDoesNotGainInventedUsagePaths() {
    var scenario =
        AiTranslateEvaluationFixtures.load(fixture("strategy_cases.json")).stream()
            .filter(item -> item.id().equals("virtual_role_update"))
            .findFirst()
            .orElseThrow();
    var input = AiTranslateEvaluationFixtures.prepare(scenario, "fr", "ASSET", false);
    assertThat(input.units().getFirst().input().existingTarget().comment())
        .contains("Historical fixture target");
    assertThat(input.documents().values()).allMatch(snapshot -> snapshot.branchId() == null);
    assertThat(input.documents().values())
        .allMatch(snapshot -> snapshot.order().equals("EXPLICIT_ASSET"));
    var usages = AiTranslateEvaluationFixtures.prepare(scenario, "fr", "USAGES", false);
    assertThat(usages.units()).allMatch(unit -> unit.input().relatedStrings().isEmpty());
    assertThat(usages.units().getFirst().input().existingTarget().hasBrokenPlaceholders()).isTrue();
  }

  @Test
  public void actualUsageSelectionKeepsSyntheticSectionsSeparate() throws Exception {
    ObjectNode data = dataset();
    ((ObjectNode) data.at("/cases/0/units/1")).put("section", "elsewhere");
    var scenario = AiTranslateEvaluationFixtures.load(write(data)).getFirst();
    var input = AiTranslateEvaluationFixtures.prepare(scenario, "fr", "USAGES", false);
    assertThat(input.units().getFirst().input().relatedStrings()).isEmpty();
    var asset = AiTranslateEvaluationFixtures.prepare(scenario, "fr", "ASSET", false);
    assertThat(asset.documents().values().iterator().next().units()).hasSize(2);
  }

  @Test
  public void screenshotsUseProductionCommentLinkAndAreFrozenWithHashes() {
    var scenario = AiTranslateEvaluationFixtures.load(fixture("challenge_cases.json")).getFirst();
    var withImage = AiTranslateEvaluationFixtures.prepare(scenario, "fr", "ASSET", true);
    var withoutImage = AiTranslateEvaluationFixtures.prepare(scenario, "fr", "ASSET", false);
    String id =
        AiTranslateScreenshotService.extractScreenshotUUID(
            withImage.units().getFirst().textUnit().getComment());
    assertThat(id).isNotNull();
    assertThat(withImage.screenshotDataUrls()).containsKey(id);
    assertThat(withImage.screenshotDataUrls().get(id)).startsWith("data:image/png;base64,");
    assertThat(withImage.fixtureHashes()).hasSize(2).isEqualTo(withoutImage.fixtureHashes());
    assertThat(withoutImage.screenshotDataUrls()).isEmpty();
    assertThat(
            AiTranslateScreenshotService.extractScreenshotUUID(
                withoutImage.units().getFirst().textUnit().getComment()))
        .isNull();
  }

  @Test
  public void mdxUsesProductionOrderAndRejectsChangedProtectedLiterals() {
    var scenario =
        AiTranslateEvaluationFixtures.load(fixture("mdx-fixtures/manifest.json")).getFirst();
    var input = AiTranslateEvaluationFixtures.prepare(scenario, "fr", "ASSET", false);
    assertThat(input.units()).hasSize(6);
    assertThat(input.documents().values())
        .allMatch(snapshot -> snapshot.order().equals("MDX_BLOCKS"));
    Map<Long, String> targets = new LinkedHashMap<>();
    input
        .units()
        .forEach(
            unit -> targets.put(unit.textUnit().getTmTextUnitId(), unit.textUnit().getSource()));
    assertThat(AiTranslateEvaluationFixtures.validateTargets(input.validation(), targets))
        .isEmpty();
    var linked =
        input.units().stream()
            .filter(unit -> unit.textUnit().getSource().contains("]("))
            .findFirst()
            .orElseThrow();
    targets.put(
        linked.textUnit().getTmTextUnitId(),
        linked.textUnit().getSource().replaceFirst("\\]\\(", "](https://example.com/changed/"));
    assertThat(AiTranslateEvaluationFixtures.validateTargets(input.validation(), targets))
        .isNotEmpty();
    targets.remove(input.units().getFirst().textUnit().getTmTextUnitId());
    assertThat(AiTranslateEvaluationFixtures.validateTargets(input.validation(), targets))
        .isNotEmpty();
  }

  @Test
  public void fixtureAssetCannotEscapeSourceDirectory() throws Exception {
    ObjectNode data = dataset();
    ((ObjectNode) data.at("/cases/0")).put("screenshot", "../outside.png");
    Path file = write(data);
    Files.write(
        file.getParent().getParent().resolve("outside.png"),
        new byte[] {(byte) 0x89, 'P', 'N', 'G', 0, 0, 0, 0});
    var scenario = AiTranslateEvaluationFixtures.load(file).getFirst();
    assertThatThrownBy(() -> AiTranslateEvaluationFixtures.prepare(scenario, "fr", "ASSET", true))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("escapes its directory");
  }

  private ObjectNode dataset() throws Exception {
    return (ObjectNode)
        JSON.readTree(
            """
        {"locales":["fr"],"cases":[{"id":"example","kind":"resource_bundle",
        "selected_ids":[1],"units":[
          {"id":1,"source":"Open","comment":"Action","position":0,"section":"main"},
          {"id":2,"source":"Context","comment":"","position":1,"section":"main"}],
        "targets":{"fr":{"2":"Context target"}},
        "evidence":[{"text":"ORACLE_FACT","unit_ids":[1]}],
        "rubric":["SECRET_RUBRIC"],
        "checks":{"fr":{"1":[{"kind":"not_contains","value":"WRONG_SENSE_CHECK"}]}}}]}
        """);
  }

  private Path write(ObjectNode data) throws Exception {
    Path file = temporary.newFolder().toPath().resolve("cases.json");
    JSON.writeValue(file.toFile(), data);
    return file;
  }

  private static Path fixture(String name) {
    Path root = Path.of("").toAbsolutePath();
    if (!Files.isDirectory(root.resolve("dev-tools"))) root = root.getParent();
    return root.resolve("dev-tools/translation-eval").resolve(name);
  }
}
