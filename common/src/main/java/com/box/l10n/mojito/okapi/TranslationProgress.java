package com.box.l10n.mojito.okapi;

/** Exact-locale coverage of the distinct text units requested by one localized asset pull. */
public record TranslationProgress(int total, int translated, int accepted, boolean complete) {}
