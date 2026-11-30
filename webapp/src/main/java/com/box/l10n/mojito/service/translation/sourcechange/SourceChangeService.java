package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;

import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.security.user.UserService;
import jakarta.persistence.PersistenceException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Coordinates bounded source transactions. A failed source never rolls back earlier sources. */
@Service
public class SourceChangeService {
  public static final int MAX_STRINGS = 100;
  public static final int MAX_LOCALES = 250;
  public static final int MAX_TEXT_CHARACTERS = 100_000;
  public static final int MAX_TOTAL_CHARACTERS = 4_000_000;
  private static final Logger logger = LoggerFactory.getLogger(SourceChangeService.class);
  private final SourceChangeExportService exports;
  private final SourceChangeTransactionService transactions;
  private final SourceChangeReviewService reviews;
  private final UserService users;

  public SourceChangeService(
      SourceChangeExportService exports,
      SourceChangeTransactionService transactions,
      SourceChangeReviewService reviews,
      UserService users) {
    this.exports = exports;
    this.transactions = transactions;
    this.reviews = reviews;
    this.users = users;
  }

  public ImportRequest export(ExportRequest request) {
    requireCurrentAdmin();
    if (request == null
        || request.tmTextUnitIds() == null
        || request.tmTextUnitIds().isEmpty()
        || request.tmTextUnitIds().size() > MAX_STRINGS) {
      throw invalid("tmTextUnitIds must contain between 1 and " + MAX_STRINGS + " IDs");
    }
    var ids = new HashSet<Long>();
    for (Long id : request.tmTextUnitIds()) {
      positive(id, "tmTextUnitId");
      if (!ids.add(id)) throw invalid("Duplicate tmTextUnitId");
    }
    validateLocales(request.locales());
    ImportRequest result = exports.export(request);
    validate(result);
    return result;
  }

  public Result save(ImportRequest request) {
    User operator = requireCurrentAdmin();
    validate(request);
    boolean dryRun = !Boolean.FALSE.equals(request.dryRun());
    var results = new ArrayList<SourceResult>();
    for (SourceBundle source : request.strings()) {
      try {
        results.add(
            dryRun
                ? transactions.preview(request.importId(), source, operator)
                : transactions.save(request.importId(), source, operator));
      } catch (ResponseStatusException failure) {
        ItemStatus status =
            failure.getStatusCode().value() == 409 ? ItemStatus.CONFLICT : ItemStatus.INVALID;
        results.add(failed(source, status, failure.getReason()));
      } catch (DataAccessException | PersistenceException failure) {
        // A concurrent identical import may have committed the same unique receipt.
        // This read runs outside the rolled-back attempt; never retry against changed baselines.
        try {
          SourceResult committed =
              transactions.replayCommitted(request.importId(), source, operator);
          if (committed != null) {
            results.add(committed);
            continue;
          }
        } catch (ResponseStatusException mismatch) {
          results.add(failed(source, ItemStatus.CONFLICT, mismatch.getReason()));
          continue;
        }
        logger.warn(
            "Source-change transaction conflicted for import {} item {}",
            request.importId(),
            source.itemId(),
            failure);
        results.add(
            failed(
                source,
                ItemStatus.CONFLICT,
                "Source or translations changed concurrently; export again or retry the identical import"));
      }
    }
    ReviewResult review;
    try {
      review =
          reviews.create(request.importId(), request.reviewProject(), results, operator, dryRun);
    } catch (RuntimeException failure) {
      logger.warn(
          "Source-change review creation failed for import {}", request.importId(), failure);
      review =
          new ReviewResult(
              "FAILED",
              List.of(),
              "Source results are retained. Retry the same import to retry review creation.");
    }
    return new Result(request.importId(), dryRun, List.copyOf(results), review);
  }

  private static SourceResult failed(SourceBundle source, ItemStatus status, String message) {
    return new SourceResult(
        source.itemId(), source.tmTextUnitId(), null, status, List.of(), message);
  }

  public User requireCurrentAdmin() {
    if (!users.isCurrentUserAdmin()) throw new AccessDeniedException("Admin role required");
    return users
        .getCurrentUser()
        .filter(user -> Boolean.TRUE.equals(user.getEnabled()))
        .orElseThrow(() -> new AccessDeniedException("Enabled admin user required"));
  }

