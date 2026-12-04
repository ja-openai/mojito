package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GlobalGenerationSettings;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GlobalGenerationService {

  private final GlobalGenerationSettingsRepository settingsRepository;
  private final LocaleService localeService;

  public GlobalGenerationService(
      GlobalGenerationSettingsRepository settingsRepository, LocaleService localeService) {
    this.settingsRepository = settingsRepository;
    this.localeService = localeService;
  }

  @Transactional(readOnly = true)
  public List<String> getExcludedLocaleTags() {
    return getSettings().getExcludedLocaleTags();
  }

  @Transactional
  public List<String> updateExcludedLocaleTags(List<String> localeTags) {
    List<String> exclusions =
        GenerationExcludedLocaleTags.normalize(localeTags, localeService, null);
    var settings = getSettings();
    settings.setExcludedLocaleTags(exclusions);
    settingsRepository.save(settings);
    return exclusions;
  }

  private GlobalGenerationSettings getSettings() {
    return settingsRepository
        .findById(GlobalGenerationSettings.ID)
        .orElseGet(GlobalGenerationSettings::new);
  }
}
