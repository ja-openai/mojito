package com.box.l10n.mojito.service.tm;

import com.box.l10n.mojito.entity.TMTextUnitVariant;

public record CurrentTranslationSnapshot(
    String source,
    String sourceComment,
    Long currentVariantId,
    Long variantId,
    String target,
    TMTextUnitVariant.Status status,
    Boolean includedInLocalizedFile) {}
