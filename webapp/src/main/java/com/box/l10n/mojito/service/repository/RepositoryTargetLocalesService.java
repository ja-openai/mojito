package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.rest.repository.RepositoryTargetLocalesResponse;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryPage;
import com.box.l10n.mojito.service.glossary.GlossaryRepository;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RepositoryTargetLocalesService {
  private final RepositoryRepository repositories;
  private final LocaleService locales;
  private final RepositoryService repositoryService;
  private final TranslationLocaleSettingsStore settings;
  private final GlossaryRepository glossaries;
  @Autowired ConfigurationHistoryService history;

  public RepositoryTargetLocalesService(
      RepositoryRepository repositories,
      LocaleService locales,
      RepositoryService repositoryService,
      TranslationLocaleSettingsStore settings,
      GlossaryRepository glossaries) {
    this.repositories = repositories;
    this.locales = locales;
    this.repositoryService = repositoryService;
    this.settings = settings;
    this.glossaries = glossaries;
  }

  public record ApplyGlobalLocalesResult(List<Long> repositoryIds, List<String> globalLocaleTags) {}

  /** Adopt the saved global list atomically for an explicit selection of ordinary repositories. */
  @Transactional(rollbackFor = RepositoryLocaleCreationException.class)
  public ApplyGlobalLocalesResult applyGlobalLocaleTags(List<Long> repositoryIds)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    // Capture the settings epoch before reading the selected membership.
    List<String> global = settings.watchLocaleTags();
    if (repositoryIds == null || repositoryIds.isEmpty()) {
      throw new IllegalArgumentException("Select at least one repository");
    }
    if (repositoryIds.stream().anyMatch(id -> id == null || id <= 0)) {
      throw new IllegalArgumentException("Repository IDs must be positive integers");
    }
    List<Long> selectedIds = repositoryIds.stream().distinct().sorted().toList();
    Set<Long> glossaryIds = new LinkedHashSet<>(glossaries.findBackingRepositoryIds());
    List<Repository> selected = new ArrayList<>();
    for (Long id : selectedIds) {
      Repository repository = getRepository(id, true);
      if (Boolean.TRUE.equals(repository.getHidden()) || glossaryIds.contains(id)) {
        throw new IllegalArgumentException(
            "Repository " + repository.getName() + " must use its own locale list");
      }
      validateMembership(repository, inheritedTargets(repository, global));
      selected.add(repository);
    }
    // All selections and retained parent relationships are valid before any membership changes.
    List<Long> changedIds = new ArrayList<>();
    for (Repository repository : selected) {
      Map<String, Object> before = localeSnapshot(repository);
      applyMembership(repository, inheritedTargets(repository, global));
      repository.setTargetLocalesOverride(false);
      repositories.save(repository);
      Map<String, Object> after = localeSnapshot(repository, inheritedTargets(repository, global));
      history.record("REPOSITORY", repository.getId(), "GLOBAL_LOCALES_APPLIED", before, after);
      if (!before.equals(after)) changedIds.add(repository.getId());
    }
    if (!changedIds.isEmpty())
      history.record(
          "TRANSLATION_LOCALES",
          null,
          "GLOBAL_LOCALES_APPLIED",
          Map.of("repositoryIds", List.of(), "targetLocaleTags", global),
          Map.of("repositoryIds", changedIds, "targetLocaleTags", global));
    return new ApplyGlobalLocalesResult(selectedIds, global);
  }

  @Transactional(readOnly = true)
  public List<String> getGlobalLocaleTags() {
    return settings.getLocaleTags();
  }

  @Transactional(readOnly = true)
  public RepositoryTargetLocalesResponse getTargetLocales(Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    Repository repository = getRepository(repositoryId, false);
    return response(repository, targetLocales(repository).keySet(), settings.getLocaleTags());
  }

  /** The legacy array endpoint remains an explicit full-list replacement. */
  @Transactional(rollbackFor = RepositoryLocaleCreationException.class)
  public RepositoryTargetLocalesResponse updateTargetLocales(Long repositoryId, List<String> tags)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    if (tags == null) {
      throw new IllegalArgumentException("Provide a locale list; use [] to clear target locales");
    }
    return updateOverride(repositoryId, tags);
  }

  @Transactional(rollbackFor = RepositoryLocaleCreationException.class)
  public RepositoryTargetLocalesResponse updateOverride(Long repositoryId, List<String> tags)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    return updateOverride(repositoryId, tags, true);
  }

  /** The atomic repository settings facade records the combined change once. */
  @Transactional(rollbackFor = RepositoryLocaleCreationException.class)
  RepositoryTargetLocalesResponse updateOverrideWithoutHistory(Long repositoryId, List<String> tags)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    return updateOverride(repositoryId, tags, false);
  }

  private RepositoryTargetLocalesResponse updateOverride(
      Long repositoryId, List<String> tags, boolean recordHistory)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    List<String> global = settings.watchLocaleTags();
    Repository repository = getRepository(repositoryId, true);
    Map<String, Object> before = localeSnapshot(repository);
    if (tags == null && Boolean.TRUE.equals(repository.getHidden())) {
      throw new IllegalArgumentException("Hidden repositories must use their own locale list");
    }
    Set<String> selected = tags == null ? inheritedTargets(repository, global) : normalize(tags);
    validateMembership(repository, selected);
    applyMembership(repository, selected);
    repository.setTargetLocalesOverride(tags != null);
    repositories.save(repository);
    if (recordHistory)
      history.record(
          "REPOSITORY",
          repositoryId,
          "TARGET_LOCALES_UPDATED",
          before,
          localeSnapshot(repository, selected));
    return response(repository, selected, global);
  }

  /**
   * Materialize the effective list so existing translation, review and generation readers agree.
   */
  @Transactional(rollbackFor = RepositoryLocaleCreationException.class)
  public List<String> updateGlobalLocaleTags(List<String> tags)
      throws RepositoryLocaleCreationException {
    // Capture the epoch before taking the dynamic inheritor snapshot.
    List<String> previous = settings.watchLocaleTags();
    Set<String> normalized = normalize(tags);
    List<String> global = normalized.stream().sorted().toList();
    if (new LinkedHashSet<>(previous).equals(normalized)) return global;

    List<Repository> inheriting = new ArrayList<>();
    for (Long id : repositories.findIdsInheritingTargetLocales()) {
      Repository repository = repositories.findNoGraphById(id).orElseThrow();
      settings.refreshForWrite(repository);
      // Creation, deletion and override changes participate in the same settings epoch.
      if (!repository.isTargetLocalesOverride()
          && !Boolean.TRUE.equals(repository.getDeleted())
          && !Boolean.TRUE.equals(repository.getHidden())) {
        validateMembership(repository, inheritedTargets(repository, global));
        inheriting.add(repository);
      }
    }
    // Validate the whole affected set before changing either the list or any locale rows.
    for (Repository repository : inheriting) {
      Map<String, Object> before = localeSnapshot(repository);
      applyMembership(repository, inheritedTargets(repository, global));
      history.record(
          "REPOSITORY",
          repository.getId(),
          "GLOBAL_LOCALES_INHERITED",
          before,
          localeSnapshot(repository, inheritedTargets(repository, global)));
    }
    settings.saveLocaleTags(global);
    history.record(
        "TRANSLATION_LOCALES",
        null,
        "GLOBAL_LOCALES_UPDATED",
        Map.of("targetLocaleTags", previous),
        Map.of("targetLocaleTags", global));
    return global;
  }

  @Transactional(readOnly = true)
  public HistoryPage getGlobalHistory(Long beforeId) {
    return history.page("TRANSLATION_LOCALES", null, beforeId);
  }

  private Map<String, Object> localeSnapshot(Repository repository) {
    return localeSnapshot(repository, targetLocales(repository).keySet());
  }

  private Map<String, Object> localeSnapshot(Repository repository, Set<String> tags) {
    List<String> effective = tags.stream().sorted().toList();
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("targetLocaleTags", repository.isTargetLocalesOverride() ? effective : null);
    snapshot.put("effectiveTargetLocaleTags", effective);
    return snapshot;
  }

  private Set<String> normalize(List<String> tags) {
    if (tags == null) {
      throw new IllegalArgumentException("Provide a locale list; use [] for no target locales");
    }
    Set<String> selected = new LinkedHashSet<>();
    for (String tag : tags) {
      String trimmed = tag == null ? "" : tag.trim();
      if (trimmed.isEmpty())
        throw new IllegalArgumentException("Target locale tags must not be blank");
      Locale locale = locales.findByBcp47Tag(trimmed);
      if (locale == null) throw new IllegalArgumentException("Unknown target locale: " + trimmed);
      selected.add(locale.getBcp47Tag());
    }
    return selected;
  }

  private Set<String> inheritedTargets(Repository repository, List<String> global) {
    Set<String> selected = new LinkedHashSet<>(global);
    selected.remove(repository.getSourceLocale().getBcp47Tag());
    return selected;
  }

  private void applyMembership(Repository repository, Set<String> selected)
      throws RepositoryLocaleCreationException {
    if (!selected.equals(targetLocales(repository).keySet())) {
      repositoryService.updateRepositoryTargetLocales(repository, selected);
    }
  }

  private void validateMembership(Repository repository, Set<String> selected) {
    String sourceTag = repository.getSourceLocale().getBcp47Tag();
    if (selected.contains(sourceTag)) {
      throw new IllegalArgumentException("The source locale cannot be selected as a target locale");
    }
    Map<String, RepositoryLocale> existing = targetLocales(repository);
    for (String tag : selected) {
      RepositoryLocale current = existing.get(tag);
      if (current != null && current.getParentLocale() != null) {
        String parentTag = current.getParentLocale().getLocale().getBcp47Tag();
        if (!parentTag.equals(sourceTag) && !selected.contains(parentTag)) {
          throw new IllegalArgumentException(
              "Repository "
                  + repository.getName()
                  + ": cannot remove locale "
                  + parentTag
                  + " while "
                  + tag
                  + " still inherits from it. Keep "
                  + parentTag
                  + " selected or remove "
                  + tag
                  + " too.");
        }
      }
    }
  }

  private Map<String, RepositoryLocale> targetLocales(Repository repository) {
    Map<String, RepositoryLocale> targets = new LinkedHashMap<>();
    String sourceTag = repository.getSourceLocale().getBcp47Tag();
    for (RepositoryLocale locale : repository.getRepositoryLocales()) {
      String tag = locale.getLocale().getBcp47Tag();
      if (!sourceTag.equals(tag)) targets.put(tag, locale);
    }
    return targets;
  }

  private RepositoryTargetLocalesResponse response(
      Repository repository, Set<String> tags, List<String> global) {
    List<String> sorted = tags.stream().sorted().toList();
    return new RepositoryTargetLocalesResponse(
        repository.getSourceLocale().getBcp47Tag(),
        sorted,
        global,
        repository.isTargetLocalesOverride() ? sorted : null);
  }

  private Repository getRepository(Long id, boolean forUpdate)
      throws RepositoryWithIdNotFoundException {
    var found = repositories.findNoGraphById(id);
    if (forUpdate) found.ifPresent(settings::refreshForWrite);
    return found
        .filter(repository -> !Boolean.TRUE.equals(repository.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(id));
  }
}
