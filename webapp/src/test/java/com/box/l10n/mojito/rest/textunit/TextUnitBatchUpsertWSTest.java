package com.box.l10n.mojito.rest.textunit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.service.pollableTask.PollableFuture;
import com.box.l10n.mojito.service.tm.importer.BulkImportLineageService;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService.IntegrityChecksType;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService.Result;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService.RowResult;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

public class TextUnitBatchUpsertWSTest {

  private static final String ROW =
      """
      {"assetId":1,"name":"greeting","source":"Hello","target":"Bonjour",
       "localeId":2,"tmTextUnitId":3,"tmTextUnitVariantId":4,"tmTextUnitCurrentVariantId":5,
       "status":"APPROVED","includedInLocalizedFile":true}
      """;
  private final TextUnitBatchImporterService importer = mock(TextUnitBatchImporterService.class);
  private final TextUnitUpsertService upserts = mock(TextUnitUpsertService.class);
  private final TextUnitWS controller = new TextUnitWS();
  private final PollableTask task = new PollableTask();
  private MockMvc mvc;

  @Before
  @SuppressWarnings("unchecked")
  public void setUp() {
    controller.textUnitBatchImporterService = importer;
    controller.textUnitUpsertService = upserts;
    task.setId(42L);
    PollableFuture<Void> future = mock(PollableFuture.class);
    when(future.getPollableTask()).thenReturn(task);
    when(importer.asyncImportTextUnits(
            anyList(),
            any(IntegrityChecksType.class),
            eq(BulkImportLineageService.SOURCE_BATCH_API)))
        .thenReturn(future);
    mvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  @Test
  public void legacyArrayStillReturnsTheAsynchronousPollableTask() {
    Object result = controller.importTextUnitBatch("[" + ROW + "]");

    assertThat(result).isSameAs(task);
    verify(importer)
        .asyncImportTextUnits(
            anyList(),
            eq(IntegrityChecksType.ALWAYS_USE_INTEGRITY_CHECKER_STATUS),
            eq(BulkImportLineageService.SOURCE_BATCH_API));
    verifyNoInteractions(upserts);
  }

  @Test
  public void modeOmittedWrapperStillReturnsTheAsynchronousPollableTask() {
    Object result =
        controller.importTextUnitBatch(
            """
        {"textUnits":[%s]}
        """
                .formatted(ROW));

    assertThat(result).isSameAs(task);
    verify(importer)
        .asyncImportTextUnits(
            anyList(),
            eq(IntegrityChecksType.ALWAYS_USE_INTEGRITY_CHECKER_STATUS),
            eq(BulkImportLineageService.SOURCE_BATCH_API));
    verifyNoInteractions(upserts);
  }

  @Test
  public void explicitLegacyModePreservesExistingIntegrityOptionsAndIgnoresDryRun() {
    Object result =
        controller.importTextUnitBatch(
            """
        {"mode":"TRANSLATIONS_ONLY","dryRun":true,"integrityCheckSkipped":true,"textUnits":[%s]}
        """
                .formatted(ROW));

    assertThat(result).isSameAs(task);
    verify(importer)
        .asyncImportTextUnits(
            anyList(), eq(IntegrityChecksType.SKIP), eq(BulkImportLineageService.SOURCE_BATCH_API));
    verifyNoInteractions(upserts);
  }

  @Test
  public void upsertDefaultsToSynchronousPreviewAndKeepsDtoFields() throws Exception {
    when(upserts.upsert(anyList(), eq(true))).thenReturn(result(true));

    mvc.perform(
            post("/api/textunitsBatch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(upsertPayload("")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.dryRun").value(true))
        .andExpect(jsonPath("$.textUnits[0].tmTextUnitId").value(3));

    var rows = rowsCaptor();
    verify(upserts).upsert(rows.capture(), eq(true));
    assertThat(rows.getValue().getFirst().getTmTextUnitVariantId()).isEqualTo(4L);
    assertThat(rows.getValue().getFirst().getTarget()).isEqualTo("Bonjour");
    assertThat(rows.getValue().getFirst().getStatus().name()).isEqualTo("APPROVED");
    assertThat(rows.getValue().getFirst().isIncludedInLocalizedFile()).isTrue();
    verifyNoInteractions(importer);
  }

  @Test
  public void nullUpsertDryRunRemainsPreview() {
    when(upserts.upsert(anyList(), eq(true))).thenReturn(result(true));

    controller.importTextUnitBatch(upsertPayload(",\"dryRun\":null"));

    verify(upserts).upsert(anyList(), eq(true));
    verifyNoInteractions(importer);
  }

  @Test
  public void explicitFalseAppliesUpsertAndReturnsSynchronousReceipt() throws Exception {
    when(upserts.upsert(anyList(), eq(false))).thenReturn(result(false));

    mvc.perform(
            post("/api/textunitsBatch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(upsertPayload(",\"dryRun\":false")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.dryRun").value(false))
        .andExpect(jsonPath("$.textUnits[0].translationAction").value("UPDATED"));

    verify(upserts).upsert(anyList(), eq(false));
    verifyNoInteractions(importer);
  }

  @Test
  public void bothIntegrityBypassesAreRejectedForUpsert() throws Exception {
    for (String flag :
        List.of("integrityCheckSkipped", "integrityCheckKeepStatusIfFailedAndSameTarget")) {
      mvc.perform(
              post("/api/textunitsBatch")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(upsertPayload(",\"" + flag + "\":true")))
          .andExpect(status().isBadRequest());
    }

    verify(upserts, never()).upsert(anyList(), anyBoolean());
    verifyNoInteractions(importer);
  }

  @Test
  public void upsertRequiresAnAdminWithoutChangingLegacyAuthorization() {
    when(upserts.requireCurrentAdmin()).thenThrow(new AccessDeniedException("Admin role required"));

    assertThatThrownBy(() -> controller.importTextUnitBatch(upsertPayload("")))
        .isInstanceOf(AccessDeniedException.class);

    verify(upserts, never()).upsert(anyList(), anyBoolean());
    verifyNoInteractions(importer);
  }

  @Test
  public void destinationConflictKeepsItsHttpStatus() throws Exception {
    when(upserts.upsert(anyList(), eq(false)))
        .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Destination variant changed"));

    mvc.perform(
            post("/api/textunitsBatch")
                .contentType(MediaType.APPLICATION_JSON)
                .content(upsertPayload(",\"dryRun\":false")))
        .andExpect(status().isConflict());

    verifyNoInteractions(importer);
  }

  private String upsertPayload(String options) {
    return """
        {"mode":"UPSERT","textUnits":[%s]%s}
        """
        .formatted(ROW, options);
  }

  private Result result(boolean dryRun) {
    return new Result(dryRun, List.of(new RowResult(0, 3L, 5L, 6L, 2L, "EXISTING", "UPDATED")));
  }

  @SuppressWarnings({"unchecked", "rawtypes"})
  private static ArgumentCaptor<List<TextUnitDTO>> rowsCaptor() {
    return ArgumentCaptor.forClass((Class) List.class);
  }
}
