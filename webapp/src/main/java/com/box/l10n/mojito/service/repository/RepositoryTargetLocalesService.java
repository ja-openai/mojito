package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.rest.repository.RepositoryTargetLocalesResponse;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RepositoryTargetLocalesService {
  private final RepositoryRepository repositories;
  private final LocaleService locales;
  private final RepositoryService repositoryService;
  private final TranslationLocaleSettingsStore settings;

  public RepositoryTargetLocalesService(
      RepositoryRepository repositories,
      LocaleService locales,
      RepositoryService repositoryService,
      TranslationLocaleSettingsStore settings) {
    this.repositories = repositories;
    this.locales = locales;
    this.repositoryService = repositoryService;
    this.settings = settings;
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
    List<String> global = settings.lockLocaleTags();
    Repository repository = getRepository(repositoryId, true);
    if (tags == null && Boolean.TRUE.equals(repository.getHidden())) {
      throw new IllegalArgumentException("Hidden repositories must use their own locale list");
    }
    Set<String> selected = tags == null ? inheritedTargets(repository, global) : normalize(tags);
    validateMembership(repository, selected);
    applyMembership(repository, selected);
    repository.setTargetLocalesOverride(tags != null);
    repositories.save(repository);
    return response(repository, selected, global);
  }

  /**
   * Materialize the effective list so existing translation, review and generation readers agree.
   */
  @Transactional(rollbackFor = RepositoryLocaleCreationException.class)
  public List<String> updateGlobalLocaleTags(List<String> tags)
      throws RepositoryLocaleCreationException {
    // Acquire the shared lock before any reads establish a repeatable-read transaction snapshot.
    List<String> previous = settings.lockLocaleTags();
    Set<String> normalized = normalize(tags);
    List<String> global = normalized.stream().sorted().toList();
    if (new LinkedHashSet<>(previous).equals(normalized)) return global;

    List<Repository> inheriting = new ArrayList<>();
    for (Long id : repositories.findIdsInheritingTargetLocales()) {
      Repository repository = repositories.findNoGraphByIdForUpdate(id).orElseThrow();
      // Recheck after the row lock, including deletion performed outside locale settings.
      if (!repository.isTargetLocalesOverride()
          && !Boolean.TRUE.equals(repository.getDeleted())
          && !Boolean.TRUE.equals(repository.getHidden())) {
        validateMembership(repository, inheritedTargets(repository, global));
        inheriting.add(repository);
      }
    }
    // Validate the whole affected set before changing either the list or any locale rows.
    for (Repository repository : inheriting) {
      applyMembership(repository, inheritedTargets(repository, global));
    }
    settings.saveLocaleTags(global);
    return global;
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
    return (forUpdate
            ? repositories.findNoGraphByIdForUpdate(id)
            : repositories.findNoGraphById(id))
        .filter(repository -> !Boolean.TRUE.equals(repository.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(id));
  }
}
