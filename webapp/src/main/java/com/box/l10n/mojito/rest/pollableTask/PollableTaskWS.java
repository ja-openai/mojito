package com.box.l10n.mojito.rest.pollableTask;

import com.box.l10n.mojito.entity.PollableTask;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.security.RepositoryTokenAccess;
import com.box.l10n.mojito.service.agentreview.IncidentReviewJobAccess;
import com.box.l10n.mojito.service.oaireview.AiReviewChatJobAccess;
import com.box.l10n.mojito.service.pollableTask.PollableTaskBlobStorage;
import com.box.l10n.mojito.service.pollableTask.PollableTaskInspectionService;
import com.box.l10n.mojito.service.pollableTask.PollableTaskService;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * WS to get access to {@link PollableTask}s
 *
 * @author Jean
 */
@RestController
public class PollableTaskWS {

  @Autowired RepositoryTokenAccess repositoryTokenAccess;

  @Autowired ObjectMapper objectMapper;

  @Autowired PollableTaskService pollableTaskService;

  @Autowired PollableTaskBlobStorage pollableTaskBlobStorage;

  @Autowired PollableTaskInspectionService pollableTaskInspectionService;

  @Autowired AiReviewChatJobAccess aiReviewChatJobAccess;

  @Autowired IncidentReviewJobAccess incidentReviewJobAccess;

  /**
   * Gets a {@link PollableTask} by id.
   *
   * @param pollableTaskId
   * @return
   */
  @RequestMapping(method = RequestMethod.GET, value = "/api/pollableTasks/{pollableTaskId}")
  public PollableTask getPollableTaskById(@PathVariable Long pollableTaskId) {
    return getReadableTask(pollableTaskId, false);
  }

  private PollableTask getReadableTask(long pollableTaskId, boolean output) {
    PollableTask task = pollableTaskService.getPollableTask(pollableTaskId);
    if (task == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Pollable task not found.");
    }
    if (repositoryTokenAccess.isScoped()) {
      repositoryTokenAccess.requireTask(task, output);
    }
    aiReviewChatJobAccess.assertCanRead(task);
    incidentReviewJobAccess.assertCanReadTree(task);
    return task;
  }

  @RequestMapping(method = RequestMethod.GET, value = "/api/pollableTasks/{pollableTaskId}/output")
  public String getPollableTaskOutput(@PathVariable Long pollableTaskId) {
    getReadableTask(pollableTaskId, true);
    String outputJson = pollableTaskBlobStorage.getOutputJson(pollableTaskId);
    if (repositoryTokenAccess.isScoped()) {
      // Both single-locale results and parallel manifests carry the server-resolved asset ID.
      Long assetId = objectMapper.readValueUnchecked(outputJson, ExportAsset.class).assetId();
      if (assetId == null) {
        throw new AccessDeniedException("Missing export asset");
      }
      repositoryTokenAccess.requireAsset(assetId);
    }
    return outputJson;
  }

  @JsonIgnoreProperties(ignoreUnknown = true)
  private record ExportAsset(Long assetId) {}

  @RequestMapping(method = RequestMethod.GET, value = "/api/pollableTasks/{pollableTaskId}/input")
  public String getPollableTaskInput(@PathVariable Long pollableTaskId) {
    getPollableTaskById(pollableTaskId);
    String inputJson = pollableTaskBlobStorage.getInputJson(pollableTaskId);
    return inputJson;
  }

  @RequestMapping(
      method = RequestMethod.GET,
      value = "/api/pollableTasks/{pollableTaskId}/inspection")
  public PollableTaskInspectionService.TaskInspection getPollableTaskInspection(
      @PathVariable Long pollableTaskId) {
    try {
      return pollableTaskInspectionService.inspectTask(pollableTaskId);
    } catch (IllegalArgumentException exception) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage(), exception);
    }
  }
}
