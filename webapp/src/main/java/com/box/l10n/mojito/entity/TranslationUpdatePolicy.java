package com.box.l10n.mojito.entity;

/** Controls writes independently from the translation's review status. */
public enum TranslationUpdatePolicy {
  NORMAL,
  PRESERVE,
  READ_ONLY
}
