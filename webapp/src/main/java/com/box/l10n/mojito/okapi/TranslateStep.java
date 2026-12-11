package com.box.l10n.mojito.okapi;

import com.box.l10n.mojito.okapi.filters.RemoveUntranslatedStategyAnnotation;
import com.box.l10n.mojito.okapi.filters.RemoveUntranslatedStrategy;
import com.box.l10n.mojito.okapi.steps.AbstractMd5ComputationStep;
import com.box.l10n.mojito.okapi.steps.OutputDocumentPostProcessingAnnotation;
import com.box.l10n.mojito.service.tm.TranslatorWithInheritance;
import com.box.l10n.mojito.service.tm.search.TextUnitDTO;
import java.util.ArrayList;
import java.util.List;
import net.sf.okapi.common.Event;
import net.sf.okapi.common.LocaleId;
import net.sf.okapi.common.pipeline.annotations.StepParameterMapping;
import net.sf.okapi.common.pipeline.annotations.StepParameterType;
import net.sf.okapi.common.resource.Property;
import net.sf.okapi.common.resource.RawDocument;
import net.sf.okapi.common.resource.TextContainer;
import net.sf.okapi.common.resource.TextFragment;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Configurable;

/**
 * @author aloison
 */
@Configurable
public class TranslateStep extends AbstractMd5ComputationStep {

  static Logger logger = LoggerFactory.getLogger(TranslateStep.class);

  TranslatorWithInheritance translatorWithInheritance;
  LocaleId targetLocale;
  InheritanceMode inheritanceMode;
  RawDocument rawDocument;
  boolean saveUsedTmTextUnitVariantIds = false;

  /**
   * This is the list of ids that have been used to generate the localized file and it can contain
   * duplicates. (for file that contain dupliacted entries)
   */
  List<Long> usedTmTextUnitVariantIds = new ArrayList<>();

  public TranslateStep(
      TranslatorWithInheritance translatorWithInheritance,
      InheritanceMode inheritanceMode,
      boolean saveUsedTmTextUnitVariantIds) {
    this.translatorWithInheritance = translatorWithInheritance;
    this.inheritanceMode = inheritanceMode;
    this.saveUsedTmTextUnitVariantIds = saveUsedTmTextUnitVariantIds;
  }

  @SuppressWarnings("deprecation")
  @StepParameterMapping(parameterType = StepParameterType.TARGET_LOCALE)
  public void setTargetLocale(LocaleId targetLocale) {
    this.targetLocale = targetLocale;
  }

  @StepParameterMapping(parameterType = StepParameterType.INPUT_RAWDOC)
  public void setInputDocument(RawDocument rawDocument) {
    this.rawDocument = rawDocument;
  }

  @Override
  public String getName() {
    return "Text units translation";
  }

  @Override
  public String getDescription() {
    return "Populates the target with the translations of the TM."
        + " Expects: raw document. Sends back: original events.";
  }

  @Override
  protected Event handleTextUnit(Event event) {
    event = super.handleTextUnit(event);

    if (textUnit.isTranslatable()) {

      TextUnitDTO textUnitDTO = translatorWithInheritance.getTextUnitDTO(md5);

      if (saveUsedTmTextUnitVariantIds && textUnitDTO != null) {
        usedTmTextUnitVariantIds.add(textUnitDTO.getTmTextUnitVariantId());
      }

      String translation =
          translatorWithInheritance.getTranslationFromTextUnitDTO(textUnitDTO, source);

      if (translation == null && InheritanceMode.REMOVE_UNTRANSLATED.equals(inheritanceMode)) {
        logger.debug("Remove untranslated text unit");

        switch (getRemoveUntranslatedStrategyFromAnnotation()) {
          case NOOP_EVENT:
            event = Event.createNoopEvent();
            break;
          case PLACEHOLDER_AND_POST_PROCESSING:
            logger.debug("Set untranslated placeholder for text unit with name: {}", name);
            textUnit.setTarget(
                targetLocale,
                new TextContainer(RemoveUntranslatedStrategy.UNTRANSLATED_PLACEHOLDER));
            setOutputDocumentPostProcessingRemoveUntranslated();
            break;
        }

      } else {

        if (!shouldConvertToHtmlCodes) {
          // This is Mojito's original behavior, just write a raw string as target
          //
          // Nested document part are not properly handled as the placeholder is written in raw
          // string format (eg. [#$dp1]).
          logger.debug(
              "Set translation for text unit with name: {}, translation: {}", name, translation);
          textUnit.setTarget(
              targetLocale, textUnitUtils.createTargetTextContainer(textUnit, translation));
        } else {
          // Newest behavior: the codes are transformed into HTML markup and are passed to
          // downstream
          // systems.
          //
          // Nested document parts can be process properly restored as long as markup is decoded and
          // text fragments recreated with the code information.
          //
          // This is only applied to new filter for now (e.g. HTML), since it would break backward
          // compatibility if applied to existing filters
          TextFragment tf = textUnitUtils.fromCodedHTML(textUnit, translation);
          textUnit.setTarget(targetLocale, new TextContainer(tf));
          logger.debug(
              "Set translation for text unit with name: {}, translation from fragment: {}",
              name,
              tf.toText());
        }
      }
    }

    return event;
  }

  @Override
  protected Event handleDocumentPart(Event event) {
    event = super.handleDocumentPart(event);
    if (documentPartPropertyAnnotation != null) {
      String translation = translatorWithInheritance.getTranslation(source, md5);
      documentPart.setSourceProperty(
          new Property(documentPartPropertyAnnotation.getPropertyKey(), translation));
    }
    return event;
  }

  void setOutputDocumentPostProcessingRemoveUntranslated() {
    OutputDocumentPostProcessingAnnotation annotation =
        rawDocument.getAnnotation(OutputDocumentPostProcessingAnnotation.class);
    if (annotation != null && annotation.getOutputDocumentPostProcessor() != null) {
      annotation.getOutputDocumentPostProcessor().setRemoveUntranslated(true);
    }
  }

  RemoveUntranslatedStrategy getRemoveUntranslatedStrategyFromAnnotation() {
    RemoveUntranslatedStategyAnnotation removeUntranslatedStategyAnnotation =
        rawDocument.getAnnotation(RemoveUntranslatedStategyAnnotation.class);
    return removeUntranslatedStategyAnnotation == null
        ? RemoveUntranslatedStrategy.NOOP_EVENT
        : removeUntranslatedStategyAnnotation.getUntranslatedStrategy();
  }

  public List<Long> getUsedTmTextUnitVariantIds() {
    return usedTmTextUnitVariantIds;
  }
}
