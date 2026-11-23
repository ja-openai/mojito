package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GlobalSettings;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.rest.repository.RepositoryTargetLocalesResponse;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.glossary.GlossaryRepository;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RepositoryTargetLocalesService {
  private final RepositoryRepository repositoryRepository;
  private final LocaleService localeService;
  private final RepositoryService repositoryService;
  private final GlobalSettingsRepository globalSettingsRepository;
  private final GlossaryRepository glossaryRepository;

  public RepositoryTargetLocalesService(
      RepositoryRepository repositoryRepository,
      LocaleService localeService,
      RepositoryService repositoryService,
      GlobalSettingsRepository globalSettingsRepository,
      GlossaryRepository glossaryRepository) {
    this.repositoryRepository = repositoryRepository;
    this.localeService = localeService;
    this.repositoryService = repositoryService;
    this.globalSettingsRepository = globalSettingsRepository;
    this.glossaryRepository = glossaryRepository;
  }

  @Transactional(readOnly = true)
  public List<String> getGlobalLocaleTags() {
    return globalSettingsRepository
        .findById(GlobalSettings.ID)
        .orElseThrow()
        .getTranslationTargetLocaleTags();
  }

  @Transactional(readOnly = true)
  public RepositoryTargetLocalesResponse getTargetLocales(Long repositoryId)
      throws RepositoryWithIdNotFoundException {
    Repository repository =
        repositoryRepository
            .findNoGraphById(repositoryId)
            .filter(value -> !Boolean.TRUE.equals(value.getDeleted()))
            .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
    return response(repository, targetLocales(repository).keySet(), getGlobalLocaleTags());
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
    return updateOverride(
        repositoryId,
        tags,
        globalSettingsRepository.readForMembershipChange().getTranslationTargetLocaleTags());
  }

  public record ApplyGlobalLocalesResult(List<Long> repositoryIds, List<String> globalLocaleTags) {}

  @Transactional(
      rollbackFor = {
        RepositoryWithIdNotFoundException.class,
        RepositoryLocaleCreationException.class
      })
  public ApplyGlobalLocalesResult applyGlobalLocaleTags(List<Long> repositoryIds)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    if (repositoryIds == null || repositoryIds.isEmpty()) {
      throw new IllegalArgumentException("Select at least one repository");
    }
    if (repositoryIds.stream().anyMatch(id -> id == null || id <= 0)) {
      throw new IllegalArgumentException("Repository IDs must be positive integers");
    }
    List<Long> selectedIds = repositoryIds.stream().distinct().sorted().toList();
    List<String> global =
        globalSettingsRepository.readForMembershipChange().getTranslationTargetLocaleTags();
    for (Long id : selectedIds) {
      updateOverride(id, null, global);
    }
    return new ApplyGlobalLocalesResult(selectedIds, global);
  }

  private RepositoryTargetLocalesResponse updateOverride(
      Long repositoryId, List<String> tags, List<String> global)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    Repository repository =
        repositoryRepository
            .findNoGraphByIdForUpdate(repositoryId)
            .filter(value -> !Boolean.TRUE.equals(value.getDeleted()))
            .orElseThrow(() -> new RepositoryWithIdNotFoundException(repositoryId));
    if (tags == null
        && (Boolean.TRUE.equals(repository.getHidden())
            || glossaryRepository.existsByBackingRepositoryId(repositoryId))) {
      throw new IllegalArgumentException(
          "Hidden and glossary repositories must use their own locale list");
    }
    Set<String> selected = tags == null ? inheritedTargets(repository, global) : normalize(tags);
    updateMembership(repository, selected);
    repository.overrideTargetLocales(tags != null);
    return response(repository, selected, global);
  }

  /**
   * Materialize the effective list so existing translation, review and generation readers agree.
   */
  @Transactional(rollbackFor = RepositoryLocaleCreationException.class)
  public List<String> updateGlobalLocaleTags(List<String> tags)
      throws RepositoryLocaleCreationException {
    GlobalSettings settings = globalSettingsRepository.lockForTranslationLocaleChange();
    List<String> global = normalize(tags).stream().sorted().toList();
    for (Repository repository :
        repositoryRepository
            .findByDeletedFalseAndHiddenFalseAndTargetLocalesOverrideFalseOrderByIdAsc()) {
      updateMembership(repository, inheritedTargets(repository, global));
    }
    settings.setTranslationTargetLocaleTags(global);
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
      Locale locale = localeService.findByBcp47Tag(trimmed);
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

  private void updateMembership(Repository repository, Set<String> selected)
      throws RepositoryLocaleCreationException {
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
    if (!selected.equals(existing.keySet())) {
      repositoryService.updateRepositoryTargetLocales(repository, selected);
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
        repository.overridesTargetLocales() ? sorted : null);
  }
}
