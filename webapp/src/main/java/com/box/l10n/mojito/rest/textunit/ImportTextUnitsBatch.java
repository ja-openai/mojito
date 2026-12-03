package com.box.l10n.mojito.rest.textunit;

import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.util.List;

public record ImportTextUnitsBatch(
    List<TextUnitDTO> textUnits,
    boolean integrityCheckSkipped,
    boolean integrityCheckKeepStatusIfFailedAndSameTarget,
    String mode) {
  public ImportTextUnitsBatch {
    if (textUnits == null) {
      throw new IllegalArgumentException("textUnits must not be null");
    }
    if (mode != null && !"TRANSLATIONS_ONLY".equals(mode)) {
      throw new IllegalArgumentException("Unsupported translation import mode");
    }
  }
}
