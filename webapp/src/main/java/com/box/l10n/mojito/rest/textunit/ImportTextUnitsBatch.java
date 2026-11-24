package com.box.l10n.mojito.rest.textunit;

import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.util.List;

public class ImportTextUnitsBatch {

  public enum Mode {
    TRANSLATIONS_ONLY,
    UPSERT
  }

  Mode mode = Mode.TRANSLATIONS_ONLY;
  boolean dryRun = true;

  boolean integrityCheckSkipped = false;
  boolean integrityCheckKeepStatusIfFailedAndSameTarget = false;
  List<TextUnitDTO> textUnits;

  public Mode getMode() {
    return mode;
  }

  public void setMode(Mode mode) {
    this.mode = mode == null ? Mode.TRANSLATIONS_ONLY : mode;
  }

  /** Applies only to UPSERT; legacy translation imports remain asynchronous. */
  public boolean isDryRun() {
    return dryRun;
  }

  public void setDryRun(Boolean dryRun) {
    this.dryRun = !Boolean.FALSE.equals(dryRun);
  }

  public boolean isIntegrityCheckSkipped() {
    return integrityCheckSkipped;
  }

  public void setIntegrityCheckSkipped(boolean integrityCheckSkipped) {
    this.integrityCheckSkipped = integrityCheckSkipped;
  }

  public boolean isIntegrityCheckKeepStatusIfFailedAndSameTarget() {
    return integrityCheckKeepStatusIfFailedAndSameTarget;
  }

  public void setIntegrityCheckKeepStatusIfFailedAndSameTarget(
      boolean integrityCheckKeepStatusIfFailedAndSameTarget) {
    this.integrityCheckKeepStatusIfFailedAndSameTarget =
        integrityCheckKeepStatusIfFailedAndSameTarget;
  }

  public List<TextUnitDTO> getTextUnits() {
    return textUnits;
  }

  public void setTextUnits(List<TextUnitDTO> textUnits) {
    this.textUnits = textUnits;
  }
}
