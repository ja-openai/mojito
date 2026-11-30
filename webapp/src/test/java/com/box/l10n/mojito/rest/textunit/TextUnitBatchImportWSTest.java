package com.box.l10n.mojito.rest.textunit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.service.pollableTask.PollableFuture;
import com.box.l10n.mojito.service.tm.importer.BulkImportLineageService;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService;
import com.box.l10n.mojito.service.tm.importer.TextUnitBatchImporterService.IntegrityChecksType;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The retired source-upsert mode must never fall through to the translation-only importer. */
public class TextUnitBatchImportWSTest {
  private static final String ROW =
      """
      {"assetId":1,"name":"greeting","source":"Hello","target":"Bonjour",
       "localeId":2,"tmTextUnitId":3,"tmTextUnitVariantId":4,"tmTextUnitCurrentVariantId":5,
       "status":"APPROVED","includedInLocalizedFile":true}
      """;
  private final TextUnitBatchImporterService importer = mock(TextUnitBatchImporterService.class);
  private final TextUnitWS controller = new TextUnitWS();
  private final PollableTask task = new PollableTask();
  private MockMvc mvc;

  @Before
  public void setUp() {
    controller.textUnitBatchImporterService = importer;
    task.setId(42L);
    mvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  @SuppressWarnings("unchecked")
  private void importsSucceed() {
    PollableFuture<Void> future = mock(PollableFuture.class);
    when(future.getPollableTask()).thenReturn(task);
    when(importer.asyncImportTextUnits(
            anyList(),
            any(IntegrityChecksType.class),
            eq(BulkImportLineageService.SOURCE_BATCH_API)))
        .thenReturn(future);
  }

  @Test
  public void legacyArrayStillReturnsTheAsynchronousPollableTask() {
    importsSucceed();

    assertThat(controller.importTextUnitBatch("[" + ROW + "]")).isSameAs(task);

    verify(importer)
        .asyncImportTextUnits(
            anyList(),
            eq(IntegrityChecksType.ALWAYS_USE_INTEGRITY_CHECKER_STATUS),
            eq(BulkImportLineageService.SOURCE_BATCH_API));
  }

  @Test
  public void omittedOrNullModePreservesLegacyTranslationImport() {
    importsSucceed();
    for (String mode : List.of("", ",\"mode\":null")) {
      assertThat(controller.importTextUnitBatch("{\"textUnits\":[" + ROW + "]" + mode + "}"))
          .isSameAs(task);
    }
  }

  @Test
  public void explicitTranslationModePreservesIntegrityOptionsAndIgnoresDryRun() {
    importsSucceed();
    assertThat(
            controller.importTextUnitBatch(
                """
        {"mode":"TRANSLATIONS_ONLY","dryRun":true,"integrityCheckSkipped":true,"textUnits":[%s]}
        """
                    .formatted(ROW)))
        .isSameAs(task);
    verify(importer)
        .asyncImportTextUnits(
            anyList(), eq(IntegrityChecksType.SKIP), eq(BulkImportLineageService.SOURCE_BATCH_API));
  }

  @Test
  public void retiredAndUnknownModesReturn400WithoutAnyImport() throws Exception {
    for (String mode : List.of("UPSERT", "SOURCE_CHANGE", "", "translations_only")) {
      mvc.perform(
              post("/api/textunitsBatch")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"mode\":\"" + mode + "\",\"textUnits\":[" + ROW + "]}"))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(importer);
  }

  @Test
  public void malformedWrapperDoesNotFallBackToTranslationImport() throws Exception {
    for (String payload :
        List.of(
            "null",
            "{",
            "{}",
            "{\"mode\":[],\"textUnits\":[]}",
            "{\"mode\":0,\"textUnits\":[]}",
            "{\"mode\":false,\"textUnits\":[]}")) {
      mvc.perform(
              post("/api/textunitsBatch").contentType(MediaType.APPLICATION_JSON).content(payload))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(importer);
  }
}
