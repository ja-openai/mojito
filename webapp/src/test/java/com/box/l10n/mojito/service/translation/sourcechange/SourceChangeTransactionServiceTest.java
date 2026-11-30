package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.SourceChangeReceipt;
import com.box.l10n.mojito.entity.TM;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.okapi.TextUnitUtils;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.tm.*;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeTransactionServiceTest {
  private ThreadBoundTransactionAdvice advice;

  @Before
  public void transactions() {
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    advice = new ThreadBoundTransactionAdvice(manager);
  }

  @After
  public void close() {
    advice.close();
  }

  @Test
  public void previewUsesReplacementSourceWithoutWritesOrLocks() {
    var f = new Fixture();
    SourceResult result = f.run(f.bundle(), true);
    assertThat(result.status()).isEqualTo(ItemStatus.PREVIEWED);
    assertThat(result.newTmTextUnitId()).isNull();
    assertThat(result.translations().getFirst().status())
        .isEqualTo(TMTextUnitVariant.Status.APPROVED);
    verify(f.integrity)
        .checkProspectiveTranslation(
            argThat(unit -> unit.getContent().equals("It’s ready")), eq("C'est prêt"), eq("fr"));
    verifyNoInteractions(f.tm, f.entities, f.revisions, f.metadata);
    verify(f.receipts, never()).saveAndFlush(any());
  }

  @Test
  public void applyKeepsDonorImmutableAndCommitsSuccessfulReceiptWithPreparedTargets() {
    var f = new Fixture();
    SourceBundle bundle = f.bundle();
    SourceResult result = f.run(bundle, false);
    assertThat(result.status()).isEqualTo(ItemStatus.APPLIED);
    assertThat(result.newTmTextUnitId()).isEqualTo(1000L);
    assertThat(f.donor.getContent()).isEqualTo("It's ready");
    assertThat(f.current(100L, 20L).getTmTextUnitVariant().getContent()).isEqualTo("C'est prêt");
    assertThat(f.current(1000L, 20L).getTmTextUnitVariant().getStatus())
        .isEqualTo(TMTextUnitVariant.Status.APPROVED);
    assertThat(f.current(1000L, 20L).getTmTextUnitVariant().isIncludedInLocalizedFile()).isTrue();
    assertThat(f.savedReceipts).hasSize(1);
    verify(f.tm)
        .addTMTextUnit(
            any(),
            any(),
            eq("garden.ready"),
            eq("It’s ready"),
            isNull(),
            eq(f.operator),
            isNull(),
            isNull(),
            isNull());
    verify(f.tm)
        .importTMTextUnitCurrentVariantWithResult(
            eq(1000L),
            eq(20L),
            eq("C'est prêt"),
            eq("Reviewed"),
            eq(TMTextUnitVariant.Status.APPROVED),
            eq(true),
            isNull(),
            eq(f.operator));
    verifyNoMoreInteractions(f.tm);
    var order = inOrder(f.entities, f.receipts);
    order.verify(f.entities).flush();
    verify(f.entities, never()).clear();
    order.verify(f.receipts).saveAndFlush(any());
  }

  @Test
  public void
      virtualSourcePreparationRetainsActiveExtractionAndDonorWhileCreatingReusableTargets() {
    var f = new Fixture();
    f.asset.setVirtual(true);
    var extraction = new AssetExtraction();
    extraction.setId(40L);
    var updated = ZonedDateTime.parse("2025-01-01T00:00:00Z");
    extraction.setLastModifiedDate(updated);
    f.asset.setLastSuccessfulAssetExtraction(extraction);
    var bundle = f.bundle();

    assertThat(f.run(bundle, true).status()).isEqualTo(ItemStatus.PREVIEWED);
    verifyNoInteractions(f.tm, f.entities);
    assertThat(f.savedReceipts).isEmpty();

    var result = f.run(bundle, false);

    assertThat(result.status()).isEqualTo(ItemStatus.APPLIED);
    assertThat(result.newTmTextUnitId()).isEqualTo(1000L);
    assertThat(f.storedUnits.keySet()).containsExactlyInAnyOrder(100L, 1000L);
    assertThat(f.storedUnits.get(1000L).getName()).isEqualTo(f.donor.getName());
    assertThat(f.storedUnits.get(1000L).getContent()).isEqualTo("It’s ready");
    assertThat(f.donor.getContent()).isEqualTo("It's ready");
    assertThat(f.asset.getLastSuccessfulAssetExtraction()).isSameAs(extraction);
    assertThat(extraction.getLastModifiedDate()).isEqualTo(updated);
    var prepared = f.current(1000L, 20L).getTmTextUnitVariant();
    assertThat(prepared.getContent()).isEqualTo("C'est prêt");
    assertThat(prepared.getStatus()).isEqualTo(TMTextUnitVariant.Status.APPROVED);
    assertThat(prepared.isIncludedInLocalizedFile()).isTrue();
    assertThat(f.current(100L, 20L).getTmTextUnitVariant().getContent()).isEqualTo("C'est prêt");
    assertThat(f.savedReceipts).hasSize(1);
    clearInvocations(f.tm, f.entities);
    assertThat(f.run(bundle, false).status()).isEqualTo(ItemStatus.REPLAYED);
    verifyNoInteractions(f.tm, f.entities);
  }

  @Test
  public void exactReplaySurvivesDonorChangesAndChangedPayloadConflicts() {
    var f = new Fixture();
    SourceBundle bundle = f.bundle();
    f.run(bundle, false);
    clearInvocations(f.tm, f.entities);
    f.current(100L, 20L).setUpdatePolicy(TranslationUpdatePolicy.READ_ONLY);
    assertThat(f.run(bundle, false).status()).isEqualTo(ItemStatus.REPLAYED);
    verifyNoInteractions(f.tm, f.entities);
    SourceBundle changed = f.withSource(bundle, "It's different");
    fails(409, () -> f.run(changed, false));
  }

  @Test
  public void donorVersionAndMutableMetadataDriftAlwaysConflictBeforeWrites() {
    for (Consumer<TMTextUnitCurrentVariant> change :
        List.<Consumer<TMTextUnitCurrentVariant>>of(
            row -> row.setId(999L),
            row -> row.getTmTextUnitVariant().setId(999L),
            row -> row.getTmTextUnitVariant().setContent("Changed"),
            row -> row.getTmTextUnitVariant().setComment("Changed"),
            row -> row.getTmTextUnitVariant().setStatus(TMTextUnitVariant.Status.REVIEW_NEEDED),
            row -> row.getTmTextUnitVariant().setIncludedInLocalizedFile(false),
            row -> row.setUpdatePolicy(TranslationUpdatePolicy.PRESERVE),
            row -> row.setTmTextUnitVariant(null))) {
      var f = new Fixture();
      SourceBundle bundle = f.bundle();
      change.accept(f.current(100L, 20L));
      fails(409, () -> f.run(bundle, false));
      verifyNoInteractions(f.tm);
      assertThat(f.savedReceipts).isEmpty();
    }
  }

  @Test
  public void protectedDonorRequiresSkipAndSkippedEditsAreRejected() {
    var f = new Fixture();
    f.current(100L, 20L).setUpdatePolicy(TranslationUpdatePolicy.READ_ONLY);
    SourceBundle bundle = f.bundle();
    fails(409, () -> f.run(bundle, false));
    var skipped = f.decision(bundle.translations().getFirst(), Decision.SKIP, "C'est prêt");
    SourceResult result = f.run(f.withTranslations(bundle, skipped), false);
    assertThat(result.translations().getFirst().action()).isEqualTo(Decision.SKIP);
    assertThat(f.current(result.newTmTextUnitId(), 20L)).isNull();
    var other = new Fixture();
    var edited =
        other.decision(other.bundle().translations().getFirst(), Decision.SKIP, "Uncommitted edit");
    fails(400, () -> other.run(other.withTranslations(other.bundle(), edited), false));
  }

  @Test
  public void replacementIsAlwaysReviewNeededAndMissingTargetsRemainMissing() {
    var f = new Fixture();
    SourceBundle bundle = f.bundle();
    var replace = f.decision(bundle.translations().getFirst(), Decision.REPLACE, "C'est terminé");
    var missing =
        new Translation(
            21L,
            "de",
            null,
            null,
            null,
            null,
            null,
            false,
            TranslationUpdatePolicy.NORMAL,
            null,
            Decision.SKIP);
    SourceResult result =
        f.run(
            f.withSource(f.withTranslations(bundle, replace, missing), "The work is finished"),
            false);
    var saved = f.current(result.newTmTextUnitId(), 20L).getTmTextUnitVariant();
    assertThat(saved.getStatus()).isEqualTo(TMTextUnitVariant.Status.REVIEW_NEEDED);
    assertThat(saved.isIncludedInLocalizedFile()).isFalse();
    assertThat(f.current(result.newTmTextUnitId(), 21L)).isNull();
  }

  @Test
  public void lateInvalidLocaleCannotCreateEarlierValidTargetOrSource() {
    var f = new Fixture();
    var missing =
        new Translation(
            21L,
            "de",
            null,
            null,
            null,
            null,
            null,
            false,
            TranslationUpdatePolicy.NORMAL,
            null,
            Decision.REPLACE);
    fails(
        400,
        () ->
            f.run(
                f.withTranslations(f.bundle(), f.bundle().translations().getFirst(), missing),
                false));
    verifyNoInteractions(f.tm);
    assertThat(f.savedReceipts).isEmpty();
  }

  @Test
  public void destinationIsCreateOnlyOrAnExactNoopWithIndependentRevisionGuards() {
    var f = new Fixture();
    var destination = f.source(50L, "It’s ready");
    f.target(destination, 20L, "Another translation");
    fails(409, () -> f.run(f.bundle(), false));
    verifyNoInteractions(f.tm);
    verify(f.metadata).watch(destination);
    verify(f.metadata).watch(f.donor);
    verify(f.revisions).watch(100L, 20L);
    verify(f.revisions).watch(50L, 20L);
    f.current(50L, 20L).getTmTextUnitVariant().setContent("C'est prêt");
    SourceResult noop = f.run(f.bundle(), false);
    assertThat(noop.newTmTextUnitId()).isEqualTo(50L);
    verifyNoInteractions(f.tm);
  }

  @Test
  public void currentDeletionIsDifferentFromNeverTranslatedAndCannotBeReplaced() {
    var f = new Fixture();
    var current = f.target(f.donor, 21L, "alt");
    current.setTmTextUnitVariant(null);
    var deletion =
        new Translation(
            21L,
            "de",
            current.getId(),
            null,
            null,
            null,
            null,
            false,
            TranslationUpdatePolicy.NORMAL,
            "neu",
            Decision.REPLACE);
    fails(409, () -> f.run(f.withTranslations(f.bundle(), deletion), false));
    var absent = new Fixture();
    var newTranslation =
        new Translation(
            21L,
            "de",
            null,
            null,
            null,
            null,
            null,
            false,
            TranslationUpdatePolicy.NORMAL,
            "neu",
            Decision.REPLACE);
    SourceResult result =
        absent.run(absent.withTranslations(absent.bundle(), newTranslation), false);
    assertThat(absent.current(result.newTmTextUnitId(), 21L).getTmTextUnitVariant().getContent())
        .isEqualTo("neu");
  }

  @Test
  public void explicitReuseAllowsSourceEditsWithoutInferringEquivalence() {
    for (String source :
        List.of(
            "It's ready\nfor collection",
            "It's ready for %1$@ and %2$@",
            "It's ready. [Details](%@)",
            "It's ready: collect your order",
            "Select 'Ready'",
            "The gardeners' tools are ready")) {
      var f = new Fixture(source);
      var bundle = f.withSource(f.bundle(), source.replace('\'', '\u2019'));
      assertThat(f.run(bundle, true).status()).isEqualTo(ItemStatus.PREVIEWED);
      verifyNoInteractions(f.tm);

      var result = f.run(bundle, false);
      assertThat(result.status()).isEqualTo(ItemStatus.APPLIED);
      assertThat(f.donor.getContent()).isEqualTo(source);
      var prepared = f.current(result.newTmTextUnitId(), 20L).getTmTextUnitVariant();
      assertThat(prepared.getContent()).isEqualTo("C'est prêt");
      assertThat(prepared.getStatus()).isEqualTo(TMTextUnitVariant.Status.APPROVED);
      assertThat(prepared.isIncludedInLocalizedFile()).isTrue();
    }
    var f = new Fixture();
    assertThat(f.run(f.withSource(f.bundle(), "It is not ready yet"), false).status())
        .isEqualTo(ItemStatus.APPLIED);
    assertThat(f.current(1000L, 20L).getTmTextUnitVariant().getContent()).isEqualTo("C'est prêt");
  }

  @Test
  public void reuseStillRequiresUnchangedTarget() {
    var f = new Fixture();
    var edited = f.decision(f.bundle().translations().getFirst(), Decision.REUSE, "Edited target");
    fails(400, () -> f.run(f.withTranslations(f.bundle(), edited), false));
    verifyNoInteractions(f.tm);
  }

  @Test
  public void unchangedSourceIsInvalidAndReadbackFailureCannotRecordSuccess() {
    var f = new Fixture();
    fails(400, () -> f.run(f.withSource(f.bundle(), "It's ready"), false));
    verifyNoInteractions(f.tm);
    doAnswer(
            call -> {
              f.storedCurrents.remove("1000:20");
              return null;
            })
        .when(f.entities)
        .flush();
    fails(409, () -> f.run(f.bundle(), false));
    assertThat(f.savedReceipts).isEmpty();
  }

  static void fails(int code, org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
    assertThatThrownBy(operation)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            failure -> assertThat(failure.getStatusCode().value()).isEqualTo(code));
  }

  static class Fixture {
    final TMTextUnitRepository units = mock(TMTextUnitRepository.class);
    final TMTextUnitCurrentVariantRepository currents =
        mock(TMTextUnitCurrentVariantRepository.class);
    final RepositoryLocaleRepository locales = mock(RepositoryLocaleRepository.class);
    final TMService tm = mock(TMService.class);
    final TMTextUnitIntegrityCheckService integrity = mock(TMTextUnitIntegrityCheckService.class);
    final EntityManager entities = mock(EntityManager.class);
    final SourceChangeReceiptRepository receipts = mock(SourceChangeReceiptRepository.class);
    final TMTextUnitRevisionService revisions = mock(TMTextUnitRevisionService.class);
    final SourceChangeMetadataGuard metadata = mock(SourceChangeMetadataGuard.class);
    final SourceChangeJson json = new SourceChangeJson(new ObjectMapper());
    final TextUnitUtils utils = new TextUnitUtils();
    final Asset asset = new Asset();
    final Repository repository = new Repository();
    final TM memory = new TM();
    final User operator = new User();
    final Map<Long, TMTextUnit> storedUnits = new HashMap<>();
    final Map<String, TMTextUnitCurrentVariant> storedCurrents = new HashMap<>();
    final Map<String, SourceChangeReceipt> savedReceipts = new HashMap<>();
    final Map<Long, RepositoryLocale> configured = new HashMap<>();
    final TMTextUnit donor;
    final SourceChangeTransactionService service;
    long nextVariant = 3000;

    Fixture() {
      this("It's ready");
    }

    Fixture(String source) {
      when(revisions.watch(anyLong(), anyLong())).thenReturn(true);
      memory.setId(4L);
      repository.setId(1L);
      repository.setName("example-project");
      repository.setDeleted(false);
      repository.setTm(memory);
      repository.setSourceLocale(locale(3L, "en"));
      asset.setId(2L);
      asset.setPath("messages.json");
      asset.setDeleted(false);
      asset.setVirtual(false);
      asset.setRepository(repository);
      operator.setId(7L);
      operator.setEnabled(true);
      for (Locale locale :
          List.of(repository.getSourceLocale(), locale(20L, "fr"), locale(21L, "de"))) {
        var configuredLocale = new RepositoryLocale();
        configuredLocale.setLocale(locale);
        configuredLocale.setRepository(repository);
        configured.put(locale.getId(), configuredLocale);
      }
      donor = source(100L, source);
      target(donor, 20L, "C'est prêt");
      when(units.findById(anyLong()))
          .thenAnswer(call -> Optional.ofNullable(storedUnits.get(call.getArgument(0))));
      when(units.findByMd5AndTmIdAndAssetId(anyString(), anyLong(), anyLong()))
          .thenAnswer(
              call ->
                  storedUnits.values().stream()
                      .filter(unit -> unit.getMd5().equals(call.getArgument(0)))
                      .findFirst()
                      .orElse(null));
      when(locales.findByRepositoryIdAndLocaleId(eq(1L), anyLong()))
          .thenAnswer(call -> configured.get(call.getArgument(1)));
      when(currents.findByLocale_IdAndTmTextUnit_Id(anyLong(), anyLong()))
          .thenAnswer(call -> current(call.getArgument(1), call.getArgument(0)));
      when(receipts.findByImportIdAndItemId(anyString(), anyString()))
          .thenAnswer(call -> Optional.ofNullable(savedReceipts.get(call.getArgument(1))));
      when(receipts.saveAndFlush(any()))
          .thenAnswer(
              call -> {
                SourceChangeReceipt receipt = call.getArgument(0);
                savedReceipts.put(receipt.getItemId(), receipt);
                return receipt;
              });
      when(tm.addTMTextUnit(
              any(), any(), anyString(), anyString(), any(), any(), any(), any(), any()))
          .thenAnswer(call -> source(1000L, call.getArgument(3)));
      when(tm.importTMTextUnitCurrentVariantWithResult(
              anyLong(), anyLong(), anyString(), any(), any(), anyBoolean(), any(), any()))
          .thenAnswer(
              call -> {
                var current =
                    target(
                        storedUnits.get(call.<Long>getArgument(0)),
                        call.getArgument(1),
                        call.getArgument(2));
                current.getTmTextUnitVariant().setComment(call.getArgument(3));
                current.getTmTextUnitVariant().setStatus(call.getArgument(4));
                current.getTmTextUnitVariant().setIncludedInLocalizedFile(call.getArgument(5));
                return new AddTMTextUnitCurrentVariantResult(true, current);
              });
      service =
          new SourceChangeTransactionService(
              units, currents, locales, tm, integrity, utils, entities, receipts, json, revisions,
              metadata);
    }

    SourceResult run(SourceBundle bundle, boolean dryRun) {
      return service.save("b049b602-a044-4a20-9b1c-b581d1e3ea64", bundle, operator, dryRun);
    }

    TMTextUnit source(Long id, String content) {
      var unit = new TMTextUnit();
      unit.setId(id);
      unit.setAsset(asset);
      unit.setTm(memory);
      unit.setName("garden.ready");
      unit.setContent(content);
      unit.setMd5(utils.computeTextUnitMD5(unit.getName(), content, null));
      storedUnits.put(id, unit);
      return unit;
    }

    TMTextUnitCurrentVariant target(TMTextUnit unit, Long localeId, String content) {
      var variant = new TMTextUnitVariant();
      variant.setId(nextVariant++);
      variant.setContent(content);
      variant.setComment("Reviewed");
      variant.setStatus(TMTextUnitVariant.Status.APPROVED);
      variant.setIncludedInLocalizedFile(true);
      var current = new TMTextUnitCurrentVariant();
      current.setId(nextVariant++);
      current.setTmTextUnit(unit);
      current.setLocale(configured.get(localeId).getLocale());
      current.setTmTextUnitVariant(variant);
      storedCurrents.put(unit.getId() + ":" + localeId, current);
      return current;
    }

    TMTextUnitCurrentVariant current(Long sourceId, Long localeId) {
      return storedCurrents.get(sourceId + ":" + localeId);
    }

    SourceBundle bundle() {
      var current = current(100L, 20L);
      var variant = current.getTmTextUnitVariant();
      var translation =
          new Translation(
              20L,
              "fr",
              current.getId(),
              variant.getId(),
              variant.getContent(),
              variant.getComment(),
              variant.getStatus(),
              variant.isIncludedInLocalizedFile(),
              current.getUpdatePolicy(),
              variant.getContent(),
              Decision.REUSE);
      return new SourceBundle(
          "source:100",
          100L,
          2L,
          "messages.json",
          "example-project",
          "garden.ready",
          donor.getContent(),
          null,
          null,
          null,
          "It’s ready",
          List.of(translation));
    }

    SourceBundle withSource(SourceBundle original, String newSource) {
      return new SourceBundle(
          original.itemId(),
          original.tmTextUnitId(),
          original.assetId(),
          original.assetPath(),
          original.repositoryName(),
          original.name(),
          original.source(),
          original.comment(),
          original.pluralForm(),
          original.pluralFormOther(),
          newSource,
          original.translations());
    }

    SourceBundle withTranslations(SourceBundle original, Translation... translations) {
      return new SourceBundle(
          original.itemId(),
          original.tmTextUnitId(),
          original.assetId(),
          original.assetPath(),
          original.repositoryName(),
          original.name(),
          original.source(),
          original.comment(),
          original.pluralForm(),
          original.pluralFormOther(),
          original.newSource(),
          List.of(translations));
    }

    Translation decision(Translation original, Decision decision, String newTarget) {
      return new Translation(
          original.localeId(),
          original.locale(),
          original.tmTextUnitCurrentVariantId(),
          original.tmTextUnitVariantId(),
          original.target(),
          original.targetComment(),
          original.status(),
          original.includedInLocalizedFile(),
          original.updatePolicy(),
          newTarget,
          decision);
    }

    static Locale locale(Long id, String tag) {
      var locale = new Locale();
      locale.setId(id);
      locale.setBcp47Tag(tag);
      return locale;
    }
  }
}
