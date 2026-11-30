package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;

import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.utils.UniqueConstraintViolation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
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
  private static final int MAX_TOTAL_CHARACTERS = 4_000_000;
  private final SourceChangeTransactionService sourceChangeTransactionService;
  private final UserService userService;

  public SourceChangeService(
      SourceChangeTransactionService sourceChangeTransactionService, UserService userService) {
    this.sourceChangeTransactionService = sourceChangeTransactionService;
    this.userService = userService;
  }

  public SourceChangeSaveResult save(SourceChangeBundle request) {
    User operator = requireCurrentAdmin();
    validate(request);
    boolean dryRun = !Boolean.FALSE.equals(request.dryRun());
    var results = new ArrayList<SourceChangeItemResult>();
    for (SourceChangeItem source : request.strings()) {
      try {
        results.add(
            dryRun
                ? sourceChangeTransactionService.preview(request.importId(), source, operator)
                : sourceChangeTransactionService.save(request.importId(), source, operator));
      } catch (ResponseStatusException failure) {
        SourceChangeItemStatus status =
            failure.getStatusCode().value() == 409
                ? SourceChangeItemStatus.CONFLICT
                : SourceChangeItemStatus.INVALID;
        results.add(
            status == SourceChangeItemStatus.CONFLICT && !dryRun
                ? replayOrConflict(request.importId(), source, operator, failure.getReason())
                : failed(source, status, failure.getReason()));
      } catch (ConcurrencyFailureException | DataIntegrityViolationException failure) {
        if (failure instanceof DataIntegrityViolationException
            && !UniqueConstraintViolation.matches(failure, "UK__SOURCE_CHANGE_RECEIPT__IMPORT_ITEM")
            && !UniqueConstraintViolation.matches(failure, "UK__TM_TEXT_UNIT__MD5__TM_ID__ASSET_ID")
            && !UniqueConstraintViolation.matches(failure, "UK__TM_TEXT_UNIT_ID__LOCALE_ID")) {
          throw failure;
        }
        results.add(
            replayOrConflict(
                request.importId(),
                source,
                operator,
                "Source or translations changed concurrently; preview again or retry the identical import"));
      }
    }
    return new SourceChangeSaveResult(request.importId(), dryRun, List.copyOf(results));
  }

  private SourceChangeItemResult replayOrConflict(
      String importId, SourceChangeItem source, User operator, String message) {
    // A concurrent identical apply may have committed since this attempt first checked.
    try {
      SourceChangeItemResult committed =
          sourceChangeTransactionService.replayCommitted(importId, source, operator);
      return committed == null
          ? failed(source, SourceChangeItemStatus.CONFLICT, message)
          : committed;
    } catch (ResponseStatusException differentRequest) {
      return failed(source, SourceChangeItemStatus.CONFLICT, differentRequest.getReason());
    }
  }

  private static SourceChangeItemResult failed(
      SourceChangeItem source, SourceChangeItemStatus status, String message) {
    return new SourceChangeItemResult(
        source.itemId(), source.tmTextUnitId(), null, status, List.of(), message);
  }

  public User requireCurrentAdmin() {
    if (!userService.isCurrentUserAdmin()) throw new AccessDeniedException("Admin role required");
    return userService
        .getCurrentUser()
        .filter(user -> Boolean.TRUE.equals(user.getEnabled()))
        .orElseThrow(() -> new AccessDeniedException("Enabled admin user required"));
  }

  private static void validate(SourceChangeBundle request) {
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
    for (SourceChangeItem source : request.strings()) {
      size += validateItem(source);
      if (!items.add(source.itemId())) throw invalid("Duplicate itemId");
      if (!sourceIds.add(source.tmTextUnitId())) throw invalid("Duplicate source in import");
      if (size > MAX_TOTAL_CHARACTERS) throw invalid("Bundle exceeds aggregate text limit");
    }
  }

  private static long validateItem(SourceChangeItem source) {
    if (source == null) throw invalid("strings must not contain null entries");
    if (source.itemId() == null || !source.itemId().matches("[A-Za-z0-9][A-Za-z0-9:_.-]{0,127}"))
      throw invalid("Invalid itemId");
    positive(source.tmTextUnitId(), "tmTextUnitId");
    positive(source.assetId(), "assetId");
    if (source.name() == null || source.source() == null || source.newSource() == null)
      throw invalid("name, source and newSource are required");
    if (source.translations() == null || source.translations().size() > MAX_LOCALES)
      throw invalid("translations must be an array of at most " + MAX_LOCALES + " locales");
    long size =
        textSize(
            source.name(),
            source.source(),
            source.newSource(),
            source.comment(),
            source.assetPath(),
            source.repositoryName(),
            source.pluralForm(),
            source.pluralFormOther());
    var locales = new HashSet<Long>();
    for (SourceChangeTranslation translation : source.translations()) {
      if (translation == null) throw invalid("translations must not contain null entries");
      positive(translation.localeId(), "localeId");
      if (!locales.add(translation.localeId())) throw invalid("Duplicate locale in source");
      if (translation.locale() == null || translation.decision() == null)
        throw invalid("locale and decision are required");
      size +=
          textSize(
              translation.locale(),
              translation.target(),
              translation.newTarget(),
              translation.targetComment());
    }
    return size;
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

  private static void positive(Long id, String field) {
    if (id == null || id <= 0) throw invalid(field + " must be positive");
  }

  static ResponseStatusException invalid(String message) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
  }

  static ResponseStatusException conflict(String message) {
    return new ResponseStatusException(HttpStatus.CONFLICT, message);
  }
}
