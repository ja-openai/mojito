package com.box.l10n.mojito.rest;

import com.box.l10n.mojito.rest.repository.GlobalGenerationWS;
import com.box.l10n.mojito.rest.repository.GlobalTranslationLocalesWS;
import com.box.l10n.mojito.rest.repository.RepositoryGenerationWS;
import com.box.l10n.mojito.rest.repository.RepositorySettingsWS;
import com.box.l10n.mojito.rest.repository.RepositoryTargetLocalesWS;
import com.box.l10n.mojito.rest.repository.RepositoryTranslationContextWS;
import com.box.l10n.mojito.rest.repository.RepositoryWS;
import com.box.l10n.mojito.rest.textunit.AiTranslateAutomationWS;
import java.sql.SQLException;
import java.util.Map;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Competing creation can reach a unique constraint before the final settings revision check. */
@RestControllerAdvice(
    basePackages = "com.box.l10n.mojito.rest.integrityconfig",
    assignableTypes = {
      RepositoryWS.class,
      RepositorySettingsWS.class,
      RepositoryTargetLocalesWS.class,
      RepositoryGenerationWS.class,
      RepositoryTranslationContextWS.class,
      GlobalTranslationLocalesWS.class,
      GlobalGenerationWS.class,
      AiTranslateAutomationWS.class
    })
public class SettingsConflictAdvice {
  @ExceptionHandler({DataIntegrityViolationException.class, ConstraintViolationException.class})
  public ResponseEntity<Map<String, Object>> conflict(RuntimeException failure) {
    if (!isDuplicate(failure)) throw failure;
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            Map.of(
                "status", 409,
                "error", "Conflict",
                "message", "A matching setting already exists. Refresh and retry."));
  }

  private boolean isDuplicate(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof DuplicateKeyException) return true;
      if (cause instanceof SQLException sql
          && ("23505".equals(sql.getSQLState())
              || ("23000".equals(sql.getSQLState()) && sql.getErrorCode() == 1062))) return true;
      if (cause.getCause() == cause) break;
    }
    return false;
  }
}
