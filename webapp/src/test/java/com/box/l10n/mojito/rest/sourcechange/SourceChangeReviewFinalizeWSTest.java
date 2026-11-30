package com.box.l10n.mojito.rest.sourcechange;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ReviewResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReviewFinalizeService;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import java.util.List;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

public class SourceChangeReviewFinalizeWSTest {
  @Test
  public void rejectsCoercedApplyAndAcceptsAnExplicitBoolean() throws Exception {
    var authorization = mock(SourceChangeService.class);
    var service = mock(SourceChangeReviewFinalizeService.class);
    var mvc =
        MockMvcBuilders.standaloneSetup(
                new SourceChangeReviewFinalizeWS(
                    authorization, service, ObjectMapper.withNoFailOnUnknownProperties()))
            .build();
    for (String value : List.of("\"false\"", "0", "[]", "{}")) {
      mvc.perform(
              post("/api/source-change-bundles/finalize-review")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"dryRun\":" + value + "}"))
          .andExpect(status().isBadRequest());
    }
    verifyNoInteractions(service);
    when(service.finalizeReview(any())).thenReturn(new ReviewResult("CREATED", List.of(42L), null));
    mvc.perform(
            post("/api/source-change-bundles/finalize-review")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"importId\":\"import\",\"itemIds\":[\"source:1\"],\"reviewProject\":{\"name\":\"Source correction\"},\"dryRun\":false}"))
        .andExpect(status().isOk());
    verify(service).finalizeReview(any());
  }
}
