package com.box.l10n.mojito.service.oaitranslate;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Mode;
import com.box.l10n.mojito.entity.RepositoryAiTranslateRecommendation.Status;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import java.time.ZonedDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.stream.Collectors;
import org.quartz.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AiTranslateAutomationConfigService {

  private final AiTranslateAutomationConfigRepository repository;
  private final ObjectMapper objectMapper;
  private final RepositoryRepository repositoryRepository;
  private final LocaleService localeService;
  private final AiTranslateRecommendationService aiTranslateRecommendationService;
  private final RepositoryAiTranslateRecommendationRepository
      repositoryAiTranslateRecommendationRepository;

  public AiTranslateAutomationConfigService(
      AiTranslateAutomationConfigRepository repository,
      ObjectMapper objectMapper,
      RepositoryRepository repositoryRepository,
      LocaleService localeService,
      RepositoryAiTranslateRecommendationRepository repositoryAiTranslateRecommendationRepository,
      AiTranslateRecommendationService aiTranslateRecommendationService) {
    this.repository = repository;
    this.objectMapper = objectMapper;
    this.repositoryRepository = repositoryRepository;
    this.localeService = localeService;
    this.aiTranslateRecommendationService = aiTranslateRecommendationService;
    this.repositoryAiTranslateRecommendationRepository =
        repositoryAiTranslateRecommendationRepository;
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
      String relatedStringsType,
      Boolean recommendationsEnabled,
      Mode defaultRecommendationMode) {}

  public record Modes(String translateType, String relatedStringsType) {}

  private static Modes repositoryModes(
      RepositoryAiTranslateRecommendation row,
      Mode globalMode,
      String globalPrompt,
      String globalContext,
      String legacyContext) {
    Mode localMode = row == null ? Mode.INHERIT : row.getMode();
    Mode mode = RepositoryAiTranslateRecommendation.effectiveMode(row, globalMode);
    boolean useConfigured =
        mode == Mode.MANUAL
            || (mode == Mode.AUTO_WITH_HINT
                && (row == null || row.getStatus() != Status.CONFIDENT));

    if (useConfigured && localMode.hasConfiguredPair()) {
      return new Modes(row.getConfiguredTranslateType(), row.getConfiguredRelatedStringsType());
    }
    if (!useConfigured && row != null && row.getTranslateType() != null) {
      globalPrompt = row.getTranslateType();
      globalContext = row.getRelatedStringsType();
    }
    return new Modes(
        globalPrompt,
        legacyContext != null && !localMode.hasConfiguredPair() ? legacyContext : globalContext);
  }

  /**
   * Batch-load existing assessments, and only assess a missing default for runs that are scheduled.
   */
  public LongFunction<Modes> automationModes(Config config, Collection<Long> repositoryIds) {
    Map<Long, RepositoryAiTranslateRecommendation> rows =
        repositoryIds.isEmpty()
            ? Map.of()
            : repositoryAiTranslateRecommendationRepository.findAllById(repositoryIds).stream()
                .collect(
                    Collectors.toMap(
                        RepositoryAiTranslateRecommendation::getRepositoryId, Function.identity()));
    return id -> resolveRunModes(config, id, rows.get(id), null, null);
  }

  public Modes resolveModes(
      Config config, Repository repository, String requestedPrompt, String requestedContext) {
    String prompt =
        requestedPrompt == null || requestedPrompt.isBlank()
            ? null
            : AiTranslateType.fromString(requestedPrompt.trim()).name();
    String context =
        requestedContext == null || requestedContext.isBlank()
            ? null
            : AiTranslateRelatedStringsProvider.Type.fromString(requestedContext.trim()).name();
    if (prompt != null && context != null) {
      return new Modes(prompt, context);
    }
    Long id = repository == null ? null : repository.getId();
    var row =
        id == null ? null : repositoryAiTranslateRecommendationRepository.findById(id).orElse(null);
    return resolveRunModes(config, id, row, prompt, context);
  }

  private Modes resolveRunModes(
      Config config,
      Long id,
      RepositoryAiTranslateRecommendation row,
      String prompt,
      String context) {
    String legacyContext =
        id == null || config.relatedStringsTypeByRepositoryId() == null
            ? null
            : config.relatedStringsTypeByRepositoryId().get(id);
    boolean hasLegacyContext =
        legacyContext != null && (row == null || !row.getMode().hasConfiguredPair());
    boolean needsDefault = prompt == null || (context == null && !hasLegacyContext);
    if (needsDefault
        && id != null
        && RepositoryAiTranslateRecommendation.effectiveMode(
                row, config.defaultRecommendationMode())
            != Mode.MANUAL
        && (row == null || row.getStatus() == null)) {
      row = aiTranslateRecommendationService.assessOnFirstUse(id);
    }
    var defaults =
        repositoryModes(
            row,
            config.defaultRecommendationMode(),
            config.translateType(),
            config.relatedStringsType(),
            legacyContext);
    return new Modes(
        prompt == null ? defaults.translateType() : prompt,
        context == null ? defaults.relatedStringsType() : context);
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
        entity.getRelatedStringsType(),
        entity.isRecommendationsEnabled(),
        entity.getDefaultRecommendationMode());
  }

  /** Explicit requests, including NONE, take precedence over saved repository defaults. */
  public String resolveRelatedStringsType(String repositoryName, String requestedType) {
    if (requestedType != null && !requestedType.isBlank()) {
      return AiTranslateRelatedStringsProvider.Type.fromString(requestedType.trim()).name();
    }
    Repository repository = repositoryRepository.findByName(repositoryName);
    var config = getConfig();
    return resolveModes(config, repository, config.translateType(), null).relatedStringsType();
  }

  public record RecommendationPreference(
      Mode recommendationMode,
      String configuredTranslateType,
      String configuredRelatedStringsType) {
    public static RecommendationPreference from(Mode mode, String prompt, String context) {
      return mode == null && prompt == null && context == null
          ? null
          : new RecommendationPreference(mode, prompt, context);
    }

    public RecommendationPreference {
      if (recommendationMode == null)
        throw new IllegalArgumentException("A recommendation mode is required");
      if (!recommendationMode.hasConfiguredPair()) {
        if (configuredTranslateType != null || configuredRelatedStringsType != null)
          throw new IllegalArgumentException(
              "Choose a prompt and context only for Auto with a hint or Manual");
      } else {
        if (configuredTranslateType == null
            || configuredRelatedStringsType == null
            || configuredTranslateType.isBlank()
            || configuredRelatedStringsType.isBlank()) {
          throw new IllegalArgumentException(
              "Choose both a translation prompt and related strings");
        }
        configuredTranslateType = automationTranslateType(configuredTranslateType);
        configuredRelatedStringsType =
            AiTranslateRelatedStringsProvider.Type.fromString(configuredRelatedStringsType.trim())
                .name();
      }
    }
  }

  private static String automationTranslateType(String value) {
    var type = AiTranslateType.fromString(value.trim());
    if (type != AiTranslateType.TARGET_ONLY_NEW
        && type != AiTranslateType.TARGET_ONLY_DOCUMENT_V1) {
      throw new IllegalArgumentException("Unsupported automation translation type: " + type.name());
    }
    return type.name();
  }

  public record RepositoryContext(
      String overrideMode,
      String defaultMode,
      Mode recommendationMode,
      String configuredTranslateType,
      String configuredRelatedStringsType,
      Status recommendationStatus,
      String recommendedTranslateType,
      String recommendedRelatedStringsType,
      String effectiveTranslateType,
      String effectiveRelatedStringsType,
      Mode defaultRecommendationMode,
      Mode effectiveRecommendationMode) {}

  private RepositoryContext repositoryContext(
      AiTranslateAutomationConfigEntity entity,
      String legacyContext,
      RepositoryAiTranslateRecommendation row) {
    var effective =
        repositoryModes(
            row,
            entity.getDefaultRecommendationMode(),
            Objects.requireNonNullElse(
                entity.getTranslateType(), AiTranslateDefaults.TRANSLATE_TYPE),
            entity.getRelatedStringsType(),
            legacyContext);
    return new RepositoryContext(
        row == null || !row.getMode().hasConfiguredPair() ? legacyContext : null,
        entity.getRelatedStringsType(),
        row == null ? Mode.INHERIT : row.getMode(),
        row == null ? null : row.getConfiguredTranslateType(),
        row == null ? null : row.getConfiguredRelatedStringsType(),
        row == null ? null : row.getStatus(),
        row == null ? null : row.getTranslateType(),
        row == null ? null : row.getRelatedStringsType(),
        effective.translateType(),
        effective.relatedStringsType(),
        entity.getDefaultRecommendationMode(),
        RepositoryAiTranslateRecommendation.effectiveMode(
            row, entity.getDefaultRecommendationMode()));
  }

  public RepositoryContext getRepositoryContext(long repositoryId)
      throws RepositoryWithIdNotFoundException {
    requireActiveRepository(repositoryId);
    var entity = getSettingsRow();
    return repositoryContext(
        entity,
        decodeRelatedStringsTypes(entity.getRelatedStringsTypeByRepositoryIdJson())
            .get(repositoryId),
        repositoryAiTranslateRecommendationRepository.findById(repositoryId).orElse(null));
  }

  @Transactional
  public RepositoryAiTranslateRecommendation saveRepositoryRecommendationPreference(
      long repositoryId, RecommendationPreference preference) {
    var row = repositoryAiTranslateRecommendationRepository.findById(repositoryId).orElse(null);
    if (row == null) {
      if (preference.recommendationMode() == Mode.INHERIT) return null;
      row = new RepositoryAiTranslateRecommendation(repositoryId);
    }
    row.configure(
        preference.recommendationMode(),
        preference.configuredTranslateType(),
        preference.configuredRelatedStringsType());
    return repositoryAiTranslateRecommendationRepository.save(row);
  }

  @Transactional
  public RepositoryContext updateRepositoryContextOverride(
      long repositoryId, String overrideMode, RecommendationPreference preference)
      throws RepositoryWithIdNotFoundException {
    requireActiveRepository(repositoryId);
    String mode =
        overrideMode == null
            ? null
            : AiTranslateRelatedStringsProvider.Type.fromString(overrideMode.trim()).name();
    var row =
        preference == null
            ? repositoryAiTranslateRecommendationRepository.findById(repositoryId).orElse(null)
            : saveRepositoryRecommendationPreference(repositoryId, preference);
    if (mode != null && row != null && row.getMode().hasConfiguredPair()) {
      throw new IllegalArgumentException(
          "A separate repository context override requires Auto or Inherit");
    }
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
    return repositoryContext(entity, mode, row);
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
    if (config.defaultRecommendationMode() == Mode.INHERIT) {
      throw new IllegalArgumentException("The global translation mode cannot inherit");
    }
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
      entity.setTranslateType(automationTranslateType(config.translateType()));
    }
    if (config.relatedStringsType() != null) {
      entity.setRelatedStringsType(
          AiTranslateRelatedStringsProvider.Type.fromString(config.relatedStringsType().trim())
              .name());
    }
    if (config.defaultRecommendationMode() != null) {
      entity.setDefaultRecommendationMode(config.defaultRecommendationMode());
    }
    if (config.recommendationsEnabled() != null) {
      entity.setRecommendationsEnabled(config.recommendationsEnabled());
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
        entity.getRelatedStringsType(),
        entity.isRecommendationsEnabled(),
        entity.getDefaultRecommendationMode());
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
