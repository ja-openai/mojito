package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.io.Serializable;

@Entity
@Table(
    name = "asset_localize_fanout_child",
    // Preserve the primary key's parent-first order for child lookups.
    uniqueConstraints = @UniqueConstraint(columnNames = {"parent_task_id", "slot_ordinal"}))
@IdClass(AssetLocalizeFanoutChild.Key.class)
public class AssetLocalizeFanoutChild {

  @Id
  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(
      name = "parent_task_id",
      nullable = false,
      foreignKey = @ForeignKey(name = "FK__ASSET_FANOUT_CHILD__PARENT"))
  private AssetLocalizeFanout parent;

  @Id
  @Column(name = "slot_ordinal", nullable = false)
  private int slotOrdinal;

  @Column(name = "child_task_id", nullable = false, unique = true)
  private Long childTaskId;

  @Column(name = "queue_job_id", nullable = false, unique = true)
  private Long queueJobId;

  @Column(name = "output_tag", nullable = false)
  private String outputTag;

  public record Key(Long parent, int slotOrdinal) implements Serializable {}
}
