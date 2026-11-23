package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GlobalSettings;
import com.box.l10n.mojito.service.locale.LocaleService;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GlobalGenerationService {

  private final GlobalSettingsRepository globalSettingsRepository;
  private final LocaleService localeService;

  public GlobalGenerationService(
      GlobalSettingsRepository globalSettingsRepository, LocaleService localeService) {
    this.globalSettingsRepository = globalSettingsRepository;
    this.localeService = localeService;
  }

  @Transactional(readOnly = true)
  public List<String> getExcludedLocaleTags() {
    return getSettings().getGenerationExcludedLocaleTags();
  }

  @Transactional
  public List<String> updateExcludedLocaleTags(List<String> localeTags) {
    List<String> exclusions =
        GenerationExcludedLocaleTags.normalize(localeTags, localeService, null);
    getSettings().setGenerationExcludedLocaleTags(exclusions);
    return exclusions;
  }

  private GlobalSettings getSettings() {
    return globalSettingsRepository.findById(GlobalSettings.ID).orElseThrow();
  }
}
