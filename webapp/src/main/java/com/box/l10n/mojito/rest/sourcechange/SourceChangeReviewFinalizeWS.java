package com.box.l10n.mojito.rest.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ReviewResult;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReviewFinalizeService;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeReviewFinalizeService.FinalizeReviewRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class SourceChangeReviewFinalizeWS {
  private final SourceChangeService authorization;
  private final SourceChangeReviewFinalizeService service;
  private final ObjectMapper mapper;

  public SourceChangeReviewFinalizeWS(
      SourceChangeService authorization,
      SourceChangeReviewFinalizeService service,
      @Qualifier("fail_on_unknown_properties_false") ObjectMapper mapper) {
    this.authorization = authorization;
    this.service = service;
    this.mapper = mapper;
  }

  @PostMapping("/api/source-change-bundles/finalize-review")
  public ReviewResult finalizeReview(@RequestBody JsonNode request) {
    authorization.requireCurrentAdmin();
    if (request == null || !request.isObject()) throw invalid();
    var dryRun = request.get("dryRun");
    if (dryRun != null && !dryRun.isNull() && !dryRun.isBoolean()) throw invalid();
    FinalizeReviewRequest input;
    try {
      input = mapper.convertValue(request, FinalizeReviewRequest.class);
    } catch (IllegalArgumentException failure) {
      throw invalid();
    }
    return service.finalizeReview(input);
  }

  private static ResponseStatusException invalid() {
    return new ResponseStatusException(
        HttpStatus.BAD_REQUEST, "Expected a review request object with a boolean dryRun");
  }
}
