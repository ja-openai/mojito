package com.box.l10n.mojito.service.configuration;

import com.box.l10n.mojito.entity.AiTranslateAutomationConfigEntity;
import com.box.l10n.mojito.entity.GlobalSettings;
import com.box.l10n.mojito.entity.IntegrityCheckerConfiguration;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryGenerationSettings;
import com.box.l10n.mojito.entity.RepositoryIntegrityConfiguration;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigRepository;
import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.persistence.EntityManager;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import org.hibernate.envers.AuditReader;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.DefaultRevisionEntity;
import org.hibernate.envers.RevisionType;
import org.hibernate.envers.query.AuditEntity;
import org.hibernate.envers.query.criteria.AuditCriterion;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ConfigurationHistoryService {
  private static final int PAGE_SIZE = 20;

  private final EntityManager entityManager;
  private final AiTranslateAutomationConfigRepository aiTranslateAutomationConfigRepository;
  private final ObjectMapper objectMapper;

  public ConfigurationHistoryService(
      EntityManager entityManager,
      AiTranslateAutomationConfigRepository aiTranslateAutomationConfigRepository,
      ObjectMapper objectMapper) {
    this.entityManager = entityManager;
    this.aiTranslateAutomationConfigRepository = aiTranslateAutomationConfigRepository;
    this.objectMapper = objectMapper;
  }

  public enum Scope {
    REPOSITORY,
    TRANSLATION_LOCALES,
    GENERATION_EXCLUSIONS
  }

  public record HistoryItem(
      Long id,
      String createdDate,
      @JsonInclude(content = JsonInclude.Include.ALWAYS) Map<String, Object> before,
      @JsonInclude(content = JsonInclude.Include.ALWAYS) Map<String, Object> after) {}

  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record HistoryPage(List<HistoryItem> items, Long nextBeforeId) {}

  @Transactional(readOnly = true)
  public HistoryPage checkerConfigurationHistory(long id, Long beforeId) {
    var changes = new RevisionPage(AuditReaderFactory.get(entityManager), 0, beforeId);
    changes.read(
        IntegrityCheckerConfiguration.class,
        AuditEntity.id().eq(id),
        Map.of(
            "name",
            IntegrityCheckerConfiguration::getName,
            "rules",
            IntegrityCheckerConfiguration::getRules));
    return changes.page();
  }

  @Transactional(readOnly = true)
  public HistoryPage page(Scope scope, Long repositoryId, Long beforeId) {
    AuditReader reader = AuditReaderFactory.get(entityManager);
    // V135 seeds global history. V138 seeds repository settings and the AI configuration together.
    Class<?> baselineEntity =
        scope == Scope.REPOSITORY ? AiTranslateAutomationConfigEntity.class : GlobalSettings.class;
    Number baseline =
        (Number)
            reader
                .createQuery()
                .forRevisionsOfEntity(baselineEntity, false, true)
                .addProjection(AuditEntity.revisionNumber().min())
                .getSingleResult();
    if (baseline == null) return new HistoryPage(List.of(), null);

    var changes = new RevisionPage(reader, baseline.intValue(), beforeId);
    switch (scope) {
      case TRANSLATION_LOCALES ->
          changes.read(
              GlobalSettings.class,
              changedGlobalProperty("translationTargetLocaleTags"),
              "targetLocaleTags",
              GlobalSettings::getTranslationTargetLocaleTags);
      case GENERATION_EXCLUSIONS ->
          changes.read(
              GlobalSettings.class,
              changedGlobalProperty("generationExcludedLocaleTags"),
              "generationExcludedLocaleTags",
              GlobalSettings::getGenerationExcludedLocaleTags);
      case REPOSITORY -> {
        changes.read(
            Repository.class,
            AuditEntity.id().eq(repositoryId),
            "targetLocaleTags",
            this::targetLocaleTags);
        changes.read(
            RepositoryGenerationSettings.class,
            AuditEntity.id().eq(repositoryId),
            "generationExcludedLocaleTags",
            RepositoryGenerationSettings::getExcludedLocaleTags);
        changes.read(
            RepositoryIntegrityConfiguration.class,
            AuditEntity.id().eq(repositoryId),
            "integrityConfigurationId",
            assignment ->
                assignment.getConfiguration() == null
                    ? null
                    : assignment.getConfiguration().getId());
        var config = aiTranslateAutomationConfigRepository.findFirstByOrderByIdAsc();
        if (config != null) {
          changes.read(
              AiTranslateAutomationConfigEntity.class,
              AuditEntity.id().eq(config.getId()),
              "contextMode",
              settings -> contextMode(settings, repositoryId));
        }
      }
    }
    return changes.page();
  }

  // An overlapping save of the other global field can contain a stale copy of this one.
  private AuditCriterion changedGlobalProperty(String property) {
    return AuditEntity.and(
        AuditEntity.id().eq(GlobalSettings.ID), AuditEntity.property(property).hasChanged());
  }

  private List<String> targetLocaleTags(Repository repository) {
    if (!repository.overridesTargetLocales()) return null;
    return repository.getRepositoryLocales().stream()
        .filter(locale -> locale.getParentLocale() != null)
        .map(locale -> locale.getLocale().getBcp47Tag())
        .sorted()
        .toList();
  }

  private String contextMode(AiTranslateAutomationConfigEntity config, Long repositoryId) {
    String json = config.getRelatedStringsTypeByRepositoryIdJson();
    if (json == null || json.isBlank()) return null;
    return objectMapper.readTreeUnchecked(json).path(repositoryId.toString()).asText(null);
  }

  private static class RevisionPage {
    private final AuditReader reader;
    private final int baseline;
    private final Long beforeId;
    private final NavigableMap<Long, HistoryItem> changes =
        new TreeMap<>(Comparator.reverseOrder());

    private RevisionPage(AuditReader reader, int baseline, Long beforeId) {
      this.reader = reader;
      this.baseline = baseline;
      this.beforeId = beforeId;
    }

    private <T> void read(
        Class<T> entity, AuditCriterion revisions, String field, Function<T, ?> value) {
      read(entity, revisions, Map.of(field, value));
    }

    private <T> void read(
        Class<T> entity, AuditCriterion revisions, Map<String, Function<T, ?>> fields) {
      Long cursor = beforeId;
      while (true) {
        var query =
            reader
                .createQuery()
                .forRevisionsOfEntity(entity, false, true)
                .add(revisions)
                .addOrder(AuditEntity.revisionNumber().desc());
        if (cursor != null && cursor <= Integer.MAX_VALUE) {
          query.add(AuditEntity.revisionNumber().lt(cursor.intValue()));
        }
        // Keep one older row to compare across page boundaries.
        @SuppressWarnings("unchecked")
        List<Object[]> rows = query.setMaxResults(PAGE_SIZE + 2).getResultList();
        for (int i = 0; i < Math.min(rows.size(), PAGE_SIZE + 1); i++) {
          Object[] row = rows.get(i);
          var revision = (DefaultRevisionEntity) row[1];
          cursor = (long) revision.getId();
          if (cursor <= baseline || (changes.size() > PAGE_SIZE && cursor < changes.lastKey()))
            return;
          Object[] older = i + 1 < rows.size() ? rows.get(i + 1) : null;
          if (older == null && entity == Repository.class) return; // Repository creation.
          for (var field : fields.entrySet()) {
            Object before = getValue(older, entity, field.getValue());
            Object after = getValue(row, entity, field.getValue());
            if (Objects.equals(before, after)) continue;
            var change =
                changes.computeIfAbsent(
                    cursor,
                    rev ->
                        new HistoryItem(
                            rev,
                            revision.getRevisionDate().toInstant().toString(),
                            new LinkedHashMap<>(),
                            new LinkedHashMap<>()));
            if (older != null || entity != IntegrityCheckerConfiguration.class) {
              change.before().put(field.getKey(), before);
            }
            change.after().put(field.getKey(), after);
          }
          if (changes.size() > PAGE_SIZE + 1) changes.pollLastEntry();
        }
        if (rows.size() <= PAGE_SIZE + 1) return;
      }
    }

    private <T> Object getValue(Object[] row, Class<T> entity, Function<T, ?> value) {
      return row == null || row[2] == RevisionType.DEL ? null : value.apply(entity.cast(row[0]));
    }

    private HistoryPage page() {
      var items = changes.values().stream().limit(PAGE_SIZE).toList();
      return new HistoryPage(
          items, changes.size() > PAGE_SIZE ? items.get(PAGE_SIZE - 1).id() : null);
    }
  }
}
