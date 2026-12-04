package com.box.l10n.mojito.rest.textunit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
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
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

public class TextUnitBatchImportWSTest {
  private static final String ROW =
      """
      {"tmTextUnitId":7,"repositoryName":"demo","assetPath":"messages.json",
       "targetLocale":"fr","name":"status","source":"Ready","target":"Prêt"}
      """;
  private final TextUnitBatchImporterService textUnitBatchImporterService =
      mock(TextUnitBatchImporterService.class);
  private MockMvc mvc;

  @Before
  public void setUp() {
    TextUnitWS controller = new TextUnitWS();
    controller.textUnitBatchImporterService = textUnitBatchImporterService;
    mvc = MockMvcBuilders.standaloneSetup(controller).build();
  }

  private ResultActions postBatch(String body) throws Exception {
    return mvc.perform(
        post("/api/textunitsBatch").contentType(MediaType.APPLICATION_JSON).content(body));
  }

  @Test
  public void rejectsUnsupportedModesIncludingPreviewsBeforeSchedulingAnyTranslationWrite()
      throws Exception {
    for (String options :
        List.of(
            "\"mode\":\"UPSERT\",\"dryRun\":true",
            "\"mode\":\"UPSERT\"",
            "\"mode\":\"SOURCE_CHANGE\"",
            "\"mode\":\"\"",
            "\"mode\":[]",
            "\"mode\":0")) {
      postBatch("{" + options + ",\"textUnits\":[" + ROW + "]}").andExpect(status().isBadRequest());
    }
    verifyNoInteractions(textUnitBatchImporterService);
  }

  @Test
  public void requiresABatchObjectWithATextUnitsArray() throws Exception {
    for (String body :
        List.of("[" + ROW + "]", "{", "null", "{}", "{\"textUnits\":null}", "{\"textUnits\":{}}")) {
      postBatch(body).andExpect(status().isBadRequest());
    }
    verifyNoInteractions(textUnitBatchImporterService);
  }

  @Test
  @SuppressWarnings("unchecked")
  public void schedulesTranslationBatchesWithTheirIntegrityOptions() throws Exception {
    PollableFuture<Void> future = mock(PollableFuture.class);
    PollableTask task = mock(PollableTask.class);
    when(task.getId()).thenReturn(42L);
    when(future.getPollableTask()).thenReturn(task);
    when(textUnitBatchImporterService.asyncImportTextUnits(
            anyList(), any(), eq(BulkImportLineageService.SOURCE_BATCH_API)))
        .thenReturn(future);
    String rows = "[" + ROW + "]";
    for (String body :
        List.of(
            "{\"textUnits\":" + rows + "}",
            "{\"mode\":null,\"textUnits\":" + rows + "}",
            "{\"mode\":\"TRANSLATIONS_ONLY\",\"dryRun\":true,\"integrityCheckSkipped\":true,\"textUnits\":"
                + rows
                + "}")) {
      postBatch(body).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(42));
    }
    verify(textUnitBatchImporterService, times(2))
        .asyncImportTextUnits(
            argThat(batch -> batch.size() == 1 && "Prêt".equals(batch.getFirst().getTarget())),
            eq(IntegrityChecksType.ALWAYS_USE_INTEGRITY_CHECKER_STATUS),
            eq(BulkImportLineageService.SOURCE_BATCH_API));
    verify(textUnitBatchImporterService)
        .asyncImportTextUnits(
            anyList(), eq(IntegrityChecksType.SKIP), eq(BulkImportLineageService.SOURCE_BATCH_API));
  }
}
