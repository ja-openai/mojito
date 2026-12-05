package com.box.l10n.mojito.service.review;

public class ReviewProjectCurrentVariantConflictException extends RuntimeException {

  private final Long expectedVariantId;
  private final Long currentVariantId;
  private final GetProjectDetailView.ReviewProjectTextUnit currentTextUnit;
  private final Long reviewProjectTextUnitId;

  public ReviewProjectCurrentVariantConflictException(
      Long expectedVariantId,
      Long currentVariantId,
      GetProjectDetailView.ReviewProjectTextUnit currentTextUnit) {
    super("Current TM text unit variant changed");
    this.expectedVariantId = expectedVariantId;
    this.currentVariantId = currentVariantId;
    this.currentTextUnit = currentTextUnit;
    this.reviewProjectTextUnitId = currentTextUnit == null ? null : currentTextUnit.id();
  }

  /** The failed transaction must roll back before the current review row can be returned. */
  public ReviewProjectCurrentVariantConflictException(
      Long reviewProjectTextUnitId, Throwable cause) {
    super("Current TM text unit variant changed", cause);
    this.expectedVariantId = null;
    this.currentVariantId = null;
    this.currentTextUnit = null;
    this.reviewProjectTextUnitId = reviewProjectTextUnitId;
  }

  public Long getReviewProjectTextUnitId() {
    return reviewProjectTextUnitId;
  }

  public Long getExpectedVariantId() {
    return expectedVariantId;
  }

  public Long getCurrentVariantId() {
    return currentVariantId;
  }

  public GetProjectDetailView.ReviewProjectTextUnit getCurrentTextUnit() {
    return currentTextUnit;
  }
}
