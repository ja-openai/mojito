package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;

@Entity
@Table(name = "generation_settings")
public class GlobalGenerationSettings {

  public static final long ID = 1L;

  @Id private Long id = ID;

  @Convert(converter = GenerationExcludedLocaleTagsConverter.class)
  @Column(name = "excluded_locale_tags_json", nullable = false, length = Integer.MAX_VALUE)
  private List<String> excludedLocaleTags = List.of();

  public List<String> getExcludedLocaleTags() {
    return excludedLocaleTags;
  }

  public void setExcludedLocaleTags(List<String> excludedLocaleTags) {
    this.excludedLocaleTags = List.copyOf(excludedLocaleTags);
  }
}
