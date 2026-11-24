package com.box.l10n.mojito.service.translation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.PluralForm;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.TM;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.okapi.TextUnitUtils;
import com.box.l10n.mojito.service.asset.AssetRepository;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.pluralform.PluralFormService;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.tm.AddTMTextUnitCurrentVariantResult;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitIntegrityCheckService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.test.ThreadBoundTransactionAdvice;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

public class TextUnitUpsertTransactionServiceTest {
  private ThreadBoundTransactionAdvice transactionAdvice;

  @Before
  public void setupTransactions() {
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
    transactionAdvice = new ThreadBoundTransactionAdvice(manager);
  }

  @After
  public void restoreTransactions() {
    transactionAdvice.close();
  }

  @Test
  public void previewChecksTheProspectiveSourceAndResolvedLocaleWithoutWritesOrLocks() {
    var f = new Fixture();
    var row = row();
    row.setLocaleId(null);
    row.setTargetLocale("fr");

    var result = f.run(true, row);

    var proposed = ArgumentCaptor.forClass(TMTextUnit.class);
    verify(f.integrity)
        .checkProspectiveTranslation(proposed.capture(), eq(row.getTarget()), eq("fr"));
    assertThat(proposed.getValue().getId()).isNull();
    assertThat(proposed.getValue().getContent()).isEqualTo(row.getSource());
    assertThat(proposed.getValue().getAsset()).isSameAs(f.asset);
    assertThat(result.dryRun()).isTrue();
    assertThat(result.textUnits().get(0).tmTextUnitId()).isNull();
    assertThat(result.textUnits().get(0).sourceAction()).isEqualTo("CREATED");
    assertThat(result.textUnits().get(0).translationAction()).isEqualTo("CREATED");
    assertThat(result.textUnits().get(0).localeId()).isEqualTo(20L);
    verifyNoInteractions(f.tm, f.entities);
  }

  @Test
  public void twoLocalesCreateOneSourceAndRetainExplicitStatusAndInclusion() {
    var f = new Fixture();
    var french = row();
    var german = row();
    german.setLocaleId(21L);
    german.setTarget("Willkommen im Garten");
    german.setStatus(TMTextUnitVariant.Status.APPROVED);
    german.setIncludedInLocalizedFile(true);
    german.setTargetComment("Reviewed terminology");

    var result = f.run(false, french, german);

    assertThat(result.textUnits()).hasSize(2);
    assertThat(result.textUnits().get(0).tmTextUnitId())
        .isEqualTo(result.textUnits().get(1).tmTextUnitId());
    verify(f.tm, times(1))
        .addTMTextUnit(
            any(), any(), anyString(), anyString(), any(), eq(f.operator), isNull(), any(), any());
    var id = result.textUnits().get(0).tmTextUnitId();
    var first = f.current(id, 20L).getTmTextUnitVariant();
    assertThat(first.getStatus()).isEqualTo(TMTextUnitVariant.Status.REVIEW_NEEDED);
    assertThat(first.isIncludedInLocalizedFile()).isFalse();
    var second = f.current(id, 21L).getTmTextUnitVariant();
    assertThat(second.getStatus()).isEqualTo(TMTextUnitVariant.Status.APPROVED);
    assertThat(second.isIncludedInLocalizedFile()).isTrue();
    assertThat(second.getComment()).isEqualTo("Reviewed terminology");
    assertThat(f.storedUnits.get(id).getContent()).isEqualTo(french.getSource());
    verify(f.entities).flush();
    verify(f.entities).clear();
  }

  @Test
  public void sourceOnlyWithoutLocaleCreatesNoTargetAndEmptyTargetIsAnExplicitTranslation() {
    var f = new Fixture();
    var sourceOnly = row();
    sourceOnly.setTarget(null);
    sourceOnly.setLocaleId(null);
    var result = f.run(false, sourceOnly);
    assertThat(result.textUnits().get(0).translationAction()).isEqualTo("NONE");
    assertThat(result.textUnits().get(0).localeId()).isNull();
    assertThat(f.storedCurrents).isEmpty();
    verifyNoInteractions(f.integrity);

    var empty = row();
    empty.setTarget("");
    var translated = f.run(false, empty).textUnits().get(0);
    assertThat(translated.sourceAction()).isEqualTo("EXISTING");
    assertThat(f.current(translated.tmTextUnitId(), 20L).getTmTextUnitVariant().getContent())
        .isEmpty();
    verify(f.integrity).checkProspectiveTranslation(any(), eq(""), eq("fr"));
  }

