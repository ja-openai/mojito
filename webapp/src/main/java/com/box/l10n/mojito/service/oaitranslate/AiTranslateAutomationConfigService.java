package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import org.quartz.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AiTranslateAutomationConfigService {

  private final AiTranslateAutomationConfigRepository repository;
  private final ObjectMapper objectMapper;
  private final RepositoryRepository repositoryRepository;
  private final LocaleService localeService;

  public AiTranslateAutomationConfigService(
      AiTranslateAutomationConfigRepository repository,
      ObjectMapper objectMapper,
      RepositoryRepository repositoryRepository,
      LocaleService localeService) {
    this.repository = repository;
    this.objectMapper = objectMapper;
    this.repositoryRepository = repositoryRepository;
    this.localeService = localeService;
  }

  public record Config(
      boolean enabled,
      List<Long> repositoryIds,
      List<Long> excludedRepositoryIds,
      int sourceTextMaxCountPerLocale,
      String cronExpression,
      Map<Long, List<String>> excludedLocaleTagsByRepositoryId,
      Map<Long, String> relatedStringsTypeByRepositoryId,
      String translateType,
      String relatedStringsType) {

    public String resolveRelatedStringsType(Repository repository, String requestedType) {
      if (requestedType != null && !requestedType.isBlank()) {
        return AiTranslateRelatedStringsProvider.Type.fromString(requestedType.trim()).name();
      }
      return repository == null || relatedStringsTypeByRepositoryId == null
          ? relatedStringsType
          : relatedStringsTypeByRepositoryId.getOrDefault(repository.getId(), relatedStringsType);
    }
  }

  public Config getConfig() {
    AiTranslateAutomationConfigEntity entity = getSettingsRow();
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
        decodeRelatedStringsTypes(entity.getRelatedStringsTypeByRepositoryIdJson()),
        Objects.requireNonNullElse(entity.getTranslateType(), AiTranslateDefaults.TRANSLATE_TYPE),
        entity.getRelatedStringsType());
  }

  /** Explicit requests, including NONE, take precedence over saved repository defaults. */
  public String resolveRelatedStringsType(String repositoryName, String requestedType) {
    if (requestedType != null && !requestedType.isBlank()) {
      return AiTranslateRelatedStringsProvider.Type.fromString(requestedType.trim()).name();
    }
    Repository repository = repositoryRepository.findByName(repositoryName);
    return getConfig().resolveRelatedStringsType(repository, null);
  }

  public record RepositoryContext(String overrideMode, String defaultMode) {}

  public RepositoryContext getRepositoryContext(long repositoryId)
      throws RepositoryWithIdNotFoundException {
    requireActiveRepository(repositoryId);
    AiTranslateAutomationConfigEntity entity = getSettingsRow();
    return new RepositoryContext(
        decodeRelatedStringsTypes(entity.getRelatedStringsTypeByRepositoryIdJson())
            .get(repositoryId),
        entity.getRelatedStringsType());
  }

  @Transactional
  public RepositoryContext updateRepositoryContextOverride(long repositoryId, String overrideMode)
      throws RepositoryWithIdNotFoundException {
    requireActiveRepository(repositoryId);
    String mode =
        overrideMode == null
            ? null
            : AiTranslateRelatedStringsProvider.Type.fromString(overrideMode.trim()).name();
    AiTranslateAutomationConfigEntity entity = getSettingsRow();
    Map<Long, String> overrides =
        new TreeMap<>(decodeRelatedStringsTypes(entity.getRelatedStringsTypeByRepositoryIdJson()));
    String current = overrides.get(repositoryId);
    if (!Objects.equals(current, mode)) {
      if (mode == null) overrides.remove(repositoryId);
      else overrides.put(repositoryId, mode);
      entity.setRelatedStringsTypeByRepositoryIdJson(
          objectMapper.writeValueAsStringUnchecked(overrides));
      repository.save(entity);
    }
    return new RepositoryContext(mode, entity.getRelatedStringsType());
  }

  private void requireActiveRepository(long repositoryId) throws RepositoryWithIdNotFoundException {
    repositoryRepository
        .findNoGraphById(repositoryId)
        .filter(repo -> !Boolean.TRUE.equals(repo.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
  }

  public ZonedDateTime getLastModifiedDate() {
    return getSettingsRow().getLastModifiedDate();
  }

  private AiTranslateAutomationConfigEntity getSettingsRow() {
    return Objects.requireNonNull(
        repository.findFirstByOrderByIdAsc(),
        "AI translation automation settings have not been initialized");
  }

  @Transactional
  public Config updateConfig(Config config) {
    AiTranslateAutomationConfigEntity entity = getSettingsRow();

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
    Map<Long, String> normalizedRelatedStringsTypes =
        config.relatedStringsTypeByRepositoryId() == null
            ? savedRelatedStringsTypes
            : normalizeRelatedStringsTypes(
                config.relatedStringsTypeByRepositoryId(), savedRelatedStringsTypes);
    if (config.translateType() != null) {
      AiTranslateType type = AiTranslateType.fromString(config.translateType().trim());
      if (type != AiTranslateType.TARGET_ONLY_NEW
          && type != AiTranslateType.TARGET_ONLY_DOCUMENT_V1) {
        throw new IllegalArgumentException(
            "Unsupported automation translation type: " + type.name());
      }
      entity.setTranslateType(type.name());
    }
    if (config.relatedStringsType() != null) {
      entity.setRelatedStringsType(
          AiTranslateRelatedStringsProvider.Type.fromString(config.relatedStringsType().trim())
              .name());
    }
    entity.setEnabled(config.enabled());
    entity.setRepositoryIdsJson(objectMapper.writeValueAsStringUnchecked(normalizedRepositoryIds));
    entity.setExcludedRepositoryIdsJson(
        objectMapper.writeValueAsStringUnchecked(normalizedExcludedRepositoryIds));
    entity.setExcludedLocaleTagsByRepositoryIdJson(
        objectMapper.writeValueAsStringUnchecked(normalizedLocaleExclusions));
    entity.setRelatedStringsTypeByRepositoryIdJson(
        objectMapper.writeValueAsStringUnchecked(normalizedRelatedStringsTypes));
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
        normalizedRelatedStringsTypes,
        Objects.requireNonNullElse(entity.getTranslateType(), AiTranslateDefaults.TRANSLATE_TYPE),
        entity.getRelatedStringsType());
  }

  private Map<Long, String> decodeRelatedStringsTypes(String json) {
    if (json == null || json.isBlank()) {
      return Map.of();
    }
    return objectMapper.readValueUnchecked(json, new TypeReference<Map<Long, String>>() {});
  }

  private Map<Long, String> normalizeRelatedStringsTypes(
      Map<Long, String> relatedStringsTypeByRepositoryId,
      Map<Long, String> savedRelatedStringsTypes) {
    Map<Long, String> normalized = new TreeMap<>();
    for (var entry : relatedStringsTypeByRepositoryId.entrySet()) {
      Long repositoryId = entry.getKey();
      String type = entry.getValue();
      if (type == null || type.isBlank()) {
        throw new IllegalArgumentException(
            "Related strings mode is required for repository " + repositoryId);
      }
      String normalizedType = AiTranslateRelatedStringsProvider.Type.fromString(type.trim()).name();
      // Preserve unchanged rules even if their repository was deleted since the config was saved.
      if (repositoryId == null
          || (!normalizedType.equals(savedRelatedStringsTypes.get(repositoryId))
              && repositoryRepository
                  .findNoGraphById(repositoryId)
                  .filter(repo -> !Boolean.TRUE.equals(repo.getDeleted()))
                  .isEmpty())) {
        throw new IllegalArgumentException("Repository not found: " + repositoryId);
      }
      normalized.put(repositoryId, normalizedType);
    }
    return normalized;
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
