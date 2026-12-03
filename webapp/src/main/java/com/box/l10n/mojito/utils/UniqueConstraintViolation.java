package com.box.l10n.mojito.utils;

import org.hibernate.exception.ConstraintViolationException;

public final class UniqueConstraintViolation {
  private UniqueConstraintViolation() {}

  public static boolean matches(Throwable failure, String expectedName) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      if (cause instanceof ConstraintViolationException violation) {
        String constraint = violation.getConstraintName();
        if (constraint == null) continue;
        String name = constraint.replace("\"", "").replace("`", "");
        return expectedName.equalsIgnoreCase(name.substring(name.lastIndexOf('.') + 1));
      }
    }
    return false;
  }
}
