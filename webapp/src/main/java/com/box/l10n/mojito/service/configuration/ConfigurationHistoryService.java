package com.box.l10n.mojito.service.configuration;

import com.box.l10n.mojito.entity.ConfigurationHistory;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.security.AuditorAwareImpl;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConfigurationHistoryService {
  public static final String REPOSITORY = "REPOSITORY";
  public static final String TRANSLATION_LOCALES = "TRANSLATION_LOCALES";
  public static final String GENERATION_EXCLUSIONS = "GENERATION_EXCLUSIONS";
  public static final String INTEGRITY_CONFIGURATION = "INTEGRITY_CONFIGURATION";
  private static final Set<String> SCOPES =
      Set.of(REPOSITORY, TRANSLATION_LOCALES, GENERATION_EXCLUSIONS, INTEGRITY_CONFIGURATION);
  private static final int PAGE_SIZE = 20;

  private final ConfigurationHistoryRepository repository;
  private final ObjectMapper json;
  private final AuditorAwareImpl auditor;

  public ConfigurationHistoryService(
      ConfigurationHistoryRepository repository, ObjectMapper json, AuditorAwareImpl auditor) {
    this.repository = repository;
    this.json = json.copy().setSerializationInclusion(JsonInclude.Include.ALWAYS);
    this.auditor = auditor;
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record HistoryItem(
      Long id,
      String createdDate,
      String createdBy,
      String action,
      JsonNode before,
      JsonNode after) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record HistoryPage(List<HistoryItem> items, Long nextBeforeId) {}

  /** Callers pass only the small, typed settings snapshots exposed by their configuration API. */
  @Transactional(propagation = Propagation.MANDATORY)
  public void record(String scope, Long subjectId, String action, Object before, Object after) {
    validateScope(scope, subjectId);
    if (action == null || action.isBlank() || action.length() > 64) {
      throw new IllegalArgumentException(
          "Configuration history action must contain 1 to 64 characters");
    }
    JsonNode beforeNode = snapshot(before);
    JsonNode afterNode = snapshot(after);
    if (beforeNode.equals(afterNode)) return;
    User actor = auditor.getCurrentAuditor().orElse(null);
    repository.save(
        new ConfigurationHistory(
            scope,
            subjectId,
            action,
            beforeNode.toString(),
            afterNode.toString(),
            ZonedDateTime.now(ZoneOffset.UTC),
            actor == null ? null : actor.getId(),
            actor == null ? null : actor.getUsername()));
  }

  @Transactional(readOnly = true)
  public HistoryPage page(String scope, Long subjectId, Long beforeId) {
    validateScope(scope, subjectId);
    if (beforeId != null && beforeId <= 0) {
      throw new IllegalArgumentException("History cursor must be positive");
    }
    List<ConfigurationHistory> rows =
        repository.findPage(scope, subjectId, beforeId, PageRequest.of(0, PAGE_SIZE + 1));
    List<HistoryItem> items = rows.stream().limit(PAGE_SIZE).map(this::item).toList();
    Long nextBeforeId = rows.size() > PAGE_SIZE ? items.get(PAGE_SIZE - 1).id() : null;
    return new HistoryPage(items, nextBeforeId);
  }

  private JsonNode snapshot(Object value) {
    JsonNode node = json.valueToTree(value);
    if (!node.isObject())
      throw new IllegalArgumentException("Configuration snapshots must be objects");
    return node;
  }

  private HistoryItem item(ConfigurationHistory row) {
    try {
      return new HistoryItem(
          row.getId(),
          row.getCreatedDate().toInstant().toString(),
          row.getCreatedByUsername(),
          row.getAction(),
          json.readTree(row.getBeforeJson()),
          json.readTree(row.getAfterJson()));
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException(
          "Could not read configuration history " + row.getId(), exception);
    }
  }

  private void validateScope(String scope, Long subjectId) {
    if (scope == null || !SCOPES.contains(scope)) {
      throw new IllegalArgumentException("Unknown configuration history scope");
    }
    if ((REPOSITORY.equals(scope) || INTEGRITY_CONFIGURATION.equals(scope))
        ? subjectId == null || subjectId <= 0
        : subjectId != null) {
      throw new IllegalArgumentException(
          "A subject ID is required for repository and integrity configuration history");
    }
  }
}
