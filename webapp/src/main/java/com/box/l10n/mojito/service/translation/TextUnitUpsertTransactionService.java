package com.box.l10n.mojito.service.translation;

import static com.box.l10n.mojito.service.translation.TextUnitUpsertService.conflict;
import static com.box.l10n.mojito.service.translation.TextUnitUpsertService.invalid;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.TMTextUnit;
import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.okapi.TextUnitUtils;
import com.box.l10n.mojito.service.asset.AssetRepository;
import com.box.l10n.mojito.service.assetintegritychecker.integritychecker.IntegrityCheckException;
import com.box.l10n.mojito.service.pluralform.PluralFormService;
import com.box.l10n.mojito.service.repository.RepositoryLocaleRepository;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitCurrentVariantRepository;
import com.box.l10n.mojito.service.tm.TMTextUnitIntegrityCheckService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService.Result;
import com.box.l10n.mojito.service.translation.TextUnitUpsertService.RowResult;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The bounded batch commits atomically; creating a TM identity does not activate asset usage. */
@Service
public class TextUnitUpsertTransactionService {
  private final AssetRepository assets;
  private final TMTextUnitRepository units;
  private final TMTextUnitCurrentVariantRepository currents;
  private final RepositoryLocaleRepository locales;
  private final PluralFormService plurals;
  private final TMService tm;
  private final TMTextUnitIntegrityCheckService integrity;
  private final TextUnitUtils textUnitUtils;
  private final EntityManager entities;

  public TextUnitUpsertTransactionService(
      AssetRepository assets,
      TMTextUnitRepository units,
      TMTextUnitCurrentVariantRepository currents,
      RepositoryLocaleRepository locales,
      PluralFormService plurals,
      TMService tm,
      TMTextUnitIntegrityCheckService integrity,
      TextUnitUtils textUnitUtils,
      EntityManager entities) {
    this.assets = assets;
    this.units = units;
    this.currents = currents;
    this.locales = locales;
    this.plurals = plurals;
    this.tm = tm;
    this.integrity = integrity;
    this.textUnitUtils = textUnitUtils;
    this.entities = entities;
  }

  @Transactional(
      propagation = Propagation.REQUIRES_NEW,
      isolation = Isolation.READ_COMMITTED,
      rollbackFor = Exception.class)
  public Result upsert(List<TextUnitDTO> rows, User operator, boolean dryRun) {
    Map<SourceKey, SourcePlan> sources = new LinkedHashMap<>();
    List<SourcePlan> rowSources = new ArrayList<>();
    for (TextUnitDTO row : rows) {
      var key =
          new SourceKey(
              row.getAssetId(),
              textUnitUtils.computeTextUnitMD5(row.getName(), row.getSource(), row.getComment()));
      SourcePlan source = sources.computeIfAbsent(key, ignored -> resolve(row, key));
      validateIdentity(source.proposed, row);
      if (row.getTmTextUnitId() != null
          && (source.destination == null
              || !row.getTmTextUnitId().equals(source.destination.getId()))) {
        throw conflict(
            "tmTextUnitId does not match the supplied source identity; clear all three TM IDs to create a changed source");
      }
      rowSources.add(source);
    }
    if (!dryRun) {
      sources.values().stream()
          .map(source -> source.destination)
          .filter(Objects::nonNull)
          .distinct()
          .sorted(Comparator.comparing(TMTextUnit::getId))
          .forEach(unit -> entities.refresh(unit, LockModeType.PESSIMISTIC_WRITE));
      var lockedAssets =
          sources.values().stream()
              .map(source -> source.proposed.getAsset())
              .distinct()
              .sorted(Comparator.comparing(Asset::getId))
              .toList();
      lockedAssets.forEach(asset -> entities.refresh(asset, LockModeType.PESSIMISTIC_READ));
      lockedAssets.stream()
          .map(Asset::getRepository)
          .distinct()
          .sorted(Comparator.comparing(com.box.l10n.mojito.entity.Repository::getId))
          .forEach(repository -> entities.refresh(repository, LockModeType.PESSIMISTIC_READ));
    }
    var plans = new ArrayList<TranslationPlan>();
    var seen = new HashSet<String>();
    for (int i = 0; i < rows.size(); i++) {
      var row = rows.get(i);
      var source = rowSources.get(i);
      validateAsset(source.proposed.getAsset(), row);
      validateIdentity(source.proposed, row);
      if (source.destination != null) validateIdentity(source.destination, row);
      RepositoryLocale locale = resolveLocale(source.proposed.getAsset(), row);
      if (locale != null
          && !seen.add(
              source.proposed.getAsset().getId()
                  + ":"
                  + source.proposed.getMd5()
                  + ":"
                  + locale.getLocale().getId())) {
        throw invalid("Duplicate source and locale in batch");
      }
      plans.add(new TranslationPlan(i, row, source, locale));
    }
    // Lock current rows in the same order regardless of caller row ordering.
    plans.stream()
        .sorted(
            Comparator.comparing(
                    (TranslationPlan plan) ->
                        plan.source.destination == null
                            ? Long.MAX_VALUE
                            : plan.source.destination.getId())
                .thenComparing(plan -> plan.locale == null ? 0L : plan.locale.getLocale().getId()))
        .forEach(plan -> validateTranslation(plan, dryRun));

    // All rows have passed validation before the first write.
    if (!dryRun) {
      for (SourcePlan source : sources.values()) {
        if (source.destination == null) {
          TMTextUnit proposed = source.proposed;
          source.destination =
              tm.addTMTextUnit(
                  proposed.getTm(),
                  proposed.getAsset(),
                  proposed.getName(),
                  proposed.getContent(),
                  proposed.getComment(),
                  operator,
                  null,
                  proposed.getPluralForm(),
                  proposed.getPluralFormOther());
        }
      }
      for (TranslationPlan plan : plans) {
        if (!plan.action.equals("CREATED") && !plan.action.equals("UPDATED")) continue;
        var result =
            tm.importTMTextUnitCurrentVariantWithResult(
                plan.source.destination.getId(),
                plan.locale.getLocale().getId(),
                plan.row.getTarget(),
                plan.row.getTargetComment(),
                plan.status(),
                plan.row.isIncludedInLocalizedFile(),
                null,
                operator);
        if (result == null
            || !result.isTmTextUnitCurrentVariantUpdated()
            || result.getTmTextUnitCurrentVariant() == null) {
          throw conflict("Destination changed or its update policy blocked the write");
        }
        plan.current = result.getTmTextUnitCurrentVariant();
      }
    }
    var results =
        plans.stream()
            .map(
                plan ->
                    new RowResult(
                        plan.index,
                        plan.source.destination == null ? null : plan.source.destination.getId(),
                        plan.current == null ? null : plan.current.getId(),
                        plan.current == null || plan.current.getTmTextUnitVariant() == null
                            ? null
                            : plan.current.getTmTextUnitVariant().getId(),
                        plan.locale == null ? null : plan.locale.getLocale().getId(),
                        plan.source.created ? "CREATED" : "EXISTING",
                        plan.action))
            .toList();
    if (!dryRun) verifyStored(plans, results);
    return new Result(dryRun, results);
  }

