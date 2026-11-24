package com.box.l10n.mojito.service.oaitranslate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.box.l10n.mojito.json.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AiTranslateTypeTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @ParameterizedTest
  @ValueSource(strings = {"TRANSLATE", "translate", "TARGET_ONLY_NEW", "target_only_new"})
  void acceptsCurrentAndHistoricalNamesWithTheSameMultiTargetContract(String name)
      throws Exception {
    AiTranslateType type = AiTranslateType.fromString(name);
    assertThat(type).isSameAs(AiTranslateType.TRANSLATE);
    assertThat(type.supportsMultipleTextUnits()).isTrue();
    assertThat(type.getOutputJsonSchemaClass())
        .isEqualTo(AiTranslateType.CompletionMultiTextUnitOutput.class);

    // Frozen evaluation settings also deserialize the enum directly through Jackson.
    AiTranslateType decoded = mapper.readValue('"' + name + '"', AiTranslateType.class);
    assertThat(decoded).isSameAs(type);
    assertThat(mapper.writeValueAsString(decoded)).isEqualTo("\"TRANSLATE\"");

    var output =
        new AiTranslateType.CompletionMultiTextUnitOutput(
            List.of(new AiTranslateType.CompletionMultiTextUnitOutput.Target(1L, "Envoyer")), null);
    type.validateCompletionOutput(List.of(1L), output);
    assertThat(type.getTargetWithMetadata(1L, output).target()).isEqualTo("Envoyer");
    assertThatThrownBy(() -> type.validateCompletionOutput(List.of(1L, 2L), output))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void legacySingleTargetModesRemainDistinctAndUnknownModesAreRejected() {
    assertThat(AiTranslateType.fromString("TARGET_ONLY").supportsMultipleTextUnits()).isFalse();
    assertThat(AiTranslateType.fromString("WITH_REVIEW").supportsMultipleTextUnits()).isFalse();
    assertThatThrownBy(() -> AiTranslateType.fromString("UNKNOWN"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> AiTranslateType.fromString(null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
