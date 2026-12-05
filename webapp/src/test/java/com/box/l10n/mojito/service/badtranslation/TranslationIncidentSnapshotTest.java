package com.box.l10n.mojito.service.badtranslation;

import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.rest.WSTestDataFactory;
import com.box.l10n.mojito.service.assetExtraction.ServiceTestBase;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.test.TestIdWatcher;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.Rule;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.concurrent.DelegatingSecurityContextExecutor;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(
    properties = "spring.datasource.url=jdbc:hsqldb:mem:incident-snapshot;hsqldb.tx=mvcc")
public class TranslationIncidentSnapshotTest extends ServiceTestBase {
  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();
  @Autowired private WSTestDataFactory wsTestDataFactory;
  @Autowired private TMTextUnitRepository tmTextUnitRepository;
  @Autowired private TMTextUnitCurrentVariantService tmTextUnitCurrentVariantService;
  @Autowired private BadTranslationLookupService badTranslationLookupService;
  @Autowired private TranslationIncidentService translationIncidentService;
  @Autowired private TranslationIncidentRepository translationIncidentRepository;
  @Autowired private DataSource dataSource;

  @Test
  public void untranslatedReportsPreserveWhetherACurrentMappingExists() throws Exception {
    var repository = wsTestDataFactory.createRepoAndAssetAndTextUnitsAndVariants(testIdWatcher);
    var unit = tmTextUnitRepository.findByTm_id(repository.getTm().getId()).getFirst();
    var untranslated =
        translationIncidentService.createIncident(
            new TranslationIncidentService.CreateIncidentRequest(
                unit.getName(), "ja-JP", repository.getName(), "Missing translation", null));
    assertThat(untranslated.selectedTmTextUnitId()).isEqualTo(unit.getId());
    assertThat(untranslated.selectedTmTextUnitCurrentVariantId()).isNull();
    assertThat(untranslated.selectedTmTextUnitVariantId()).isNull();

    var request =
        new TranslationIncidentService.CreateIncidentRequest(
            unit.getName(), "fr-FR", repository.getName(), "Check translation", null);
    var translated = translationIncidentService.createIncident(request);
    var mappingId = translated.selectedTmTextUnitCurrentVariantId();
    assertThat(mappingId).isNotNull();
    assertThat(tmTextUnitCurrentVariantService.removeCurrentVariant(mappingId)).isTrue();

    var cleared = translationIncidentService.createIncident(request);
    assertThat(cleared.selectedTmTextUnitId()).isEqualTo(unit.getId());
    assertThat(cleared.selectedTmTextUnitCurrentVariantId()).isEqualTo(mappingId);
    assertThat(cleared.selectedTmTextUnitVariantId()).isNull();
    assertThat(cleared.selectedTarget()).isNull();
  }

  @Test
  public void matchedReportRecordsLastCommittedTranslationWhileAnEditorHoldsTheRows()
      throws Exception {
    var repository = wsTestDataFactory.createRepoAndAssetAndTextUnitsAndVariants(testIdWatcher);
    var unit = tmTextUnitRepository.findByTm_id(repository.getTm().getId()).getFirst();
    var request =
        new TranslationIncidentService.CreateIncidentRequest(
            unit.getName(), "fr-FR", repository.getName(), "Check wording", null);
    var lookup =
        badTranslationLookupService.findTranslation(
            new BadTranslationLookupService.FindTranslationInput(
                unit.getName(), "fr-FR", repository.getName()));
    assertThat(lookup.candidates()).hasSize(1);
    var committed = lookup.candidates().getFirst();
    try (var worker = Executors.newSingleThreadExecutor();
        var editor = dataSource.getConnection()) {
      editor.setAutoCommit(false);
      var writes = new JdbcTemplate(new SingleConnectionDataSource(editor, true));
      try {
        assertThat(
                writes.update(
                    "update tm_text_unit set comment = ? where id = ?",
                    "Pending source note",
                    unit.getId()))
            .isOne();
        assertThat(
                writes.update(
                    "update tm_text_unit_variant set content = ? where id = ?",
                    "Pending translation",
                    committed.tmTextUnitVariantId()))
            .isOne();
        assertThat(
                writes.update(
                    "update tm_text_unit_current_variant set tm_text_unit_variant_id = null where id = ?",
                    committed.tmTextUnitCurrentVariantId()))
            .isOne();

        var report =
            CompletableFuture.supplyAsync(
                    () -> translationIncidentService.createIncident(request),
                    new DelegatingSecurityContextExecutor(worker))
                .get(10, TimeUnit.SECONDS);

        var saved = translationIncidentRepository.findById(report.id()).orElseThrow();
        assertThat(saved.getSelectedSourceComment()).isEqualTo(unit.getComment());
        assertThat(saved.getSelectedTmTextUnitCurrentVariantId())
            .isEqualTo(committed.tmTextUnitCurrentVariantId());
        assertThat(saved.getSelectedTmTextUnitVariantId())
            .isEqualTo(committed.tmTextUnitVariantId());
        assertThat(saved.getSelectedTarget()).isEqualTo(committed.target());
      } finally {
        editor.rollback();
      }
    }
  }
}
