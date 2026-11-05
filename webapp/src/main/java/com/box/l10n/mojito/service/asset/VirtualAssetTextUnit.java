package com.box.l10n.mojito.service.asset;

import com.fasterxml.jackson.annotation.JsonGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.NullNode;

/**
 * @author jaurambault
 */
public class VirtualAssetTextUnit {

  String name;
  String content;
  String comment;

  String pluralForm;
  String pluralFormOther;

  Boolean doNotTranslate;

  private Integer contextPosition;
  private boolean contextPositionSpecified;

  @JsonIgnore
  public Integer getContextPosition() {
    return contextPosition;
  }

  @JsonSetter("contextPosition")
  public void setContextPosition(Integer contextPosition) {
    if (contextPosition != null && contextPosition < 0) {
      throw new IllegalArgumentException("contextPosition must be nonnegative");
    }
    this.contextPosition = contextPosition;
    this.contextPositionSpecified = true;
  }

  @JsonIgnore
  public boolean hasContextPosition() {
    return contextPositionSpecified;
  }

  // Preserve omitted versus explicit null through queued-job and REST-client serialization.
  @JsonGetter("contextPosition")
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public JsonNode contextPositionJson() {
    return !contextPositionSpecified
        ? null
        : contextPosition == null ? NullNode.getInstance() : IntNode.valueOf(contextPosition);
  }

  public String getName() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public String getContent() {
    return content;
  }

  public void setContent(String content) {
    this.content = content;
  }

  public String getComment() {
    return comment;
  }

  public void setComment(String comment) {
    this.comment = comment;
  }

  public String getPluralForm() {
    return pluralForm;
  }

  public void setPluralForm(String pluralForm) {
    this.pluralForm = pluralForm;
  }

  public String getPluralFormOther() {
    return pluralFormOther;
  }

  public void setPluralFormOther(String pluralFormOther) {
    this.pluralFormOther = pluralFormOther;
  }

  public Boolean getDoNotTranslate() {
    return doNotTranslate;
  }

  public void setDoNotTranslate(Boolean doNotTranslate) {
    this.doNotTranslate = doNotTranslate;
  }
}
