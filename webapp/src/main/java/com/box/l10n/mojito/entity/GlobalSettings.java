package com.box.l10n.mojito.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.envers.Audited;
import org.hibernate.type.SqlTypes;

@Entity
@Audited(withModifiedFlag = true)
@Table(name = "global_settings")
@DynamicUpdate // The two settings forms save their columns independently.
public class GlobalSettings {

  public static final long ID = 1L;

  @Id private Long id = ID;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "generation_excluded_locale_tags_json", nullable = false)
  private List<String> generationExcludedLocaleTags = List.of();

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "translation_target_locale_tags_json", nullable = false)
  private List<String> translationTargetLocaleTags = List.of();

  public List<String> getTranslationTargetLocaleTags() {
    return translationTargetLocaleTags;
  }

  public void setTranslationTargetLocaleTags(List<String> translationTargetLocaleTags) {
    this.translationTargetLocaleTags = List.copyOf(translationTargetLocaleTags);
  }

  public List<String> getGenerationExcludedLocaleTags() {
    return generationExcludedLocaleTags;
  }

  public void setGenerationExcludedLocaleTags(List<String> generationExcludedLocaleTags) {
    this.generationExcludedLocaleTags = List.copyOf(generationExcludedLocaleTags);
  }
}
