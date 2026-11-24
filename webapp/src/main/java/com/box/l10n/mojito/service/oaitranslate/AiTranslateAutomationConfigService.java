package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.repository.TranslationLocaleSettingsStore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import org.quartz.CronExpression;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AiTranslateAutomationConfigService {

  private final AiTranslateAutomationConfigRepository repository;
  private final ObjectMapper objectMapper;
  private final RepositoryRepository repositoryRepository;
  private final LocaleService localeService;
  private final AiTranslateConfigurationProperties aiTranslateConfigurationProperties;
  @Autowired private TranslationLocaleSettingsStore translationLocaleSettings;
  @Autowired private ConfigurationHistoryService history;

  public AiTranslateAutomationConfigService(
      AiTranslateAutomationConfigRepository repository,
      ObjectMapper objectMapper,
      RepositoryRepository repositoryRepository,
      LocaleService localeService,
      AiTranslateConfigurationProperties aiTranslateConfigurationProperties) {
    this.repository = repository;
    this.objectMapper = objectMapper;
    this.repositoryRepository = repositoryRepository;
    this.localeService = localeService;
    this.aiTranslateConfigurationProperties = aiTranslateConfigurationProperties;
  }

  public record Config(
      boolean enabled,
      List<Long> repositoryIds,
      List<Long> excludedRepositoryIds,
      int sourceTextMaxCountPerLocale,
      String cronExpression,
      Map<Long, List<String>> excludedLocaleTagsByRepositoryId,
      Map<Long, String> relatedStringsTypeByRepositoryId) {
    public Config(
        boolean enabled,
        List<Long> repositoryIds,
        List<Long> excludedRepositoryIds,
        int sourceTextMaxCountPerLocale,
        String cronExpression,
        Map<Long, List<String>> excludedLocaleTagsByRepositoryId) {
      this(
          enabled,
          repositoryIds,
          excludedRepositoryIds,
          sourceTextMaxCountPerLocale,
          cronExpression,
          excludedLocaleTagsByRepositoryId,
          null);
    }
  }

  @Transactional(readOnly = true)
  public Config getConfig() {
    AiTranslateAutomationConfigEntity entity = getSingleton(false);

    List<Long> repositoryIds = decodeRepositoryIds(entity.getRepositoryIdsJson());
    return new Config(
        entity.isEnabled(),
        repositoryIds,
        repositoryIds.isEmpty()
            ? decodeRepositoryIds(entity.getExcludedRepositoryIdsJson())
            : List.of(),
        normalizeSourceTextMaxCountPerLocale(entity.getSourceTextMaxCountPerLocale()),
        sanitizeStoredCronExpression(entity.getCronExpression()),
        decodeLocaleExclusions(entity.getExcludedLocaleTagsByRepositoryIdJson()),
        decodeRelatedStringsTypes(entity.getRelatedStringsTypeByRepositoryIdJson()));
  }

  /** Explicit requests, including NONE, take precedence over saved repository defaults. */
  public String resolveRelatedStringsType(String repositoryName, String requestedType) {
    if (requestedType != null && !requestedType.isBlank()) {
      return aiTranslateConfigurationProperties.resolveRelatedStringsType(
          repositoryName, requestedType);
    }
    Repository repository = repositoryRepository.findByName(repositoryName);
    return repository == null
        ? aiTranslateConfigurationProperties.resolveRelatedStringsType(repositoryName, null)
        : resolveRelatedStringsType(getConfig(), repository, null);
  }

  /** Resolves against the same saved configuration snapshot used for an automation sweep. */
  public String resolveRelatedStringsType(
      Config config, Repository repository, String requestedType) {
    if (requestedType != null && !requestedType.isBlank()) {
      return aiTranslateConfigurationProperties.resolveRelatedStringsType(
          repository.getName(), requestedType);
    }
    String savedType =
        config.relatedStringsTypeByRepositoryId() == null
            ? null
            : config.relatedStringsTypeByRepositoryId().get(repository.getId());
    return aiTranslateConfigurationProperties.resolveRelatedStringsType(
        repository.getName(), savedType);
  }

  @Transactional(readOnly = true)
  public ZonedDateTime getLastModifiedDate() {
    return getSingleton(false).getLastModifiedDate();
  }

  public enum ContextSource {
    REPOSITORY,
    DEPLOYMENT,
    DEFAULT
  }

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record RepositoryContext(
      String overrideMode,
      String fallbackMode,
      ContextSource fallbackSource,
      String effectiveMode,
      ContextSource effectiveSource) {}

  @Transactional(readOnly = true)
  public RepositoryContext getRepositoryContext(Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    Repository selectedRepository = getRepository(repositoryId);
    String overrideMode =
        decodeRelatedStringsTypes(getSingleton(false).getRelatedStringsTypeByRepositoryIdJson())
            .get(repositoryId);
    return describeRepositoryContext(selectedRepository, overrideMode);
  }

  @Transactional
  public RepositoryContext updateRepositoryContext(Long repositoryId, String overrideMode)
      throws RepositoryWithIdNotFoundException {
    return updateRepositoryContext(repositoryId, overrideMode, true);
  }

  /** Used by the atomic settings facade, which owns the combined history entry. */
  @Transactional
  public RepositoryContext updateRepositoryContextWithoutHistory(
      Long repositoryId, String overrideMode) throws RepositoryWithIdNotFoundException {
    return updateRepositoryContext(repositoryId, overrideMode, false);
  }

  @Transactional
  public void prepareForRepositorySettings() {
    getSingleton(true);
  }

  private RepositoryContext updateRepositoryContext(
      Long repositoryId, String overrideMode, boolean recordHistory)
      throws RepositoryWithIdNotFoundException {
    translationLocaleSettings.watchLocaleTags();
    var selected = repositoryRepository.findNoGraphById(repositoryId);
    selected.ifPresent(translationLocaleSettings::refreshForWrite);
    Repository selectedRepository =
        selected
            .filter(value -> !Boolean.TRUE.equals(value.getDeleted()))
            .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
    String normalizedMode =
        overrideMode == null
            ? null
            : AiTranslateRelatedStringsProvider.Type.fromString(overrideMode.trim()).name();
    AiTranslateAutomationConfigEntity entity = getSingleton(true);
    Map<Long, String> contextModes =
        new TreeMap<>(decodeRelatedStringsTypes(entity.getRelatedStringsTypeByRepositoryIdJson()));
    String previousMode = contextModes.get(repositoryId);
    if (!Objects.equals(contextModes.get(repositoryId), normalizedMode)) {
      if (normalizedMode == null) {
        contextModes.remove(repositoryId);
      } else {
        contextModes.put(repositoryId, normalizedMode);
      }
      entity.setRelatedStringsTypeByRepositoryIdJson(
          objectMapper.writeValueAsStringUnchecked(contextModes));
      // Keep the existing scheduling eligibility signal when a repository default changes.
      entity.setLastModifiedDate(ZonedDateTime.now());
      repository.save(entity);
    }
    if (recordHistory)
      history.record(
          "REPOSITORY",
          repositoryId,
          "TRANSLATION_CONTEXT_UPDATED",
          Collections.singletonMap("contextMode", previousMode),
          Collections.singletonMap("contextMode", normalizedMode));
    return describeRepositoryContext(selectedRepository, normalizedMode);
  }

  private RepositoryContext describeRepositoryContext(
      Repository selectedRepository, String overrideMode) {
    String fallbackMode =
        aiTranslateConfigurationProperties.resolveRelatedStringsType(
            selectedRepository.getName(), null);
    ContextSource fallbackSource =
        aiTranslateConfigurationProperties
                .getRelatedStringsTypeByRepository()
                .containsKey(selectedRepository.getName())
            ? ContextSource.DEPLOYMENT
            : ContextSource.DEFAULT;
    return new RepositoryContext(
        overrideMode,
        fallbackMode,
        fallbackSource,
        overrideMode == null ? fallbackMode : overrideMode,
        overrideMode == null ? fallbackSource : ContextSource.REPOSITORY);
  }

  private Repository getRepository(Long repositoryId) throws RepositoryWithIdNotFoundException {
    return repositoryRepository
        .findNoGraphById(repositoryId)
        .filter(selectedRepository -> !Boolean.TRUE.equals(selectedRepository.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
  }

  private AiTranslateAutomationConfigEntity getSingleton(boolean forUpdate) {
    if (forUpdate) translationLocaleSettings.watch();
    List<AiTranslateAutomationConfigEntity> configs = repository.findAllByOrderByIdAsc();
    if (configs.size() != 1) {
      throw new IllegalStateException(
          "Expected exactly one AI translation automation configuration row, found "
              + configs.size()
              + ". Apply the configuration seed migration or repair duplicate rows.");
    }
    var entity = configs.get(0);
    if (forUpdate) translationLocaleSettings.refreshForWrite(entity);
    return entity;
  }

  @Transactional
  public Config updateConfig(Config config) {
    AiTranslateAutomationConfigEntity entity = getSingleton(true);

    List<Long> normalizedRepositoryIds = normalizeRepositoryIds(config.repositoryIds());
    List<Long> normalizedExcludedRepositoryIds =
        normalizedRepositoryIds.isEmpty()
            ? normalizeRepositoryIds(config.excludedRepositoryIds())
            : List.of();
    Map<Long, List<String>> savedLocaleExclusions =
        decodeLocaleExclusions(entity.getExcludedLocaleTagsByRepositoryIdJson());
    Map<Long, List<String>> normalizedLocaleExclusions =
        config.excludedLocaleTagsByRepositoryId() == null
            ? savedLocaleExclusions
            : normalizeLocaleExclusions(
                config.excludedLocaleTagsByRepositoryId(), savedLocaleExclusions);
    Map<Long, String> savedRelatedStringsTypes =
        decodeRelatedStringsTypes(entity.getRelatedStringsTypeByRepositoryIdJson());
    if (config.relatedStringsTypeByRepositoryId() != null
        && !config.relatedStringsTypeByRepositoryId().equals(savedRelatedStringsTypes)) {
      throw new RepositoryTranslationContextConflictException();
    }
    entity.setEnabled(config.enabled());
    entity.setRepositoryIdsJson(objectMapper.writeValueAsStringUnchecked(normalizedRepositoryIds));
    entity.setExcludedRepositoryIdsJson(
        objectMapper.writeValueAsStringUnchecked(normalizedExcludedRepositoryIds));
    entity.setExcludedLocaleTagsByRepositoryIdJson(
        objectMapper.writeValueAsStringUnchecked(normalizedLocaleExclusions));
    entity.setSourceTextMaxCountPerLocale(
        normalizeSourceTextMaxCountPerLocale(config.sourceTextMaxCountPerLocale()));
    entity.setCronExpression(normalizeCronExpression(config.cronExpression()));
    repository.save(entity);

    return new Config(
        entity.isEnabled(),
        normalizedRepositoryIds,
        normalizedExcludedRepositoryIds,
        entity.getSourceTextMaxCountPerLocale(),
        entity.getCronExpression(),
        normalizedLocaleExclusions,
        savedRelatedStringsTypes);
  }

  /** Reconsider untranslated backlog after target membership changes without editing policy. */
  @Transactional
  public void markTranslationLocalesChanged() {
    translationLocaleSettings.watch();
    List<AiTranslateAutomationConfigEntity> configs = repository.findAllByOrderByIdAsc();
    // Embedded installations can use repository locales without configuring automation.
    if (configs.isEmpty()) return;
    if (configs.size() != 1) {
      throw new IllegalStateException("Expected one AI translation automation configuration row");
    }
    AiTranslateAutomationConfigEntity entity = configs.get(0);
    translationLocaleSettings.refreshForWrite(entity);
    entity.setLastModifiedDate(ZonedDateTime.now());
    repository.save(entity);
  }

  private Map<Long, String> decodeRelatedStringsTypes(String json) {
    if (json == null || json.isBlank()) {
      return Map.of();
    }
    return objectMapper.readValueUnchecked(json, new TypeReference<Map<Long, String>>() {});
  }

  private Map<Long, List<String>> decodeLocaleExclusions(String json) {
    if (json == null || json.isBlank()) {
      return Map.of();
    }
    return objectMapper.readValueUnchecked(json, new TypeReference<Map<Long, List<String>>>() {});
  }

  private Map<Long, List<String>> normalizeLocaleExclusions(
      Map<Long, List<String>> excludedLocaleTagsByRepositoryId,
      Map<Long, List<String>> savedLocaleExclusions) {
    Map<Long, List<String>> normalized = new TreeMap<>();
    for (var entry : excludedLocaleTagsByRepositoryId.entrySet()) {
      Long repositoryId = entry.getKey();
      // Preserve unchanged rules even if their repository was deleted since the config was saved.
      if (entry.getValue() != null
          && entry.getValue().equals(savedLocaleExclusions.get(repositoryId))) {
        normalized.put(repositoryId, entry.getValue());
        continue;
      }
      if (repositoryId == null
          || repositoryRepository
              .findNoGraphById(repositoryId)
              .filter(repo -> !Boolean.TRUE.equals(repo.getDeleted()))
              .isEmpty()) {
        throw new IllegalArgumentException("Repository not found: " + repositoryId);
      }
      if (entry.getValue() == null) {
        throw new IllegalArgumentException(
            "Excluded locale tags are required for repository " + repositoryId);
      }
      TreeSet<String> localeTags = new TreeSet<>();
      for (String localeTag : entry.getValue()) {
        if (localeTag == null || localeTag.isBlank()) {
          throw new IllegalArgumentException("Excluded locale tags must not be blank");
        }
        Locale locale = localeService.findByBcp47Tag(localeTag.trim());
        if (locale == null) {
          throw new IllegalArgumentException("Unknown locale tag: " + localeTag.trim());
        }
        localeTags.add(locale.getBcp47Tag());
      }
      if (!localeTags.isEmpty()) {
        normalized.put(repositoryId, List.copyOf(localeTags));
      }
    }
    return normalized;
  }

  private List<Long> decodeRepositoryIds(String repositoryIdsJson) {
    if (repositoryIdsJson == null || repositoryIdsJson.isBlank()) {
      return List.of();
    }

    Long[] parsed = objectMapper.readValueUnchecked(repositoryIdsJson, Long[].class);
    return normalizeRepositoryIds(List.of(parsed));
  }

  private List<Long> normalizeRepositoryIds(List<Long> repositoryIds) {
    if (repositoryIds == null || repositoryIds.isEmpty()) {
      return List.of();
    }

    return repositoryIds.stream()
        .filter(Objects::nonNull)
        .distinct()
        .sorted(Comparator.naturalOrder())
        .toList();
  }

  private int normalizeSourceTextMaxCountPerLocale(int sourceTextMaxCountPerLocale) {
    return Math.max(1, sourceTextMaxCountPerLocale);
  }

  private String normalizeCronExpression(String cronExpression) {
    if (cronExpression == null) {
      return null;
    }

    String trimmed = cronExpression.trim();
    if (trimmed.isEmpty()) {
      return null;
    }
    if (!CronExpression.isValidExpression(trimmed)) {
      throw new IllegalArgumentException("Invalid cron expression");
    }
    return trimmed;
  }

  private String sanitizeStoredCronExpression(String cronExpression) {
    if (cronExpression == null) {
      return null;
    }

    String trimmed = cronExpression.trim();
    if (trimmed.isEmpty()) {
      return null;
    }

    return trimmed;
  }
}