  private SourcePlan resolve(TextUnitDTO row, SourceKey key) {
    Asset asset =
        assets
            .findById(row.getAssetId())
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Asset not found"));
    validateAsset(asset, row);
    var proposed = new TMTextUnit();
    proposed.setAsset(asset);
    proposed.setTm(asset.getRepository().getTm());
    proposed.setName(row.getName());
    proposed.setContent(row.getSource());
    proposed.setComment(row.getComment());
    proposed.setMd5(key.md5());
    proposed.setPluralForm(plurals.findByPluralFormString(row.getPluralForm()));
    proposed.setPluralFormOther(row.getPluralFormOther());
    if (row.getPluralForm() != null && proposed.getPluralForm() == null) {
      throw invalid("Unknown pluralForm");
    }
    TMTextUnit destination =
        row.getTmTextUnitId() == null
            ? units.findByMd5AndTmIdAndAssetId(key.md5(), proposed.getTm().getId(), asset.getId())
            : units
                .findById(row.getTmTextUnitId())
                .orElseThrow(() -> conflict("tmTextUnitId does not exist"));
    if (destination != null) validateIdentity(destination, row);
    return new SourcePlan(proposed, destination);
  }

  private static void validateAsset(Asset asset, TextUnitDTO row) {
    var repository = asset.getRepository();
    if (!Boolean.FALSE.equals(asset.getDeleted())
        || repository == null
        || !Boolean.FALSE.equals(repository.getDeleted())
        || repository.getSourceLocale() == null
        || repository.getTm() == null) throw conflict("Asset or repository is unavailable");
    if (Boolean.TRUE.equals(asset.getVirtual()))
      throw invalid("Use virtual asset updates for virtual sources");
    if ((row.getAssetPath() != null && !row.getAssetPath().equals(asset.getPath()))
        || (row.getRepositoryName() != null
            && !row.getRepositoryName().equals(repository.getName()))) {
      throw conflict("assetId does not match assetPath or repositoryName");
    }
  }

  private static void validateIdentity(TMTextUnit unit, TextUnitDTO row) {
    // Raw fields matter: the existing identity hash uses unframed concatenation.
    if (unit.getAsset() == null
        || !Objects.equals(unit.getAsset().getId(), row.getAssetId())
        || unit.getTm() == null
        || !Objects.equals(unit.getTm().getId(), unit.getAsset().getRepository().getTm().getId())
        || !Objects.equals(unit.getName(), row.getName())
        || !Objects.equals(unit.getContent(), row.getSource())
        || !Objects.equals(unit.getComment(), row.getComment())
        || !Objects.equals(
            unit.getPluralForm() == null ? null : unit.getPluralForm().getName(),
            row.getPluralForm())
        || !Objects.equals(unit.getPluralFormOther(), row.getPluralFormOther())) {
      throw conflict(
          "Source identity differs; source text is immutable. Clear all three TM IDs to resolve or create the changed source");
    }
  }

