package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(
    name = "asset_localize_fanout",
    indexes =
        @Index(
            name = "I__ASSET_FANOUT__DUE",
            columnList = "state, next_attempt_at, parent_task_id"))
public class AssetLocalizeFanout {

  @Id
  @Column(name = "parent_task_id", nullable = false)
  private Long parentTaskId;

  @Column(name = "input_blob_name", length = 128, nullable = false, unique = true)
  private String inputBlobName;

  @Column(name = "input_sha256", columnDefinition = "char(64)", nullable = false)
  private String inputSha256;

  @Column(name = "slot_count", nullable = false)
  private int slotCount;

  @Column(name = "state", length = 16, nullable = false)
  private String state;

  @Column(name = "next_attempt_at", nullable = false)
  private Instant nextAttemptAt;

  @Column(name = "created_date", nullable = false)
  private Instant createdDate;

  @Column(name = "updated_date", nullable = false)
  private Instant updatedDate;
}
