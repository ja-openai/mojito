package com.box.l10n.mojito.rest.sourcechange;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/** A misspelled write instruction must not silently change a batch. */
interface SourceChangeInput {
  @JsonAnySetter
  default void rejectUnknownField(String name, Object value) {
    throw new IllegalArgumentException("Unsupported source-change field: " + name);
  }
}
