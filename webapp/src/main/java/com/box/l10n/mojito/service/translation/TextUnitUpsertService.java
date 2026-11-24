package com.box.l10n.mojito.service.translation;

import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Imports explicit source identities and translations using the search/batch DTO. */
@Service
public class TextUnitUpsertService {
  public static final int MAX_TEXT_UNITS = 100;
  public static final int MAX_TEXT_CHARACTERS = 100_000;
  public static final int MAX_TOTAL_CHARACTERS = 4_000_000;

  private final TextUnitUpsertTransactionService transactions;
  private final UserService users;

  public TextUnitUpsertService(TextUnitUpsertTransactionService transactions, UserService users) {
    this.transactions = transactions;
    this.users = users;
  }

  public record RowResult(
      int index,
      Long tmTextUnitId,
      Long tmTextUnitCurrentVariantId,
      Long tmTextUnitVariantId,
      Long localeId,
      String sourceAction,
      String translationAction) {}

  public record Result(boolean dryRun, List<RowResult> textUnits) {
    public Result {
      textUnits = List.copyOf(textUnits);
    }
  }

  public Result upsert(List<TextUnitDTO> textUnits, boolean dryRun) {
    User operator = requireCurrentAdmin();
    validate(textUnits);
    try {
      return transactions.upsert(textUnits, operator, dryRun);
    } catch (DataIntegrityViolationException conflict) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Source or translations changed concurrently; preview again");
    }
  }

  public User requireCurrentAdmin() {
    if (!users.isCurrentUserAdmin()) throw new AccessDeniedException("Admin role required");
    return users
        .getCurrentUser()
        .filter(user -> Boolean.TRUE.equals(user.getEnabled()))
        .orElseThrow(() -> new AccessDeniedException("Enabled admin user required"));
  }

  private static void validate(List<TextUnitDTO> rows) {
    if (rows == null || rows.isEmpty() || rows.size() > MAX_TEXT_UNITS) {
      throw invalid("textUnits must contain between 1 and " + MAX_TEXT_UNITS + " rows");
    }
    long size = 0;
    for (TextUnitDTO row : rows) {
      if (row == null) throw invalid("textUnits must not contain null rows");
      positive(row.getAssetId(), "assetId");
      if (row.getName() == null || row.getName().isBlank() || row.getSource() == null) {
        throw invalid("Each row requires name and source");
      }
      optionalPositive(row.getTmTextUnitId(), "tmTextUnitId");
      optionalPositive(row.getTmTextUnitVariantId(), "tmTextUnitVariantId");
      optionalPositive(row.getTmTextUnitCurrentVariantId(), "tmTextUnitCurrentVariantId");
      optionalPositive(row.getLocaleId(), "localeId");
      if (row.getTmTextUnitId() == null
          && (row.getTmTextUnitVariantId() != null
              || row.getTmTextUnitCurrentVariantId() != null)) {
        throw invalid("Clear all three TM IDs when resolving or creating a new source identity");
      }
      if (row.getTarget() == null
          && (row.getTmTextUnitVariantId() != null
              || row.getTmTextUnitCurrentVariantId() != null)) {
        throw invalid("Translation IDs require a target; null target does not delete translations");
      }
      if (row.getTarget() != null && row.getLocaleId() == null && row.getTargetLocale() == null) {
        throw invalid("A target requires localeId or targetLocale");
      }
      for (String value :
          new String[] {
            row.getName(),
            row.getSource(),
            row.getComment(),
            row.getTarget(),
            row.getTargetComment(),
            row.getTargetLocale(),
            row.getRepositoryName(),
            row.getAssetPath(),
            row.getPluralForm(),
            row.getPluralFormOther()
          }) {
        if (value != null) {
          if (value.length() > MAX_TEXT_CHARACTERS)
            throw invalid("Text field exceeds character limit");
          size += value.length();
        }
      }
      if (size > MAX_TOTAL_CHARACTERS) throw invalid("Batch exceeds aggregate text limit");
    }
  }

  private static void optionalPositive(Long id, String field) {
    if (id != null) positive(id, field);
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
