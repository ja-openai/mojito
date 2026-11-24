package com.box.l10n.mojito.service.integrityconfig;

import com.box.l10n.mojito.entity.AssetIntegrityChecker;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.assetintegritychecker.AssetIntegrityCheckerRepository;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckerType;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryPage;
import com.box.l10n.mojito.service.integrityconfig.IntegrityCheckerConfigurationStore.StoredConfiguration;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.TranslationLocaleSettingsStore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IntegrityCheckerConfigurationService {
  private static final Pattern INVALID_EXTENSION = Pattern.compile("[.*?/\\\\\\s]");
  private final IntegrityCheckerConfigurationStore store;
  private final AssetIntegrityCheckerRepository legacy;
  private final RepositoryRepository repositories;
  private final TranslationLocaleSettingsStore settingsRevision;
  private final ConfigurationHistoryService history;

  public IntegrityCheckerConfigurationService(
      IntegrityCheckerConfigurationStore store,
      AssetIntegrityCheckerRepository legacy,
      RepositoryRepository repositories,
      TranslationLocaleSettingsStore settingsRevision,
      ConfigurationHistoryService history) {
    this.store = store;
    this.legacy = legacy;
    this.repositories = repositories;
    this.settingsRevision = settingsRevision;
    this.history = history;
  }

  public record Rule(String assetExtension, IntegrityCheckerType integrityCheckerType) {}

  public record Configuration(Long id, String name, List<Rule> rules, List<Long> repositoryIds) {}

  public record Catalog(
      List<Configuration> configurations, List<IntegrityCheckerType> checkerTypes) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record Settings(
      Long configurationId,
      String configurationName,
      List<Rule> localRules,
      List<Rule> effectiveRules) {}

  public record Selection(@JsonProperty(required = true) Long configurationId) {}

  @Transactional(readOnly = true)
  public Catalog catalog() {
    return new Catalog(
        store.list().stream().map(this::configuration).toList(),
        Arrays.asList(IntegrityCheckerType.values()));
  }

  @Transactional
  public Configuration create(String name, List<Rule> rules) {
    settingsRevision.watchLocaleTags();
    String normalizedName = validateName(name, null);
    List<Rule> normalizedRules = normalizeRules(rules);
    Long id = store.create(normalizedName, normalizedRules);
    Configuration result = new Configuration(id, normalizedName, normalizedRules, List.of());
    history.record(
        ConfigurationHistoryService.INTEGRITY_CONFIGURATION,
        id,
        "INTEGRITY_CONFIGURATION_CREATED",
        Map.of(),
        profileSnapshot(result));
    return result;
  }

  @Transactional
  public Configuration update(Long id, String name, List<Rule> rules) {
    settingsRevision.watchLocaleTags();
    StoredConfiguration before = requireConfiguration(id);
    String normalizedName = validateName(name, id);
    List<Rule> normalizedRules = normalizeRules(rules);
    List<Long> repositoryIds = store.repositoryIds(id);
    store.update(id, normalizedName, normalizedRules);
    Configuration result = new Configuration(id, normalizedName, normalizedRules, repositoryIds);
    history.record(
        ConfigurationHistoryService.INTEGRITY_CONFIGURATION,
        id,
        "INTEGRITY_CONFIGURATION_UPDATED",
        Map.of("name", before.name(), "rules", before.rules()),
        profileSnapshot(result));
    for (Long repositoryId : repositoryIds) {
      history.record(
          ConfigurationHistoryService.REPOSITORY,
          repositoryId,
          "INTEGRITY_CONFIGURATION_UPDATED",
          selectionSnapshot(id, before.name(), before.rules()),
          selectionSnapshot(id, normalizedName, normalizedRules));
    }
    return result;
  }

  @Transactional(readOnly = true)
  public Settings getSettings(Long repositoryId) throws RepositoryWithIdNotFoundException {
    Repository repository =
        repositories
            .findNoGraphById(repositoryId)
            .filter(value -> !Boolean.TRUE.equals(value.getDeleted()))
            .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
    List<Rule> localRules = fromLegacy(legacy.findByRepository(repository));
    Long id = store.assignment(repositoryId);
    if (id == null) return new Settings(null, null, localRules, localRules);
    StoredConfiguration selected = requireConfiguration(id);
    return new Settings(id, selected.name(), localRules, selected.rules());
  }

  /** Called by the atomic settings writer using the shared settings revision. */
  public Settings updateSelectionWithoutHistory(Long repositoryId, Selection selection)
      throws RepositoryWithIdNotFoundException {
    settingsRevision.watch();
    if (selection != null) {
      if (selection.configurationId() != null) requireConfiguration(selection.configurationId());
      store.assign(repositoryId, selection.configurationId());
    }
    return getSettings(repositoryId);
  }

  @Transactional(readOnly = true)
  public List<Rule> selectedRules(Long repositoryId) {
    Long id = store.assignment(repositoryId);
    return id == null ? null : requireConfiguration(id).rules();
  }

  @Transactional(readOnly = true)
  public Map<Long, List<Rule>> assignedRules(List<Long> repositoryIds) {
    return store.assignedRules(repositoryIds);
  }

  /** Legacy callers may keep unchanged rows, but cannot silently edit an inactive local list. */
  public void validateLegacyUpdate(Repository repository, Set<AssetIntegrityChecker> rules) {
    settingsRevision.watchLocaleTags();
    if (store.assignment(repository.getId()) != null
        && !fromLegacy(rules).equals(fromLegacy(legacy.findByRepository(repository))))
      throw new IllegalArgumentException(
          "This repository uses a named integrity checker configuration. Switch to repository rules before editing them.");
  }

  @Transactional(readOnly = true)
  public HistoryPage getHistory(Long id, Long beforeId) {
    requireConfiguration(id);
    return history.page(ConfigurationHistoryService.INTEGRITY_CONFIGURATION, id, beforeId);
  }

  public static Map<String, Object> snapshot(Settings settings) {
    return selectionSnapshot(
        settings.configurationId(), settings.configurationName(), settings.effectiveRules());
  }

  private static Map<String, Object> selectionSnapshot(Long id, String name, List<Rule> rules) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("integrityCheckerConfigurationId", id);
    snapshot.put("integrityCheckerConfigurationName", name);
    snapshot.put("integrityCheckerRules", rules);
    return snapshot;
  }

  private Map<String, Object> profileSnapshot(Configuration value) {
    return Map.of("name", value.name(), "rules", value.rules());
  }

  private Configuration configuration(StoredConfiguration stored) {
    return new Configuration(
        stored.id(), stored.name(), stored.rules(), store.repositoryIds(stored.id()));
  }

  private StoredConfiguration requireConfiguration(Long id) {
    if (id == null || id <= 0)
      throw new IllegalArgumentException("Integrity checker configuration ID must be positive");
    return store
        .find(id)
        .orElseThrow(
            () -> new IllegalArgumentException("Integrity checker configuration does not exist"));
  }

  private String validateName(String name, Long id) {
    if (name == null || name.isBlank() || name.trim().length() > 120)
      throw new IllegalArgumentException("Configuration name must contain 1 to 120 characters");
    String normalized = name.trim();
    if (store.list().stream()
        .anyMatch(
            value -> !Objects.equals(value.id(), id) && value.name().equalsIgnoreCase(normalized)))
      throw new IllegalArgumentException("Configuration name is already in use");
    return normalized;
  }

  public static List<Rule> fromLegacy(Collection<AssetIntegrityChecker> rules) {
    return rules.stream()
        .map(value -> new Rule(value.getAssetExtension(), value.getIntegrityCheckerType()))
        .distinct()
        .sorted(
            Comparator.comparing(Rule::assetExtension)
                .thenComparing(value -> value.integrityCheckerType().name()))
        .toList();
  }

  public static List<Rule> normalizeRules(List<Rule> rules) {
    if (rules == null || rules.size() > 500)
      throw new IllegalArgumentException("Provide at most 500 integrity checker rules");
    for (Rule rule : rules) {
      if (rule == null
          || rule.assetExtension() == null
          || rule.integrityCheckerType() == null
          || rule.assetExtension().length() > 255
          || !rule.assetExtension().equals(rule.assetExtension().trim())
          || INVALID_EXTENSION.matcher(rule.assetExtension()).find())
        throw new IllegalArgumentException(
            "Each rule requires an extension without dots, wildcards, slashes, or whitespace and a valid checker type; an empty extension matches extensionless assets");
    }
    return rules.stream()
        .distinct()
        .sorted(
            Comparator.comparing(Rule::assetExtension)
                .thenComparing(value -> value.integrityCheckerType().name()))
        .toList();
  }
}
