package com.box.l10n.mojito.rest.sourcechange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ExportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ImportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ItemStatus;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.Result;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ReviewResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.SourceResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import java.util.List;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

public class SourceChangeBundleWSTest {
  private final SourceChangeService service = mock(SourceChangeService.class);
  private final ObjectMapper mapper = ObjectMapper.withNoFailOnUnknownProperties();
  private final SourceChangeBundleWS controller = new SourceChangeBundleWS(service, mapper);
  private final MockMvc mvc = MockMvcBuilders.standaloneSetup(controller).build();

  @Test
  public void exportReturnsTheEditableBundleWithTheSameSelectedIds() throws Exception {
    when(service.export(any())).thenReturn(new ImportRequest("import-id", true, List.of(), null));

    mvc.perform(
            post("/api/source-change-bundles/export")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tmTextUnitIds\":[3,4],\"locales\":[\"fr\"]}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.importId").value("import-id"))
        .andExpect(jsonPath("$.dryRun").value(true));

    verify(service).export(new ExportRequest(List.of(3L, 4L), List.of("fr")));
  }

  @Test
  public void omittedAndNullDryRunArePassedAsPreviewDefaults() throws Exception {
    when(service.save(any())).thenReturn(new Result("import-id", true, List.of(), null));
    for (String extra : List.of("", ",\"dryRun\":null")) {
      mvc.perform(
              post("/api/source-change-bundles/save")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"importId\":\"import-id\",\"strings\":[]" + extra + "}"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.dryRun").value(true));
    }
    var captured = ArgumentCaptor.forClass(ImportRequest.class);
    verify(service, org.mockito.Mockito.times(2)).save(captured.capture());
    assertThat(captured.getAllValues())
        .allSatisfy(request -> assertThat(request.dryRun()).isNull());
  }

  @Test
  public void explicitApplyReturnsPartialReceiptsAndIndependentReviewFailure() throws Exception {
    when(service.save(any()))
        .thenReturn(
            new Result(
                "import-id",
                false,
                List.of(
                    new SourceResult("one", 3L, 8L, ItemStatus.APPLIED, List.of(), null),
                    new SourceResult(
                        "two", 4L, null, ItemStatus.CONFLICT, List.of(), "Donor changed")),
                new ReviewResult("FAILED", List.of(), "Assignment unavailable")));

    mvc.perform(
            post("/api/source-change-bundles/save")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"importId\":\"import-id\",\"strings\":[],\"dryRun\":false}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.strings[0].newTmTextUnitId").value(8))
        .andExpect(jsonPath("$.strings[1].status").value("CONFLICT"))
        .andExpect(jsonPath("$.reviewProject.status").value("FAILED"));
    var captured = ArgumentCaptor.forClass(ImportRequest.class);
    verify(service).save(captured.capture());
    assertThat(captured.getValue().dryRun()).isFalse();
  }

  @Test
  public void malformedFieldsAndCoercedApplyProduce400WithoutCallingSave() throws Exception {
    for (String payload :
        List.of(
            "[]",
            "{",
            "{\"strings\":\"not-a-list\"}",
            "{\"dryRun\":\"false\"}",
            "{\"dryRun\":0}")) {
      mvc.perform(
              post("/api/source-change-bundles/save")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(payload))
          .andExpect(status().isBadRequest());
    }
    verify(service, never()).save(any());
  }

  @Test
  public void directAdapterCallAuthorizesBeforeParsing() {
    when(service.requireCurrentAdmin()).thenThrow(new AccessDeniedException("Admin role required"));
    assertThatThrownBy(() -> controller.save(mapper.createObjectNode().put("dryRun", "invalid")))
        .isInstanceOf(AccessDeniedException.class);
    verify(service, never()).save(any());
  }

  @Test
  public void validationAndConflictStatusCodesArePreserved() throws Exception {
    for (HttpStatus statusCode : List.of(HttpStatus.BAD_REQUEST, HttpStatus.CONFLICT)) {
      doThrow(new ResponseStatusException(statusCode, "Invalid bundle")).when(service).save(any());
      mvc.perform(
              post("/api/source-change-bundles/save")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"strings\":[]}"))
          .andExpect(status().is(statusCode.value()));
    }
  }
}