  @Test
  public void changedRawIdentityCannotReuseTheSuppliedSourceId() {
    List<Consumer<TextUnitDTO>> changes =
        List.of(
            r -> r.setName("garden.title"),
            r -> r.setSource("Welcome to the garden "),
            r -> r.setComment(""),
            r -> r.setPluralForm("one"),
            r -> r.setPluralFormOther("garden.other"));
    for (var change : changes) {
      var f = new Fixture();
      f.source(row(), 100L);
      var changed = row();
      changed.setTmTextUnitId(100L);
      change.accept(changed);
      fails(409, () -> f.run(false, changed));
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void hashLookupMustAlsoMatchRawFieldsIncludingUnframedHashCollisions() {
    var f = new Fixture();
    var original = row();
    original.setName("ab");
    original.setSource("c");
    f.source(original, 100L);
    var changed = row();
    changed.setName("a");
    changed.setSource("bc");
    assertThat(f.hash(original)).isEqualTo(f.hash(changed));

    fails(409, () -> f.run(false, changed));
    verifyNoInteractions(f.tm);
  }

  @Test
  public void sameBatchHashCollisionCannotMergeTwoDistinctSourceIdentities() {
    var f = new Fixture();
    var first = row();
    first.setName("ab");
    first.setSource("c");
    var second = row();
    second.setName("a");
    second.setSource("bc");
    second.setLocaleId(21L);

    fails(409, () -> f.run(false, first, second));
    verifyNoInteractions(f.tm);
  }

  @Test
  public void unknownPluralAndWrongAssetOrRepositoryAliasesAreRejected() {
    List<Consumer<TextUnitDTO>> changes =
        List.of(
            r -> r.setPluralForm("unknown"),
            r -> r.setAssetPath("other.json"),
            r -> r.setRepositoryName("other-project"));
    for (int i = 0; i < changes.size(); i++) {
      var f = new Fixture();
      var row = row();
      changes.get(i).accept(row);
      fails(i == 0 ? 400 : 409, () -> f.run(false, row));
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void rejectsUnconfiguredMismatchedAndSourceLocales() {
    List<Consumer<TextUnitDTO>> changes =
        List.of(
            r -> r.setLocaleId(999L),
            r -> r.setTargetLocale("de"),
            r -> r.setLocaleId(3L),
            r -> {
              r.setLocaleId(null);
              r.setTargetLocale("unknown");
            });
    for (var change : changes) {
      var f = new Fixture();
      var row = row();
      change.accept(row);
      fails(400, () -> f.run(false, row));
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void immutableSourceCannotBeBorrowedFromAnotherAssetOrTm() {
    for (boolean otherAsset : List.of(true, false)) {
      var f = new Fixture();
      var row = row();
      var source = f.source(row, 100L);
      row.setTmTextUnitId(100L);
      if (otherAsset) {
        var asset = new Asset();
        asset.setId(99L);
        asset.setRepository(f.repository);
        source.setAsset(asset);
      } else {
        var tm = new TM();
        tm.setId(99L);
        source.setTm(tm);
      }
      fails(409, () -> f.run(false, row));
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void matchingCurrentIdsAllowAnUpdateAndPreserveTheCurrentRow() {
    var f = new Fixture();
    var row = row();
    var source = f.source(row, 100L);
    var current = f.target(source, 20L, "Ancien texte");
    row.setTmTextUnitId(source.getId());
    row.setTmTextUnitCurrentVariantId(current.getId());
    row.setTmTextUnitVariantId(current.getTmTextUnitVariant().getId());
    var oldVariantId = row.getTmTextUnitVariantId();

    var result = f.run(false, row).textUnits().get(0);

    assertThat(result.sourceAction()).isEqualTo("EXISTING");
    assertThat(result.translationAction()).isEqualTo("UPDATED");
    assertThat(result.tmTextUnitCurrentVariantId()).isEqualTo(current.getId());
    assertThat(result.tmTextUnitVariantId()).isNotEqualTo(oldVariantId);
    assertThat(current.getTmTextUnitVariant().getContent()).isEqualTo(row.getTarget());
    verify(f.entities).refresh(source, LockModeType.PESSIMISTIC_WRITE);
    verify(f.entities).refresh(current, LockModeType.PESSIMISTIC_WRITE);
  }

  @Test
  public void missingStaleOrWrongCurrentGuardsNeverOverwriteAnExistingTranslation() {
    for (int guard = 0; guard < 3; guard++) {
      var f = new Fixture();
      var row = row();
      var source = f.source(row, 100L);
      var current = f.target(source, 20L, "Ancien texte");
      row.setTmTextUnitId(source.getId());
      if (guard == 1) row.setTmTextUnitVariantId(999L);
      if (guard == 2) {
        row.setTmTextUnitVariantId(current.getTmTextUnitVariant().getId());
        row.setTmTextUnitCurrentVariantId(999L);
      }
      fails(409, () -> f.run(false, row));
      assertThat(current.getTmTextUnitVariant().getContent()).isEqualTo("Ancien texte");
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void aGuardForAMissingTranslationCannotCreateAReplacement() {
    var f = new Fixture();
    var row = row();
    f.source(row, 100L);
    row.setTmTextUnitId(100L);
    row.setTmTextUnitVariantId(999L);
    fails(409, () -> f.run(false, row));
    verifyNoInteractions(f.tm);
  }

  @Test
  public void exactRetryIsANoOpEvenWithTheOldVariantGuardAndReadOnlyPolicy() {
    var f = new Fixture();
    var row = row();
    var source = f.source(row, 100L);
    var current = f.target(source, 20L, row.getTarget());
    current.setUpdatePolicy(TranslationUpdatePolicy.READ_ONLY);
    row.setTmTextUnitId(source.getId());
    row.setTmTextUnitVariantId(99L);
    row.setTmTextUnitCurrentVariantId(current.getId());

    var result = f.run(false, row).textUnits().get(0);

    assertThat(result.translationAction()).isEqualTo("UNCHANGED");
    assertThat(result.tmTextUnitVariantId()).isEqualTo(current.getTmTextUnitVariant().getId());
    verifyNoInteractions(f.tm);
  }

  @Test
  public void omittedGuardAllowsOnlyTheExactDesiredStateIncludingMetadata() {
    List<Consumer<TextUnitDTO>> changes =
        List.of(
            r -> r.setTargetComment("New comment"),
            r -> r.setStatus(TMTextUnitVariant.Status.APPROVED),
            r -> r.setIncludedInLocalizedFile(true));
    for (var change : changes) {
      var f = new Fixture();
      var row = row();
      f.target(f.source(row, 100L), 20L, row.getTarget());
      change.accept(row);
      fails(409, () -> f.run(false, row));
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void tombstonesAndNonNormalPoliciesAreNeverOverwritten() {
    for (var policy : TranslationUpdatePolicy.values()) {
      var f = new Fixture();
      var row = row();
      var current = f.target(f.source(row, 100L), 20L, "Ancien texte");
      row.setTmTextUnitId(100L);
      row.setTmTextUnitVariantId(current.getTmTextUnitVariant().getId());
      current.setUpdatePolicy(policy);
      if (policy == TranslationUpdatePolicy.NORMAL) current.setTmTextUnitVariant(null);
      fails(409, () -> f.run(false, row));
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void duplicateSourceAndLocaleIsRejectedEvenWhenOneRowUsesItsTag() {
    var f = new Fixture();
    var first = row();
    var second = row();
    second.setLocaleId(null);
    second.setTargetLocale("fr");
    fails(400, () -> f.run(false, first, second));
    verifyNoInteractions(f.tm);
  }

  @Test
  public void everyCandidateIsValidatedBeforeAnySourceOrTranslationWrite() {
    var f = new Fixture();
    var first = row();
    var second = row();
    second.setName("garden.footer");
    second.setTarget("Invalid candidate");
    doThrow(new IntegrityCheckException("checker details"))
        .when(f.integrity)
        .checkProspectiveTranslation(any(), eq(second.getTarget()), eq("fr"));

    fails(422, () -> f.run(false, first, second));

    verify(f.integrity).checkProspectiveTranslation(any(), eq(first.getTarget()), eq("fr"));
    verifyNoInteractions(f.tm);
    assertThat(f.storedUnits).isEmpty();
  }

  @Test
  public void refreshedAssetAndRepositoryMetadataAreValidatedBeforeWrites() {
    for (boolean changedTm : List.of(false, true)) {
      var f = new Fixture();
      if (changedTm) {
        doAnswer(
                invocation -> {
                  var replacement = new TM();
                  replacement.setId(99L);
                  f.repository.setTm(replacement);
                  return null;
                })
            .when(f.entities)
            .refresh(f.repository, LockModeType.PESSIMISTIC_READ);
      } else {
        doAnswer(
                invocation -> {
                  f.asset.setDeleted(true);
                  return null;
                })
            .when(f.entities)
            .refresh(f.asset, LockModeType.PESSIMISTIC_READ);
      }
      fails(409, () -> f.run(false, row()));
      verifyNoInteractions(f.tm);
    }
  }

  @Test
  public void existingSourceAndCurrentLocksUseIdOrderRegardlessOfInputOrder() {
    var f = new Fixture();
    var higher = row();
    higher.setName("garden.footer");
    var higherSource = f.source(higher, 101L);
    var lower = row();
    var lowerSource = f.source(lower, 100L);

    var result = f.run(false, higher, lower);

    var locks = inOrder(f.entities, f.currents);
    locks.verify(f.entities).refresh(lowerSource, LockModeType.PESSIMISTIC_WRITE);
    locks.verify(f.entities).refresh(higherSource, LockModeType.PESSIMISTIC_WRITE);
    locks.verify(f.entities).refresh(f.asset, LockModeType.PESSIMISTIC_READ);
    locks.verify(f.entities).refresh(f.repository, LockModeType.PESSIMISTIC_READ);
    locks.verify(f.currents).findForUpdateByLocaleIdAndTmTextUnitId(20L, 100L);
    locks.verify(f.currents).findForUpdateByLocaleIdAndTmTextUnitId(20L, 101L);
    assertThat(result.textUnits().get(0).tmTextUnitId()).isEqualTo(101L);
    assertThat(result.textUnits().get(1).tmTextUnitId()).isEqualTo(100L);
  }

  @Test
  public void anImportRefusedByTheUnderlyingPolicyFailsTheBatch() {
    var f = new Fixture();
    doReturn(new AddTMTextUnitCurrentVariantResult(false, null))
        .when(f.tm)
        .importTMTextUnitCurrentVariantWithResult(
            anyLong(), anyLong(), anyString(), any(), any(), anyBoolean(), any(), any());
    fails(409, () -> f.run(false, row()));
  }

  @Test
  public void readbackMustConfirmTheSavedCurrentTranslation() {
    var f = new Fixture();
    doAnswer(
            invocation -> {
              f.storedCurrents.clear();
              return null;
            })
        .when(f.entities)
        .clear();
    assertThatThrownBy(() -> f.run(false, row()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("read-after-write");
  }

  @Test
  public void virtualDeletedAndUnknownAssetsCannotCreateSources() {
    var missing = new Fixture();
    var unknown = row();
    unknown.setAssetId(999L);
    fails(404, () -> missing.run(false, unknown));
    verifyNoInteractions(missing.tm);
    var virtual = new Fixture();
    virtual.asset.setVirtual(true);
    fails(400, () -> virtual.run(false, row()));
    verifyNoInteractions(virtual.tm);
    var deleted = new Fixture();
    deleted.repository.setDeleted(true);
    fails(409, () -> deleted.run(false, row()));
    verifyNoInteractions(deleted.tm);
  }

  private static void fails(int status, ThrowingCallable operation) {
    assertThatThrownBy(operation)
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            error -> assertThat(error.getStatusCode().value()).isEqualTo(status));
  }

  private static TextUnitDTO row() {
    var row = new TextUnitDTO();
    row.setAssetId(2L);
    row.setAssetPath("messages.json");
    row.setRepositoryName("example-project");
    row.setName("garden.heading");
    row.setSource("Welcome to the garden");
    row.setTarget("Bienvenue au jardin");
    row.setLocaleId(20L);
    return row;
  }

  private static class Fixture {
    final AssetRepository assets = mock(AssetRepository.class);
    final TMTextUnitRepository units = mock(TMTextUnitRepository.class);
    final TMTextUnitCurrentVariantRepository currents =
        mock(TMTextUnitCurrentVariantRepository.class);
    final RepositoryLocaleRepository locales = mock(RepositoryLocaleRepository.class);
    final PluralFormService plurals = mock(PluralFormService.class);
    final TMService tm = mock(TMService.class);
    final TMTextUnitIntegrityCheckService integrity = mock(TMTextUnitIntegrityCheckService.class);
    final EntityManager entities = mock(EntityManager.class);
    final TextUnitUtils textUnitUtils = new TextUnitUtils();
    final Asset asset = new Asset();
    final Repository repository = new Repository();
    final TM memory = new TM();
    final User operator = new User();
    final Map<Long, TMTextUnit> storedUnits = new HashMap<>();
    final Map<String, TMTextUnitCurrentVariant> storedCurrents = new HashMap<>();
    final Map<Long, RepositoryLocale> repositoryLocales = new HashMap<>();
    final TextUnitUpsertTransactionService service;
    long nextSource = 1000;
    long nextCurrent = 2000;
    long nextVariant = 3000;

    Fixture() {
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
      registerLocale(repository.getSourceLocale());
      registerLocale(locale(20L, "fr"));
      registerLocale(locale(21L, "de"));
      when(assets.findById(anyLong()))
          .thenAnswer(
              call ->
                  Optional.ofNullable(
                      call.<Long>getArgument(0).equals(asset.getId()) ? asset : null));
      when(units.findById(anyLong()))
          .thenAnswer(call -> Optional.ofNullable(storedUnits.get(call.<Long>getArgument(0))));
      when(units.findByMd5AndTmIdAndAssetId(anyString(), anyLong(), anyLong()))
          .thenAnswer(
              call ->
                  storedUnits.values().stream()
                      .filter(
                          unit ->
                              unit.getMd5().equals(call.getArgument(0))
                                  && unit.getTm().getId().equals(call.getArgument(1))
                                  && unit.getAsset().getId().equals(call.getArgument(2)))
                      .findFirst()
                      .orElse(null));
      when(locales.findByRepositoryIdAndLocaleId(eq(1L), anyLong()))
          .thenAnswer(call -> repositoryLocales.get(call.<Long>getArgument(1)));
      when(locales.findByRepositoryAndLocale_Bcp47Tag(eq(repository), anyString()))
          .thenAnswer(
              call ->
                  repositoryLocales.values().stream()
                      .filter(
                          locale -> locale.getLocale().getBcp47Tag().equals(call.getArgument(1)))
                      .findFirst()
                      .orElse(null));
      when(currents.findByLocale_IdAndTmTextUnit_Id(anyLong(), anyLong()))
          .thenAnswer(call -> current(call.getArgument(1), call.getArgument(0)));
      when(currents.findForUpdateByLocaleIdAndTmTextUnitId(anyLong(), anyLong()))
          .thenAnswer(call -> current(call.getArgument(1), call.getArgument(0)));
      var one = new PluralForm();
      one.setName("one");
      when(plurals.findByPluralFormString("one")).thenReturn(one);
      when(tm.addTMTextUnit(
              any(), any(), anyString(), anyString(), any(), any(), any(), any(), any()))
          .thenAnswer(
              call -> {
                var source = new TMTextUnit();
                source.setId(nextSource++);
                source.setTm(call.getArgument(0));
                source.setAsset(call.getArgument(1));
                source.setName(call.getArgument(2));
                source.setContent(call.getArgument(3));
                source.setComment(call.getArgument(4));
                source.setPluralForm(call.getArgument(7));
                source.setPluralFormOther(call.getArgument(8));
                source.setMd5(
                    textUnitUtils.computeTextUnitMD5(
                        source.getName(), source.getContent(), source.getComment()));
                storedUnits.put(source.getId(), source);
                return source;
              });
      when(tm.importTMTextUnitCurrentVariantWithResult(
              anyLong(), anyLong(), anyString(), any(), any(), anyBoolean(), any(), any()))
          .thenAnswer(
              call -> {
                Long unitId = call.getArgument(0);
                Long localeId = call.getArgument(1);
                var current = current(unitId, localeId);
                if (current == null)
                  current = target(storedUnits.get(unitId), localeId, call.getArgument(2));
                else current.setTmTextUnitVariant(variant(call.getArgument(2)));
                current.getTmTextUnitVariant().setComment(call.getArgument(3));
                current.getTmTextUnitVariant().setStatus(call.getArgument(4));
                current.getTmTextUnitVariant().setIncludedInLocalizedFile(call.getArgument(5));
                return new AddTMTextUnitCurrentVariantResult(true, current);
              });
      service =
          new TextUnitUpsertTransactionService(
              assets, units, currents, locales, plurals, tm, integrity, textUnitUtils, entities);
    }

    TextUnitUpsertService.Result run(boolean dryRun, TextUnitDTO... rows) {
      return service.upsert(List.of(rows), operator, dryRun);
    }

    String hash(TextUnitDTO row) {
      return textUnitUtils.computeTextUnitMD5(row.getName(), row.getSource(), row.getComment());
    }

    TMTextUnit source(TextUnitDTO row, long id) {
      var source = new TMTextUnit();
      source.setId(id);
      source.setAsset(asset);
      source.setTm(memory);
      source.setName(row.getName());
      source.setContent(row.getSource());
      source.setComment(row.getComment());
      source.setMd5(hash(row));
      source.setPluralForm(plurals.findByPluralFormString(row.getPluralForm()));
      source.setPluralFormOther(row.getPluralFormOther());
      storedUnits.put(id, source);
      return source;
    }

    TMTextUnitCurrentVariant target(TMTextUnit source, Long localeId, String target) {
      var current = new TMTextUnitCurrentVariant();
      current.setId(nextCurrent++);
      current.setTmTextUnit(source);
      current.setAsset(source.getAsset());
      current.setTm(source.getTm());
      current.setLocale(repositoryLocales.get(localeId).getLocale());
      current.setTmTextUnitVariant(variant(target));
      storedCurrents.put(source.getId() + ":" + localeId, current);
      return current;
    }

    TMTextUnitVariant variant(String target) {
      var variant = new TMTextUnitVariant();
      variant.setId(nextVariant++);
      variant.setContent(target);
      variant.setStatus(TMTextUnitVariant.Status.REVIEW_NEEDED);
      variant.setIncludedInLocalizedFile(false);
      return variant;
    }

    TMTextUnitCurrentVariant current(Long unitId, Long localeId) {
      return storedCurrents.get(unitId + ":" + localeId);
    }

    void registerLocale(Locale locale) {
      var repositoryLocale = new RepositoryLocale();
      repositoryLocale.setRepository(repository);
      repositoryLocale.setLocale(locale);
      repositoryLocales.put(locale.getId(), repositoryLocale);
    }

    static Locale locale(long id, String tag) {
      var locale = new Locale();
      locale.setId(id);
      locale.setBcp47Tag(tag);
      return locale;
    }
  }
}
