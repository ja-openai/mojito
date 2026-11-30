package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeTransactionServiceTest.fails;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant.Status;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.tm.AddTMTextUnitCurrentVariantResult;
import java.util.List;
import java.util.function.Consumer;
import org.junit.Test;

public class SourceChangeDestinationTest {
  @Test
  public void keepFillsMissingLocalesAndRetainsActualDestinationMetadata() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    var destination = f.source(50L, "It’s ready");
    var french = f.target(destination, 20L, "Existing French");
    french.setUpdatePolicy(TranslationUpdatePolicy.PRESERVE);
    french.getTmTextUnitVariant().setStatus(Status.REVIEW_NEEDED);
    french.getTmTextUnitVariant().setIncludedInLocalizedFile(false);
    var german = f.target(f.donor, 21L, "Bereit");
    var bundle =
        f.withTranslations(f.bundle(), f.bundle().translations().getFirst(), translation(german));
    var preview = f.run(bundle, true);
    var applied =
        f.run(
            f.destinationPolicy(
                bundle, ExistingTranslationPolicy.KEEP_EXISTING, preview.destinationFingerprint()),
            false);
    assertThat(applied.translations())
        .extracting(TranslationResult::outcome)
        .containsExactly(TranslationOutcome.KEPT, TranslationOutcome.ADDED);
    var kept = applied.translations().getFirst();
    assertThat(kept.target()).isEqualTo("Existing French");
    assertThat(kept.status()).isEqualTo(Status.REVIEW_NEEDED);
    assertThat(kept.includedInLocalizedFile()).isFalse();
    assertThat(kept.updatePolicy()).isEqualTo(TranslationUpdatePolicy.PRESERVE);
    assertThat(kept.tmTextUnitVariantId()).isEqualTo(french.getTmTextUnitVariant().getId());
    assertThat(f.current(50L, 21L).getTmTextUnitVariant().getContent()).isEqualTo("Bereit");
    verify(f.integrity, never()).checkProspectiveTranslation(any(), any(), eq("fr"));
    verify(f.tm, never())
        .importTMTextUnitCurrentVariantWithResult(
            eq(50L), eq(20L), any(), any(), any(), anyBoolean(), any(), any());
  }

  @Test
  public void overwriteShowsBeforeAndAfterAndReplaysExactAppliedPayload() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    var destination = f.source(50L, "It’s ready");
    var original = f.target(destination, 20L, "Old destination");
    when(f.units.existsActiveMapping(50L)).thenReturn(true);
    var bundle =
        f.withTranslations(
            f.bundle(),
            f.policy(f.bundle().translations().getFirst(), TranslationStatusPolicy.NEEDS_REVIEW));
    bundle = f.destinationPolicy(bundle, ExistingTranslationPolicy.OVERWRITE, null);
    var preview = f.run(bundle, true);
    var changed = preview.translations().getFirst();
    assertThat(preview.destinationActive()).isTrue();
    assertThat(changed.outcome()).isEqualTo(TranslationOutcome.REPLACED);
    assertThat(changed.existingTarget()).isEqualTo("Old destination");
    assertThat(changed.existingStatus()).isEqualTo(Status.APPROVED);
    assertThat(changed.status()).isEqualTo(Status.REVIEW_NEEDED);
    assertThat(changed.tmTextUnitVariantId()).isNull();
    assertThat(original.getTmTextUnitVariant().getContent()).isEqualTo("Old destination");
    var applying =
        f.destinationPolicy(
            bundle, ExistingTranslationPolicy.OVERWRITE, preview.destinationFingerprint());
    var result = f.run(applying, false);
    assertThat(result.translations().getFirst().target()).isEqualTo("C'est prêt");
    assertThat(result.translations().getFirst().status()).isEqualTo(Status.REVIEW_NEEDED);
    assertThat(result.translations().getFirst().tmTextUnitVariantId()).isNotNull();
    clearInvocations(f.tm, f.integrity, f.revisions);
    var replay = f.run(applying, false);
    assertThat(replay.status()).isEqualTo(ItemStatus.REPLAYED);
    assertThat(replay.translations()).isEqualTo(result.translations());
    assertThat(replay.destinationFingerprint()).isEqualTo(preview.destinationFingerprint());
    assertThat(replay.destinationActive()).isTrue();
    verifyNoInteractions(f.tm, f.integrity, f.revisions);
    fails(
        409,
        () ->
            f.run(
                f.destinationPolicy(
                    applying,
                    ExistingTranslationPolicy.KEEP_EXISTING,
                    preview.destinationFingerprint()),
                false));
  }

  @Test
  public void overwriteRequiresPreviewAndHonorsProtection() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    var overwrite = f.destinationPolicy(f.bundle(), ExistingTranslationPolicy.OVERWRITE, null);
    fails(400, () -> f.run(overwrite, false));
    verifyNoInteractions(f.tm);
    for (var policy :
        List.of(TranslationUpdatePolicy.PRESERVE, TranslationUpdatePolicy.READ_ONLY)) {
      var protectedFixture = new SourceChangeTransactionServiceTest.Fixture();
      var destination = protectedFixture.source(50L, "It’s ready");
      protectedFixture.target(destination, 20L, "Protected destination").setUpdatePolicy(policy);
      var protectedBundle =
          protectedFixture.destinationPolicy(
              protectedFixture.bundle(), ExistingTranslationPolicy.OVERWRITE, null);
      fails(409, () -> protectedFixture.run(protectedBundle, true));
      verifyNoInteractions(protectedFixture.tm, protectedFixture.integrity);
    }
  }

  @Test
  public void overwriteIntegrityRejectsNewTargetWithoutChangingDonor() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    f.target(f.source(50L, "It’s ready"), 20L, "Old destination");
    doThrow(new IntegrityCheckException("Synthetic missing placeholder"))
        .when(f.integrity)
        .checkProspectiveTranslation(any(), any(), any());
    var bundle = f.destinationPolicy(f.bundle(), ExistingTranslationPolicy.OVERWRITE, null);
    var preview = f.run(bundle, true);
    var result =
        f.run(
            f.destinationPolicy(
                bundle, ExistingTranslationPolicy.OVERWRITE, preview.destinationFingerprint()),
            false);
    assertThat(result.translations().getFirst().status()).isEqualTo(Status.TRANSLATION_NEEDED);
    assertThat(result.translations().getFirst().includedInLocalizedFile()).isFalse();
    assertThat(result.translations().getFirst().integrityError())
        .isEqualTo("Synthetic missing placeholder");
    assertThat(f.current(100L, 20L).getTmTextUnitVariant().getStatus()).isEqualTo(Status.APPROVED);
    verify(f.comments)
        .addComment(
            any(com.box.l10n.mojito.entity.TMTextUnitVariant.class),
            any(),
            any(),
            eq("Synthetic missing placeholder"));
  }

  @Test
  public void destinationEditsPolicyAndRevisionDriftRejectBothChoices() {
    for (var policy : ExistingTranslationPolicy.values()) {
      for (Consumer<SourceChangeTransactionServiceTest.Fixture> mutate :
          List.<Consumer<SourceChangeTransactionServiceTest.Fixture>>of(
              f -> f.current(50L, 20L).getTmTextUnitVariant().setContent("Edited"),
              f -> f.current(50L, 20L).getTmTextUnitVariant().setComment("Edited comment"),
              f -> f.current(50L, 20L).getTmTextUnitVariant().setStatus(Status.REVIEW_NEEDED),
              f -> f.current(50L, 20L).getTmTextUnitVariant().setIncludedInLocalizedFile(false),
              f -> f.current(50L, 20L).setUpdatePolicy(TranslationUpdatePolicy.READ_ONLY),
              f -> f.current(50L, 20L).setTmTextUnitVariant(null),
              f -> when(f.revisions.currentRevision(50L, 20L)).thenReturn(1L),
              f -> when(f.units.existsActiveMapping(50L)).thenReturn(true))) {
        var f = new SourceChangeTransactionServiceTest.Fixture();
        f.target(f.source(50L, "It’s ready"), 20L, "Existing");
        var bundle = f.destinationPolicy(f.bundle(), policy, null);
        var preview = f.run(bundle, true);
        mutate.accept(f);
        fails(
            409,
            () ->
                f.run(
                    f.destinationPolicy(bundle, policy, preview.destinationFingerprint()), false));
        verifyNoInteractions(f.tm);
        assertThat(f.savedReceipts).isEmpty();
      }
    }
  }

  @Test
  public void destinationCreationAndMissingLocaleCreationInvalidatePreview() {
    for (boolean destinationAlreadyExists : new boolean[] {false, true}) {
      var f = new SourceChangeTransactionServiceTest.Fixture();
      if (destinationAlreadyExists) f.source(50L, "It’s ready");
      var preview = f.run(f.bundle(), true);
      var destination =
          destinationAlreadyExists ? f.storedUnits.get(50L) : f.source(50L, "It’s ready");
      f.target(destination, 20L, "Created after preview");
      fails(
          409,
          () ->
              f.run(
                  f.destinationPolicy(
                      f.bundle(),
                      ExistingTranslationPolicy.KEEP_EXISTING,
                      preview.destinationFingerprint()),
                  false));
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void skipDoesNotCheckOrFenceOrChangeExistingDestination() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    var existing = f.target(f.source(50L, "It’s ready"), 20L, "Untouched");
    var bundle =
        f.withTranslations(
            f.bundle(),
            f.decision(f.bundle().translations().getFirst(), Decision.SKIP, "C'est prêt"));
    var preview = f.run(bundle, true);
    existing.getTmTextUnitVariant().setContent("Concurrent edit to skipped target");
    var result =
        f.run(
            f.destinationPolicy(
                bundle, ExistingTranslationPolicy.KEEP_EXISTING, preview.destinationFingerprint()),
            false);
    assertThat(result.translations().getFirst().outcome()).isEqualTo(TranslationOutcome.SKIPPED);
    assertThat(result.translations().getFirst().target()).isNull();
    assertThat(result.translations().getFirst().existingTarget())
        .isEqualTo("Concurrent edit to skipped target");
    verifyNoInteractions(f.tm, f.integrity, f.revisions);
  }

  @Test
  public void emptyPreserveDestinationIsFilledWithoutDroppingPolicyButReadOnlyBlocks() {
    for (var policy :
        List.of(TranslationUpdatePolicy.PRESERVE, TranslationUpdatePolicy.READ_ONLY)) {
      for (var choice : ExistingTranslationPolicy.values()) {
        var f = new SourceChangeTransactionServiceTest.Fixture();
        var destination = f.target(f.source(50L, "It’s ready"), 20L, "deleted");
        destination.setTmTextUnitVariant(null);
        destination.setUpdatePolicy(policy);
        var bundle = f.destinationPolicy(f.bundle(), choice, null);
        if (policy == TranslationUpdatePolicy.READ_ONLY) {
          fails(409, () -> f.run(bundle, true));
          verifyNoInteractions(f.tm);
        } else {
          var preview = f.run(bundle, true);
          var result =
              f.run(f.destinationPolicy(bundle, choice, preview.destinationFingerprint()), false);
          assertThat(result.translations().getFirst().outcome())
              .isEqualTo(TranslationOutcome.ADDED);
          assertThat(f.current(50L, 20L).getUpdatePolicy()).isEqualTo(policy);
        }
      }
    }
  }

  @Test
  public void policyBlockingDuringWriteCannotBeSilentlyRemoved() {
    var f = new SourceChangeTransactionServiceTest.Fixture();
    var destination = f.target(f.source(50L, "It’s ready"), 20L, "C'est prêt");
    var bundle = f.destinationPolicy(f.bundle(), ExistingTranslationPolicy.OVERWRITE, null);
    var preview = f.run(bundle, true);
    when(f.tm.importTMTextUnitCurrentVariantWithResult(
            anyLong(), anyLong(), any(), any(), any(), anyBoolean(), any(), any()))
        .thenAnswer(
            call -> {
              destination.setUpdatePolicy(TranslationUpdatePolicy.PRESERVE);
              var result = new AddTMTextUnitCurrentVariantResult(false, destination);
              result.setSkippedByUpdatePolicy(true);
              return result;
            });
    fails(
        409,
        () ->
            f.run(
                f.destinationPolicy(
                    bundle, ExistingTranslationPolicy.OVERWRITE, preview.destinationFingerprint()),
                false));
    assertThat(destination.getUpdatePolicy()).isEqualTo(TranslationUpdatePolicy.PRESERVE);
    assertThat(f.savedReceipts).isEmpty();
  }

  private static Translation translation(TMTextUnitCurrentVariant current) {
    var variant = current.getTmTextUnitVariant();
    return new Translation(
        current.getLocale().getId(),
        current.getLocale().getBcp47Tag(),
        current.getId(),
        variant.getId(),
        variant.getContent(),
        variant.getComment(),
        variant.getStatus(),
        variant.isIncludedInLocalizedFile(),
        current.getUpdatePolicy(),
        variant.getContent(),
        Decision.REUSE);
  }
}
