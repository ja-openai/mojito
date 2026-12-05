package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "generation_settings")
public class GlobalGenerationSettings {

  public static final long ID = 1L;

  @Id private Long id = ID;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "excluded_locale_tags_json", nullable = false)
  private List<String> excludedLocaleTags = List.of();

  public List<String> getExcludedLocaleTags() {
    return excludedLocaleTags;
  }

  public void setExcludedLocaleTags(List<String> excludedLocaleTags) {
    this.excludedLocaleTags = List.copyOf(excludedLocaleTags);
  }
}