  private RepositoryLocale resolveLocale(Asset asset, TextUnitDTO row) {
    if (row.getLocaleId() == null && row.getTargetLocale() == null) return null;
    var repository = asset.getRepository();
    RepositoryLocale locale =
        row.getLocaleId() == null
            ? locales.findByRepositoryAndLocale_Bcp47Tag(repository, row.getTargetLocale())
            : locales.findByRepositoryIdAndLocaleId(repository.getId(), row.getLocaleId());
    if (locale == null
        || (row.getTargetLocale() != null
            && !row.getTargetLocale().equals(locale.getLocale().getBcp47Tag()))) {
      throw invalid("Locale must match a configured repository locale");
    }
    if (locale.getLocale().getId().equals(repository.getSourceLocale().getId())) {
      throw invalid("Translation rows must use target locales only");
    }
    return locale;
  }

  private void validateTranslation(TranslationPlan plan, boolean dryRun) {
    var row = plan.row;
    if (row.getTarget() == null) return;
    try {
      integrity.checkProspectiveTranslation(
          plan.source.proposed, row.getTarget(), plan.locale.getLocale().getBcp47Tag());
    } catch (IntegrityCheckException failed) {
      throw new ResponseStatusException(
          HttpStatus.UNPROCESSABLE_ENTITY,
          "Proposed target failed translation integrity checks at row " + plan.index);
    }
    if (plan.source.destination != null) {
      long unitId = plan.source.destination.getId();
      long localeId = plan.locale.getLocale().getId();
      plan.current =
          dryRun
              ? currents.findByLocale_IdAndTmTextUnit_Id(localeId, unitId)
              : currents.findForUpdateByLocaleIdAndTmTextUnitId(localeId, unitId);
      if (!dryRun && plan.current != null)
        entities.refresh(plan.current, LockModeType.PESSIMISTIC_WRITE);
    }
    if (row.getTmTextUnitCurrentVariantId() != null
        && (plan.current == null
            || !row.getTmTextUnitCurrentVariantId().equals(plan.current.getId()))) {
      throw conflict("Current translation row changed; export again");
    }
    var variant = plan.current == null ? null : plan.current.getTmTextUnitVariant();
    if (variant != null && matches(variant, plan)) {
      plan.action = "UNCHANGED";
      return;
    }
    if (plan.current != null) {
      if (variant == null || plan.current.getUpdatePolicy() != TranslationUpdatePolicy.NORMAL) {
        throw conflict("Destination has a deletion or update policy; use the translation editor");
      }
      if (!Objects.equals(row.getTmTextUnitVariantId(), variant.getId())) {
        throw conflict(
            "tmTextUnitVariantId must match the current destination variant before updating");
      }
      plan.action = "UPDATED";
    } else {
      if (row.getTmTextUnitVariantId() != null)
        throw conflict("Expected translation no longer exists");
      plan.action = "CREATED";
    }
  }

  private static boolean matches(TMTextUnitVariant variant, TranslationPlan plan) {
    return Objects.equals(variant.getContent(), plan.row.getTarget())
        && Objects.equals(variant.getComment(), plan.row.getTargetComment())
        && variant.getStatus() == plan.status()
        && variant.isIncludedInLocalizedFile() == plan.row.isIncludedInLocalizedFile();
  }

  private void verifyStored(List<TranslationPlan> plans, List<RowResult> results) {
    entities.flush();
    entities.clear();
    for (int i = 0; i < plans.size(); i++) {
      var plan = plans.get(i);
      if (plan.row.getTarget() == null) continue;
      var result = results.get(i);
      var stored =
          currents.findByLocale_IdAndTmTextUnit_Id(result.localeId(), result.tmTextUnitId());
      if (stored == null
          || stored.getTmTextUnitVariant() == null
          || !Objects.equals(stored.getId(), result.tmTextUnitCurrentVariantId())
          || !Objects.equals(stored.getTmTextUnitVariant().getId(), result.tmTextUnitVariantId())
          || !matches(stored.getTmTextUnitVariant(), plan)) {
        throw new IllegalStateException("Text-unit upsert read-after-write verification failed");
      }
    }
  }

  private record SourceKey(Long assetId, String md5) {}

  private static class SourcePlan {
    final TMTextUnit proposed;
    final boolean created;
    TMTextUnit destination;

    SourcePlan(TMTextUnit proposed, TMTextUnit destination) {
      this.proposed = proposed;
      this.destination = destination;
      this.created = destination == null;
    }
  }

  private static class TranslationPlan {
    final int index;
    final TextUnitDTO row;
    final SourcePlan source;
    final RepositoryLocale locale;
    TMTextUnitCurrentVariant current;
    String action = "NONE";

    TranslationPlan(int index, TextUnitDTO row, SourcePlan source, RepositoryLocale locale) {
      this.index = index;
      this.row = row;
      this.source = source;
      this.locale = locale;
    }

    TMTextUnitVariant.Status status() {
      return row.getStatus() == null ? TMTextUnitVariant.Status.REVIEW_NEEDED : row.getStatus();
    }
  }
}
