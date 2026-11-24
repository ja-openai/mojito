package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.rest.repository.RepositoryTargetLocalesResponse;
import com.box.l10n.mojito.rest.repository.RepositoryWithIdNotFoundException;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService;
import com.box.l10n.mojito.service.configuration.ConfigurationHistoryService.HistoryPage;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService;
import com.box.l10n.mojito.service.oaitranslate.AiTranslateAutomationConfigService.RepositoryContext;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One transaction and one history entry for the repository settings form. */
@Service
public class RepositorySettingsService {
  private final TranslationLocaleSettingsStore globalLocales;
  private final RepositoryRepository repositories;
  private final RepositoryTargetLocalesService targetLocales;
  private final AiTranslateAutomationConfigService context;
  private final RepositoryGenerationService generation;
  private final ConfigurationHistoryService history;

  public RepositorySettingsService(
      TranslationLocaleSettingsStore globalLocales,
      RepositoryRepository repositories,
      RepositoryTargetLocalesService targetLocales,
      AiTranslateAutomationConfigService context,
      RepositoryGenerationService generation,
      ConfigurationHistoryService history) {
    this.globalLocales = globalLocales;
    this.repositories = repositories;
    this.targetLocales = targetLocales;
    this.context = context;
    this.generation = generation;
    this.history = history;
  }

  public record Settings(
      RepositoryTargetLocalesResponse targetLocales,
      RepositoryContext translationContext,
      RepositoryGenerationService.Settings generationExclusions) {}

  @Transactional(readOnly = true)
  public Settings getSettings(Long repositoryId) throws RepositoryWithIdNotFoundException {
    return new Settings(
        targetLocales.getTargetLocales(repositoryId),
        context.getRepositoryContext(repositoryId),
        generation.getSettings(repositoryId));
  }

  @Transactional(rollbackFor = Exception.class)
  public Settings updateSettings(
      Long repositoryId,
      List<String> targetLocaleTags,
      String contextMode,
      List<String> generationExcludedLocaleTags)
      throws RepositoryWithIdNotFoundException, RepositoryLocaleCreationException {
    globalLocales.watchLocaleTags();
    getRepository(repositoryId, true);
    context.prepareForRepositorySettings();
    generation.prepareForRepositorySettings(repositoryId);
    Map<String, Object> before = snapshot(getSettings(repositoryId));
    Settings after =
        new Settings(
            targetLocales.updateOverrideWithoutHistory(repositoryId, targetLocaleTags),
            context.updateRepositoryContextWithoutHistory(repositoryId, contextMode),
            generation.updateOverrideWithoutHistory(repositoryId, generationExcludedLocaleTags));
    history.record("REPOSITORY", repositoryId, "SETTINGS_UPDATED", before, snapshot(after));
    return after;
  }

  @Transactional(readOnly = true)
  public HistoryPage getHistory(Long repositoryId, Long beforeId)
      throws RepositoryWithIdNotFoundException {
    getRepository(repositoryId, false);
    return history.page("REPOSITORY", repositoryId, beforeId);
  }

  static Map<String, Object> snapshot(Settings settings) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put("targetLocaleTags", settings.targetLocales().overrideLocaleTags());
    snapshot.put("effectiveTargetLocaleTags", settings.targetLocales().targetLocaleTags());
    snapshot.put("contextMode", settings.translationContext().overrideMode());
    snapshot.putAll(RepositoryGenerationService.snapshot(settings.generationExclusions()));
    return snapshot;
  }

  private Repository getRepository(Long id, boolean forUpdate)
      throws RepositoryWithIdNotFoundException {
    var found = repositories.findNoGraphById(id);
    if (forUpdate) found.ifPresent(globalLocales::refreshForWrite);
    return found
        .filter(repository -> !Boolean.TRUE.equals(repository.getDeleted()))
        .orElseThrow(() -> new RepositoryWithIdNotFoundException(id));
  }
}
