package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService.*;

import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SourceChangeExportService {
  private final TMTextUnitRepository units;
  private final TMTextUnitCurrentVariantRepository currents;

  public SourceChangeExportService(
      TMTextUnitRepository units, TMTextUnitCurrentVariantRepository currents) {
    this.units = units;
    this.currents = currents;
  }

  @Transactional(readOnly = true)
  public ImportRequest export(ExportRequest request) {
    var sources = new ArrayList<SourceBundle>();
    for (Long id : request.tmTextUnitIds()) {
      TMTextUnit unit =
          units.findById(id).orElseThrow(() -> invalid("Source does not exist: " + id));
      SourceChangeTransactionService.validateAsset(unit.getAsset());
      var repository = unit.getAsset().getRepository();
      var configured =
          repository.getRepositoryLocales().stream()
              .map(locale -> locale.getLocale())
              .filter(locale -> !locale.getId().equals(repository.getSourceLocale().getId()))
              .sorted(Comparator.comparing(locale -> locale.getBcp47Tag()))
              .toList();
      if (request.locales() != null) {
        for (String locale : request.locales()) {
          if (configured.stream().noneMatch(candidate -> candidate.getBcp47Tag().equals(locale)))
            throw invalid("Locale is not configured for this source: " + locale);
        }
      }
      var byLocale = new HashMap<Long, TMTextUnitCurrentVariant>();
      currents
          .findByTmTextUnit_Id(id)
          .forEach(current -> byLocale.put(current.getLocale().getId(), current));
      List<Translation> translations =
          configured.stream()
              .filter(
                  locale ->
                      request.locales() == null
                          || request.locales().isEmpty()
                          || request.locales().contains(locale.getBcp47Tag()))
              .map(
                  locale -> {
                    var current = byLocale.get(locale.getId());
                    var variant = current == null ? null : current.getTmTextUnitVariant();
                    var policy =
                        current == null
                            ? TranslationUpdatePolicy.NORMAL
                            : current.getUpdatePolicy();
                    return new Translation(
                        locale.getId(),
                        locale.getBcp47Tag(),
                        current == null ? null : current.getId(),
                        variant == null ? null : variant.getId(),
                        variant == null ? null : variant.getContent(),
                        variant == null ? null : variant.getComment(),
                        variant == null ? null : variant.getStatus(),
                        variant != null && variant.isIncludedInLocalizedFile(),
                        policy,
                        variant == null ? null : variant.getContent(),
                        variant == null || policy != TranslationUpdatePolicy.NORMAL
                            ? Decision.SKIP
                            : Decision.REUSE);
                  })
              .toList();
      if (translations.size() > MAX_LOCALES)
        throw invalid("Repository has too many locales; request a subset");
      sources.add(
          new SourceBundle(
              "source:" + id,
              id,
              unit.getAsset().getId(),
              unit.getAsset().getPath(),
              repository.getName(),
              unit.getName(),
              unit.getContent(),
              unit.getComment(),
              unit.getPluralForm() == null ? null : unit.getPluralForm().getName(),
              unit.getPluralFormOther(),
              unit.getContent(),
              translations));
    }
    return new ImportRequest(UUID.randomUUID().toString(), true, List.copyOf(sources), null);
  }
}
