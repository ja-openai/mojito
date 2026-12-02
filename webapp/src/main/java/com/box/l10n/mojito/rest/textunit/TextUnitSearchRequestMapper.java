package com.box.l10n.mojito.rest.textunit;

import com.box.l10n.mojito.service.tm.search.SearchType;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcherParameters;

/** Shared Workbench search conversion used by row searches and distinct-source batch exports. */
public final class TextUnitSearchRequestMapper {
  private TextUnitSearchRequestMapper() {}

  public static TextUnitSearcherParameters toParameters(TextUnitSearchBody textUnitSearchBody) {
    TextUnitSearcherParameters textUnitSearcherParameters = new TextUnitSearcherParameters();

    textUnitSearcherParameters.setSearchType(textUnitSearchBody.getSearchType());
    textUnitSearcherParameters.setRepositoryIds(textUnitSearchBody.getRepositoryIds());
    textUnitSearcherParameters.setRepositoryNames(textUnitSearchBody.getRepositoryNames());
    textUnitSearcherParameters.setTmTextUnitIds(textUnitSearchBody.getTmTextUnitIds());
    textUnitSearcherParameters.setTextSearch(textUnitSearchBody.getTextSearch());
    textUnitSearcherParameters.setName(textUnitSearchBody.getName());
    textUnitSearcherParameters.setSource(
        emptyOrString(textUnitSearchBody.getSource(), textUnitSearchBody.getSearchType()));
    textUnitSearcherParameters.setTarget(
        emptyOrString(textUnitSearchBody.getTarget(), textUnitSearchBody.getSearchType()));
    textUnitSearcherParameters.setAssetPath(textUnitSearchBody.getAssetPath());
    textUnitSearcherParameters.setAssetTextUnitUsages(textUnitSearchBody.getAssetTextUnitUsages());
    textUnitSearcherParameters.setPluralFormOther(textUnitSearchBody.getPluralFormOther());
    textUnitSearcherParameters.setPluralFormsFiltered(textUnitSearchBody.isPluralFormFiltered());
    textUnitSearcherParameters.setPluralFormsExcluded(textUnitSearchBody.isPluralFormExcluded());
    textUnitSearcherParameters.setLocaleTags(textUnitSearchBody.getLocaleTags());
    textUnitSearcherParameters.setUsedFilter(textUnitSearchBody.getUsedFilter());
    textUnitSearcherParameters.setStatusFilter(textUnitSearchBody.getStatusFilter());
    textUnitSearcherParameters.setGlossaryStatusFilter(
        textUnitSearchBody.getGlossaryStatusFilter());
    textUnitSearcherParameters.setDoNotTranslateFilter(
        textUnitSearchBody.getDoNotTranslateFilter());
    textUnitSearcherParameters.setTmTextUnitCreatedBefore(
        textUnitSearchBody.getTmTextUnitCreatedBefore());
    textUnitSearcherParameters.setTmTextUnitCreatedAfter(
        textUnitSearchBody.getTmTextUnitCreatedAfter());
    textUnitSearcherParameters.setTmTextUnitVariantCreatedBefore(
        textUnitSearchBody.getTmTextUnitVariantCreatedBefore());
    textUnitSearcherParameters.setTmTextUnitVariantCreatedAfter(
        textUnitSearchBody.getTmTextUnitVariantCreatedAfter());
    textUnitSearcherParameters.setBranchId(textUnitSearchBody.getBranchId());
    textUnitSearcherParameters.setLimit(textUnitSearchBody.getLimit());
    textUnitSearcherParameters.setOffset(textUnitSearchBody.getOffset());
    textUnitSearcherParameters.setOrderByTextUnitID(textUnitSearchBody.isOrderedByTextUnitId());

    if (textUnitSearchBody.isSourceOnly()) {
      // Resolve each repository's own source locale, including repositories without targets.
      textUnitSearcherParameters.setSourceOnly(true);
      textUnitSearcherParameters.setForRootLocale(true);
      textUnitSearcherParameters.setLocaleTags(null);
      textUnitSearcherParameters.setPluralFormsFiltered(false);
      textUnitSearcherParameters.setStatusFilter(null);
      textUnitSearcherParameters.setTmTextUnitVariantCreatedBefore(null);
      textUnitSearcherParameters.setTmTextUnitVariantCreatedAfter(null);
    }
    return textUnitSearcherParameters;
  }

  private static String emptyOrString(String value, SearchType type) {
    return value != null && SearchType.EXACT.equals(type) && value.equals("\\u0000") ? "" : value;
  }
}
