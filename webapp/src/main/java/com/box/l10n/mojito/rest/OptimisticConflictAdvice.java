package com.box.l10n.mojito.rest;

import jakarta.persistence.OptimisticLockException;
import java.util.Map;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** A stale write is a recoverable client conflict, including failures raised during commit. */
@RestControllerAdvice(basePackages = "com.box.l10n.mojito.rest")
public class OptimisticConflictAdvice {
  @ExceptionHandler({OptimisticLockingFailureException.class, OptimisticLockException.class})
  public ResponseEntity<Map<String, Object>> conflict(RuntimeException failure) {
    return ResponseEntity.status(HttpStatus.CONFLICT)
        .body(
            Map.of(
                "status", 409,
                "error", "Conflict",
                "message", "The data changed while saving. Refresh and retry."));
  }
}
