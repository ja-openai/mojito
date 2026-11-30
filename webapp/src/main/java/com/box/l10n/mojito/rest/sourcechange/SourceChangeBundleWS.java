package com.box.l10n.mojito.rest.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ExportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.ImportRequest;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.Result;
import com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/source-change-bundles")
public class SourceChangeBundleWS {
  private final SourceChangeService service;
  private final ObjectMapper mapper;

  public SourceChangeBundleWS(
      SourceChangeService service,
      @Qualifier("fail_on_unknown_properties_false") ObjectMapper mapper) {
    this.service = service;
    this.mapper = mapper;
  }

  @PostMapping("/export")
  public ImportRequest export(@RequestBody ExportRequest request) {
    return service.export(request);
  }

  @PostMapping("/save")
  public Result save(@RequestBody JsonNode request) {
    service.requireCurrentAdmin();
    if (request == null || !request.isObject()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bundle must be a JSON object");
    }
    JsonNode dryRun = request.get("dryRun");
    if (dryRun != null && !dryRun.isNull() && !dryRun.isBoolean()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "dryRun must be a boolean");
    }
    ImportRequest input;
    try {
      input = mapper.convertValue(request, ImportRequest.class);
    } catch (IllegalArgumentException exception) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid source-change bundle");
    }
    return service.save(input);
  }
}