  static void validate(ImportRequest request) {
    if (request == null || request.importId() == null) throw invalid("importId is required");
    try {
      if (!UUID.fromString(request.importId()).toString().equals(request.importId()))
        throw invalid("importId must be a canonical UUID");
    } catch (IllegalArgumentException failure) {
      throw invalid("importId must be a canonical UUID");
    }
    if (request.strings() == null
        || request.strings().isEmpty()
        || request.strings().size() > MAX_STRINGS) {
      throw invalid("strings must contain between 1 and " + MAX_STRINGS + " sources");
    }
    long size = 0;
    var items = new HashSet<String>();
    var sourceIds = new HashSet<Long>();
    for (SourceBundle source : request.strings()) {
      if (source == null) throw invalid("strings must not contain null entries");
      if (source.itemId() == null
          || !source.itemId().matches("[A-Za-z0-9][A-Za-z0-9:_.-]{0,127}")
          || source.itemId().startsWith("review:")) throw invalid("Invalid or reserved itemId");
      if (!items.add(source.itemId())) throw invalid("Duplicate itemId");
      positive(source.tmTextUnitId(), "tmTextUnitId");
      positive(source.assetId(), "assetId");
      if (!sourceIds.add(source.tmTextUnitId())) throw invalid("Duplicate source in import");
      if (source.name() == null || source.source() == null || source.newSource() == null)
        throw invalid("name, source and newSource are required");
      if (source.destinationFingerprint() != null
          && !source.destinationFingerprint().matches("[a-f0-9]{64}"))
        throw invalid("destinationFingerprint must be a SHA-256 fingerprint from preview");
      if (source.translations() == null || source.translations().size() > MAX_LOCALES)
        throw invalid("translations must be an array of at most " + MAX_LOCALES + " locales");
      size +=
          textSize(
              source.name(),
              source.source(),
              source.newSource(),
              source.comment(),
              source.assetPath(),
              source.repositoryName(),
              source.pluralForm(),
              source.pluralFormOther(),
              source.destinationFingerprint());
      var locales = new HashSet<Long>();
      for (Translation translation : source.translations()) {
        if (translation == null) throw invalid("translations must not contain null entries");
        positive(translation.localeId(), "localeId");
        if (!locales.add(translation.localeId())) throw invalid("Duplicate locale in source");
        if (translation.locale() == null
            || translation.decision() == null
            || translation.updatePolicy() == null)
          throw invalid("locale, decision and updatePolicy are required");
        size +=
            textSize(
                translation.locale(),
                translation.target(),
                translation.newTarget(),
                translation.targetComment());
      }
      if (size > MAX_TOTAL_CHARACTERS) throw invalid("Bundle exceeds aggregate text limit");
    }
    if (request.reviewProject() != null) {
      ReviewProjectOptions review = request.reviewProject();
      if (review.name() == null || review.name().isBlank() || review.name().length() > 255)
        throw invalid("Review project name must contain 1 to 255 characters");
      validateLocales(review.locales());
      if (review.locales() != null) {
        var bundleLocales =
            request.strings().stream()
                .flatMap(source -> source.translations().stream())
                .map(Translation::locale)
                .collect(java.util.stream.Collectors.toSet());
        if (!bundleLocales.containsAll(review.locales()))
          throw invalid("Review locales must be present in the bundle");
      }
      if (review.teamId() != null) positive(review.teamId(), "teamId");
    }
  }

  private static long textSize(String... fields) {
    long size = 0;
    for (String field : fields) {
      if (field != null) {
        if (field.length() > MAX_TEXT_CHARACTERS)
          throw invalid("Text field exceeds character limit");
        size += field.length();
      }
    }
    return size;
  }

  static void validateLocales(List<String> locales) {
    if (locales == null) return;
    if (locales.size() > MAX_LOCALES) throw invalid("Too many locales");
    var seen = new HashSet<String>();
    for (String locale : locales) {
      if (locale == null || locale.isBlank() || locale.length() > 64 || !seen.add(locale))
        throw invalid("Locales must be unique nonblank language tags");
    }
  }

  static void positive(Long id, String field) {
    if (id == null || id <= 0) throw invalid(field + " must be positive");
  }

  static ResponseStatusException invalid(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  static ResponseStatusException conflict(String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, message);
  }
}
