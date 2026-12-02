# Workbench source view

The locale picker includes **Source** after All, My locales (when configured), and None.
Selecting Source closes the picker and labels its trigger Source. Selecting any locale
or locale preset returns to translations. Source is a view mode, not a locale tag.

Source mode searches once per source identity across each selected repository's own
root locale, including repositories without target locales and all source plural forms.
The backend pages distinct source IDs before projecting extraction metadata so multiple
current mappings cannot consume the result limit. When mappings differ, the first matching
mapping by asset text unit ID supplies the displayed properties.

Rows show identity, asset/repository, source/comment, usage state, do-not-translate,
message format when available, plural form and creation date. Details, collections,
and source-change preparation remain available. View translations opens the source in
the translation Workbench. Translation editors, status controls, translation search
attributes, and translation date filters are hidden. Existing target status/date
filters are retained in the current session for returning to translations but do not
constrain source searches. Translation search conditions become source conditions.

The optional `sourceOnly` search field survives saved searches, shared links, and Details
return links. Translation export still uses the explicitly selected export locales.
The frontend and backend must be updated together; an older backend ignores the new flag.
