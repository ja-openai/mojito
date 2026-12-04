package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GlobalGenerationSettings;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GlobalGenerationService {

  private final GlobalGenerationSettingsRepository globalGenerationSettingsRepository;
  private final LocaleService localeService;

  public GlobalGenerationService(
      GlobalGenerationSettingsRepository globalGenerationSettingsRepository,
      LocaleService localeService) {
    this.globalGenerationSettingsRepository = globalGenerationSettingsRepository;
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
    globalGenerationSettingsRepository.save(settings);
    return exclusions;
  }

  private GlobalGenerationSettings getSettings() {
    return globalGenerationSettingsRepository
        .findById(GlobalGenerationSettings.ID)
        .orElseGet(GlobalGenerationSettings::new);
  }
}
