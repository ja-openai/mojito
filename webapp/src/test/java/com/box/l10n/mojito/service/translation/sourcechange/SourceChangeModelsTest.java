package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.*;

import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.json.ObjectMapper;
import org.junit.Test;

public class SourceChangeModelsTest {
  private final SourceChangeJson json = new SourceChangeJson(new ObjectMapper());

  @Test
  public void omittedDestinationOptionsPreserveLegacySourcePayloadAndExplicitChoiceChangesHash() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    var original = f.bundle();
    String legacy = json.write(original);
    assertThat(legacy).doesNotContain("existingTranslationPolicy", "destinationFingerprint");
    assertThat(json.write(json.read(legacy, SourceBundle.class))).isEqualTo(legacy);
    var selected =
        f.destinationPolicy(original, ExistingTranslationPolicy.OVERWRITE, "a".repeat(64));
    assertThat(json.hash(selected)).isNotEqualTo(json.hash(original));
    assertThat(json.read(json.write(selected), SourceBundle.class)).isEqualTo(selected);
  }

  @Test
  public void omittedStatusPolicyPreservesLegacyPayloadFingerprint() {
    String legacy =
        """
        {"localeId":20,"locale":"fr","tmTextUnitCurrentVariantId":30,"tmTextUnitVariantId":31,"target":"Bonjour","targetComment":null,"status":"APPROVED","includedInLocalizedFile":true,"updatePolicy":"NORMAL","newTarget":"Bonjour","decision":"REUSE"}
        """
            .strip();

    Translation decoded = json.read(legacy, Translation.class);

    assertThat(decoded.statusPolicy()).isNull();
    assertThat(json.write(decoded)).isEqualTo(legacy);
    var explicit =
        new Translation(
            20L,
            "fr",
            30L,
            31L,
            "Bonjour",
            null,
            Status.APPROVED,
            true,
            TranslationUpdatePolicy.NORMAL,
            "Bonjour",
            Decision.REUSE,
            TranslationStatusPolicy.KEEP);
    assertThat(json.hash(explicit)).isNotEqualTo(json.hash(decoded));
    assertThat(json.read(json.write(explicit), Translation.class)).isEqualTo(explicit);
  }

  @Test
  public void legacyReceiptTargetsRemainReadableAndIntegrityErrorsRoundTrip() {
    String legacy =
        """
        {"localeId":20,"locale":"fr","tmTextUnitId":100,"tmTextUnitVariantId":200,"action":"REUSE","target":"Bonjour","status":"APPROVED","includedInLocalizedFile":true}
        """
            .strip();

    var decoded = json.read(legacy, TranslationResult.class);

    assertThat(decoded.integrityError()).isNull();
    assertThat(json.write(decoded)).isEqualTo(legacy);
    var rejected =
        new TranslationResult(
            20L,
            "fr",
            100L,
            200L,
            Decision.REUSE,
            "Bonjour",
            Status.TRANSLATION_NEEDED,
            false,
            "The target is missing placeholder {name}");
    assertThat(json.read(json.write(rejected), TranslationResult.class)).isEqualTo(rejected);
  }
}
