package com.box.l10n.mojito.rest.entity;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.Test;

public class RepositoryIntegrityMetadataTest {
  private final ObjectMapper json = new ObjectMapper();

  @Test
  public void responseMetadataDoesNotReplaceLocalRulesOrReturnInPatch() throws Exception {
    Repository repository =
        json.readValue(
            """
        {"id":7,"assetIntegrityCheckers":[{"assetExtension":"properties","integrityCheckerType":"MESSAGE_FORMAT"}],
         "effectiveIntegrityCheckers":[{"assetExtension":"json","integrityCheckerType":"FORMATJS"}],
         "integrityCheckerConfigurationName":"formatjs-monorepo"}
        """,
            Repository.class);

    assertThat(repository.getIntegrityCheckerConfigurationName()).isEqualTo("formatjs-monorepo");
    assertThat(repository.getEffectiveIntegrityCheckers())
        .extracting(IntegrityChecker::getIntegrityCheckerType)
        .containsExactly(IntegrityCheckerType.FORMATJS);
    assertThat(repository.getIntegrityCheckers())
        .extracting(IntegrityChecker::getIntegrityCheckerType)
        .containsExactly(IntegrityCheckerType.MESSAGE_FORMAT);
    var patch = json.valueToTree(repository);
    assertThat(patch.has("effectiveIntegrityCheckers")).isFalse();
    assertThat(patch.has("integrityCheckerConfigurationName")).isFalse();
    assertThat(patch.path("assetIntegrityCheckers").get(0).path("integrityCheckerType").asText())
        .isEqualTo("MESSAGE_FORMAT");
  }

  @Test
  public void distinguishesOlderServersFromExplicitlyEmptyEffectiveRules() throws Exception {
    assertThat(json.readValue("{}", Repository.class).getEffectiveIntegrityCheckers()).isNull();
    assertThat(
            json.readValue("{\"effectiveIntegrityCheckers\":[]}", Repository.class)
                .getEffectiveIntegrityCheckers())
        .isEmpty();
  }
}
