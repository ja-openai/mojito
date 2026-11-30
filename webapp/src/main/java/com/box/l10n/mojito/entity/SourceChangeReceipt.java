package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.ZonedDateTime;
import org.hibernate.annotations.Immutable;

/** An immutable successful item receipt, committed with the source or review-project writes. */
@Entity
@Immutable
@Table(
    name = "source_change_receipt",
    indexes = {
      @Index(
          name = "UK__SOURCE_CHANGE_RECEIPT__IMPORT_ITEM",
          columnList = "import_id,item_id",
          unique = true)
    })
public class SourceChangeReceipt extends BaseEntity {
  @Column(name = "import_id", nullable = false, length = 36, updatable = false)
  private String importId;

  @Column(name = "item_id", nullable = false, length = 128, updatable = false)
  private String itemId;

  @Column(name = "payload_hash", nullable = false, length = 64, updatable = false)
  private String payloadHash;

  @Column(name = "result_json", nullable = false, length = Integer.MAX_VALUE, updatable = false)
  private String resultJson;

  @Column(name = "created_date", nullable = false, updatable = false)
  private ZonedDateTime createdDate;

  @Column(name = "operator_user_id", nullable = false, updatable = false)
  private Long operatorUserId;

  protected SourceChangeReceipt() {}

  public SourceChangeReceipt(
      String importId, String itemId, String payloadHash, String resultJson, Long operatorUserId) {
    this.importId = importId;
    this.itemId = itemId;
    this.payloadHash = payloadHash;
    this.resultJson = resultJson;
    this.operatorUserId = operatorUserId;
    this.createdDate = ZonedDateTime.now(java.time.ZoneOffset.UTC);
  }

  public String getImportId() {
    return importId;
  }

  public String getItemId() {
    return itemId;
  }

  public String getPayloadHash() {
    return payloadHash;
  }

  public String getResultJson() {
    return resultJson;
  }

  public ZonedDateTime getCreatedDate() {
    return createdDate;
  }

  public Long getOperatorUserId() {
    return operatorUserId;
  }
}
