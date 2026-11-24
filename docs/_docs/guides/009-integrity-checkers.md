---
layout: doc
title:  "Integrity Checkers"
categories: guides
permalink: /docs/guides/integrity-checkers/
---

In this guide, let's go over the integrity checkers in {{ site.mojito_green }} in detail.  Integrity checkers perform checks on the translations against the source strings and reject the translations with errors.  This prevents translations with errors from being used in localized resource files which can lead to build faiilure or errors in application.


Administrators can manage reusable named configurations under **System settings → Integrity checker
configurations** and select one in **Repository settings → Integrity checkers**. Each configuration
maps file extensions to checker types. Edits apply to all repositories selecting that configuration;
the editor shows the affected repositories and keeps a restorable configuration history. Selection
replaces the active checker map while retaining the repository-specific rules for switching back.
Existing translations are not retroactively rechecked. See [configuration settings](../refs/configurations.md#named-integrity-checker-configurations)
for the API and inheritance behavior.

The `mojito-cli` configures repository-specific integrity checkers when creating or updating a
repository with `-it`. Select **Repository-specific checkers** before changing those rules on a
repository linked to a named configuration. You can set integrity checkers for each file extension
of resource files. For example, `-it resw:COMPOSITE_FORMAT,xlf:PRINTF_LIKE`.

```bash
    mojito repo-create -n MyRepo -it "properties:MESSAGE_FORMAT" -l de-DE es-ES
    
    mojito repo-update -n MyRepo -it "properties:MESSAGE_FORMAT" -l de-DE es-ES
```

### Available Integrity Checkers

| Integrity Checker                      | Recommended File Extensions &nbsp;&nbsp;&nbsp; | File Format                          |
|:---------------------------------------|:------------------------------- ---------------|:-------------------------------------|
| COMPOSITE_FORMAT                       | resw, resx                                     | RESW, RESX                           |
| MESSAGE_FORMAT                         | properties                                     | Java Properties                      |
| VALDI                                  | json (Valdi catalogs)                          | Valdi named placeholders             |
| MF2                                    | json, properties (explicit MF2 catalogs)        | Unicode MessageFormat 2              |
| FORMATJS                               | json                                           | FormatJS ICU messages                |
| DOLLAR_TEMPLATE                        | properties, json                               | Python-style dollar templates        |
| FORMATJS_RICH_TEXT                     | json                                           | Legacy FormatJS apostrophe check      |
| PRINTF_LIKE                            | xml, strings,                                  | Android Strings, iOS/Mac Strings,    |
| SIMPLE_PRINTF_LIKE                     |                                                |                                      |
| WHITESPACE                             |                                                |                                      |
| TRAILING_WHITESPACE &nbsp;&nbsp;&nbsp; |                                                |                                      |


### Composite Format Integrity Checker

Composite format integrity checker validates that the placeholders of format `{some-identifier}` in the source string exist in the translation.

The translation gets rejected if any placeholder in the source string is missing in the translation.  There can be multiple placeholders in the source string.  The order of the placeholders can change in the translation. 

| Source String &nbsp;&nbsp;&nbsp; | Translation &nbsp;&nbsp;&nbsp; | Checker                                  |
|:---------------------------------|:-------------------------------|:-----------------------------------------|
| <small>Hello {0}!</small>        | <small>¡Hola {0}!</small>      | <small>OK</small>                        |
| <small>Hello {0}!</small>        | <small>¡Hola!</small>          | <small>FAIL missing placeholder</small>  |
| <small>{0.00}% used</small>      | <small>{0.00} used</small>     | <small>OK</small>                        |
| <small>{0.00}% used</small>      | <small>{0} used</small>        | <small>FAIL modified placeholder</small> |
| <small>{0} with {1}</small>      | <small>{1} con {0}</small>     | <small>OK</small>                        |



### Message Format Integrity Checker

Message format integrity checker validates message format in the translation against [icu4j Message Format](http://icu-project.org/apiref/icu4j/com/ibm/icu/text/MessageFormat.html).

The translation gets rejected if any placeholder in the source string is missing in the translation.  There can be multiple placeholders in the source string.  The order of the placeholders can change in the translation.

Missing curly braces or translating elements within the curly braces also cause the translation to be rejected.

The checker also rejects repeated selectors within one target `plural`, `selectordinal`, or
`select` argument, including repeated exact-number branches such as `=0`. Locale-specific plural
categories remain allowed. Nested arguments and separate occurrences of an argument have independent
selector scopes. Plural and ordinal keywords must be `zero`, `one`, `two`, `few`, `many`,
or `other`; exact numeric selectors remain valid, and generic `select` labels are unrestricted.
ICU4J itself accepts duplicates and unknown plural keywords. Duplicate detection prevents downstream
compile failures; keyword validation prevents branches that plural rules can never select.
The checker does not rewrite stored translations
or retroactively revalidate existing targets; the normal save/import override policies still apply.

When moving an argument into or out of plural/select branches changes the top-level placeholder
count or names, the checker accepts it only if a per-branch comparison proves the same argument
names, types, format styles, and occurrence counts. Only arguments present in every branch may
move to the enclosing message. Selector names, types, offsets, generic-select labels, and source
exact-number branches must remain intact. Source non-exact plural categories must have identical
argument contracts because the numbers selected by a category differ across locales. Exact-number
branches and generic-select branches retain their independent contracts. An added exact-number branch
must satisfy every source category's argument requirements because exact numbers override category
selection and this checker has no source locale context. Repeated selector occurrences
keep independent scopes. Choice formats, explicitly formatted plural-control arguments, more than
20,000 parsed parts, or more than 32 nested branches retain the existing top-level checks. ICU can
use a control argument's formatter to select a plural category, so moving it requires analysis beyond
this exception. This exception does not change validation
of patterns already accepted by those checks.

| Source String                                                   | Translation                                                          | Checker           |
|:----------------------------------------------------------------|:---------------------------------------------------------------------|:----------------- |
| <small>{numFiles, plural, one{one file} other{# files}}</small> | <small>{numFiles, plural, one{un fichier} other{# fichiers}}</small> | <small>OK</small> |
| <small>{numFiles, plural, one{one file} other{# files}}</small> | <small>{numFiles, plural, one{un fichier} other{# fichiers}</small>  | <small>FAIL missing closing curly braces</small>  |
| <small>{numFiles, plural, one{one file} other{# files}}</small> | <small>{numFiles, plural, un{un fichier} autre{# fichiers}}</small>  | <small>FAIL translating quantity elements</small> |


### Message Format Double-Braces Integrity Checker

`MESSAGE_FORMAT_DOUBLE_BRACES` supports double-brace arguments and the existing ICU message
syntax. When a source cannot be parsed using that syntax, it also supports top-level Mustache
triple-brace variables such as `{% raw %}{{{ confirmationUrl }}}{% endraw %}` alongside ordinary
arguments and Mustache partials.

Triple-brace variable names must use ASCII letters, digits, or underscores and start with a
letter or underscore. Their names, occurrence counts, and triple-brace form must match the
source. Variables can move and have whitespace inside their delimiters. Missing, renamed,
duplicated, or double-brace replacements are rejected. Unsupported triple-brace expressions
are rejected in this template mode, including when surrounded by apostrophes.

Sources that already pass the existing ICU validation retain that interpretation, including
quoted literal braces and adjacent braces in nested plural/select branches. Triple-brace
template variables inside ICU branches are not added by this support. The checker only
normalizes temporary validation copies; saved translations and exported text are not rewritten.
Other configured checkers and save/import status policies continue to apply.

### HTML Tag Integrity Checker

`HTML_TAG` preserves exact tag counts and attributes between source and translation, and checks
tag nesting. HTML void elements such as `<br>` can omit the trailing slash. Names with an
explicit closing tag remain paired rich-text tags, including `<link>the guide</link>`; their
closing tags must still appear in the correct order.

For ICU plurals and ordinals, tags in each translated branch are compared with the same source
branch. A locale-specific category absent from the source uses the source `other` branch.
For example, if `other` contains `<count>#</count>`, a translation can repeat those tags in
its additional `few` and `many` forms. A tag may open outside the plural and close inside
each branch, or open inside each branch and close after the plural.

For compatible ICU plural and select messages whose source branches all render the same tag
inventory, markup may also move outside a selector, provided every rendered target path preserves
the exact tags, attributes, and counts with balanced nesting. Missing markup in one branch cannot
be offset by extra markup in another. This path expansion is limited to 128 paths and 32 nested
branches; other supported messages use the branch comparison above. Repeated arguments with the
same name and type in one message, unsupported syntax, or incompatible selector structures use
the original whole-message comparison.
Argument and selector validation still belongs to the configured message-format checker;
`MESSAGE_FORMAT` permits argument relocation only under the per-branch contract described above.

### FormatJS Rich-Text Integrity Checker

FormatJS rich-text integrity checker rejects translations containing a single ASCII apostrophe
immediately before an opening rich-text tag. Configure it alongside any existing JSON integrity
checkers using the standard repository integrity-checker option:

```bash
    mojito repo-update -n MyFormatJsRepo -it "json:MESSAGE_FORMAT,json:HTML_TAG,json:FORMATJS_RICH_TEXT"
```

For example, `l'<privacyLink>...</privacyLink>` is rejected while
`l''<privacyLink>...</privacyLink>` is accepted. The checker does not modify translations or
generated files.

### Valdi placeholders

Use `VALDI` for catalogs that use `{name}`, `{name%s}`, and `{name%d}` placeholders.
Translations may reorder tokens and must preserve their spelling, suffix, and number of
occurrences. Select it instead of `MESSAGE_FORMAT` for the corresponding repository and
file extension. Keep the other checker mappings when updating the repository.

### Translation Integrity Checkers

`MF2`, `FORMATJS`, and `DOLLAR_TEMPLATE` are parser-backed, prevention-only checkers. `FORMATJS`
validates message syntax, arguments and select branches, rich-text tags, boundary whitespace,
immutable email and URL literals, and the apostrophe-before-tag rule. `DOLLAR_TEMPLATE` validates
Python-style `$name` and `${name}` placeholders plus the grammar-neutral tag, whitespace, email,
and URL rules.

`MF2` validates the persisted source and candidate target with the common MF2 evaluator: external
bindings, declarations, selector contracts, and target-locale plural categories. It uses the target
locale from the save/review/import context. The optional `localeId` in `/api/textunits/check` enables
locale-specific checks; older requests without it still receive structural checks. Ambiguous wording
or omitted displayed counts remain advisory and do not block saves. Invalid persisted sources are
reported separately and cannot be repaired by rejecting their translations.

Enable `MF2` only for repository/extensions explicitly authored as MF2. This setting applies to
every asset with that extension; it cannot distinguish mixed MF2 and legacy messages in the same
extension. Do not enable it for a mixed-format catalog based on brace detection. It does not replace
an MF1 checker for Java MessageFormat. The backend checker uses the existing ICU4J-based common
evaluator; the standalone MF2 runtime is tested separately.

These checkers report every deterministic target finding from the selected rule bundle. They never
rewrite a translation: a finding that has a deterministic repair in the neutral conformance corpus
is still a validation failure, subject to the PM/admin override rules below. Persisted source
defects are reported by the preflight command but do not reject a target save, because that
operation cannot repair the source.

Each source and target is limited to 65,536 UTF-16 code units before parser-backed validation.
An oversized target fails the integrity check. An oversized source is a source defect and is
reported by preflight. Because the source cannot be parsed safely, a save against an oversized
persisted source does not receive the remaining source-to-target structural comparisons; resolve
that source defect before rollout.

Before enabling a checker, run a bounded read-only sample of active, used, non-rejected
current translations:

```bash
    mojito translation-integrity-preflight -n MyFormatJsRepo \
        --asset-extension json --checker-type FORMATJS --max-text-units 25
```

The command prints text-unit IDs, locales, asset paths, and diagnostic codes, but never source or
target text. It exits with status `2` when it finds target rejections or repairable target findings.
Source defects are advisory. An empty scope is an error rather than a successful preflight. One run
requests at most 101 exact-extension records and evaluates at most 100 records or 5,000,000 UTF-16
code units, whichever comes first. The code-unit threshold bounds evaluation after the REST
response is received; it is not a network-payload limit. A truncated result is a sample, not an
exhaustive or transactionally stable database scan. Narrow by locale or use a separate audited
database scan when complete inventory evidence is required.

After resolving the findings, enable the checker through the existing repository configuration:

```bash
    mojito repo-update -n MyFormatJsRepo -it "json:FORMATJS"
    mojito repo-update -n MyTemplateRepo -it "properties:DOLLAR_TEMPLATE"
    mojito repo-update -n MyMf2Repo -it "json:MF2"
```

`repo-update -it` replaces the repository's complete checker set. Include any unrelated existing
rows that must remain. Also replace overlapping legacy rows deliberately instead of configuring
both generations by accident; otherwise imports can receive duplicate comments and direct saves
can expose whichever checker fails first. `FORMATJS_RICH_TEXT` remains available unchanged for
repositories that are not ready for the broader `FORMATJS` contract.



### Printf-Like Integrity Checker

Printf-like integrity checker validates that the placeholders in the source string exist in the translation.  The placeholders are in the form of printf specifiers.

The translation gets rejected if any placeholder in the source string is missing in the translation or the specifier is modified.  There can be multiple placeholders in the source string.  The order of the placeholders can change in the translation.

| Source String                                          | Translation                                               | Checker           |
|:-------------------------------------------------------|:----------------------------------------------------------|:------------------|
| <small>Hello %@!</small>                               | <small>¡Hola %@!</small>                                  | <small>OK</small> |
| <small>%1$s of %2$s</small>                            | <small>%2$s의 %1$s</small>                                 | <small>OK</small> |
| <small>%1$d files and %2$d folders</small>             | <small>%1$d fichiers et dossiers</small>                  | <small>FAIL missing placeholder</small> |
| <small>%1$d files and %2$d folders</small>&nbsp;&nbsp; | <small>%1$d fichiers et %2$s dossiers</small>&nbsp;&nbsp; | <small>FAIL modified placeholder</small> |




### Simple Printf-Like Integrity Checker

Simple Printf-like integrity checker validates that the placeholders in the source string exist in the translation.  The placeholders are in the form of `%{number}`, for example, %1, %2, %3, etc.

The translation gets rejected if any placeholder in the source string is missing in the translation.  There can be multiple placeholders in the source string.  The order of the placeholders can change in the translation.

| Source String                                      | Translation                                        | Checker           |
|:---------------------------------------------------|:---------------------------------------------------|:------------------|
| <small>Hello %1!</small>                           | <small>¡Hola %1!</small>                           | <small>OK</small> |
| <small>%1 of %2</small>                            | <small>%2의 %1</small>                              | <small>OK</small> |
| <small>%1 files and %2 folders</small>             | <small>%1 fichiers et dossiers</small>             | <small>FAIL missing placeholder</small> |
| <small>%1 files and %2 folders</small>&nbsp;&nbsp; | <small>fichiers et %2 dossiers</small>&nbsp;&nbsp; | <small>FAIL missing placeholder</small> |




### Whitespace Integrity Checker

`WHITESPACE` requires the translation's leading and trailing whitespace to match the source
exactly. It uses the same boundary-whitespace evaluator as `FORMATJS` and `DOLLAR_TEMPLATE`,
without enabling their message syntax, placeholder, tag, or literal checks.

Added, removed, or changed boundary whitespace is rejected, including in multiline strings and
for Unicode whitespace such as nonbreaking spaces. Matching source whitespace is preserved;
internal spacing and line breaks are not compared. Whitespace-only strings must match exactly.
Empty strings have no boundary whitespace; use a separate empty-target checker when needed.

This checker only validates: it does not apply the evaluator's suggested repair or rewrite stored
translations or generated files. The existing `WHITESPACE` configuration name is unchanged.
The separate `TRAILING_WHITESPACE` checker is unchanged.

| Source String                                          | Translation                                                           | Checker           |
|:-------------------------------------------------------|:----------------------------------------------------------------------|:------------------|
| <small>[space]Hello %@![newline]</small>               | <small>[space]¡Hola %@![newline]</small>                              | <small>OK</small> |
| <small>[space]%1$d files and %2$d folders</small>      | <small>%1$d fichiers et %2$s dossiers</small>                         | <small>FAIL missing leading space</small>                    |
| <small>%1$d files and %2$d folders[newline]</small>    | <small>%1$d fichiers et %2$s dossiers</small>                         | <small>FAIL missing trailing newline</small>                 |
| <small>[space]%1 files and %2 folders[newline]</small> | <small>[newline]%1 fichiers et %2 dossiers[space]</small>&nbsp;&nbsp; | <small>FAIL modified leading and trailing whitepsace</small> |




### Trailing Whitespace Integrity Checker

Trailing whitespace integrity checker validates that the trailing whitespaces in the source string exist in the translation.

The translation gets rejected if any traingling whitespace in the source string is missing in the translation.

| Source String                                                      | Translation                                                           | Checker           |
|:-------------------------------------------------------------------|:----------------------------------------------------------------------|:------------------|
| <small>Hello %@![space][newline]</small>                           | <small>¡Hola %@![space][newline]</small>                              | <small>OK</small> |
| <small>%1$d files and %2$d folders[space]</small>                  | <small>%1$d fichiers et %2$s dossiers</small>                         | <small>FAIL missing trailng space</small>         |
| <small>%1$d files and %2$d folders[newline]</small>                | <small>%1$d fichiers et %2$s dossiers</small>                         | <small>FAIL missing trailing newline</small>      |
| <small>%1 files and %2 folders[space][newline]</small>&nbsp;&nbsp; | <small>%1 fichiers et %2 dossiers[newline][space]</small>&nbsp;&nbsp; | <small>FAIL modified trailing whitespaces</small> |




### Generated Android resource validation

Repository-configured text-unit checkers validate translator saves before the
direct save endpoint writes them. Placeholder, Markdown-link, and plural-branch
contracts therefore fail at the translation boundary instead of waiting for a
localized asset pull. PM and admin overrides remain available as described below.

Mojito can separately validate the final Android XML after the Android filter has
finished its output post-processing. Enable that check with
`l10n.android-filter.validate-generated-resources=true`. It defaults to `false` so
existing repositories can pass a canary pull before activation. The generated-
document check is owned by the Android output processor and rejects final resource
syntax that Mojito's Android parser cannot consume, including unescaped
apostrophes. Intentional empty output is not parsed.

The portable Android workflow already parses and serializes localized output
inside its format-owned pipeline. Neither output path repeats translation-fragment
placeholder, link, or plural comparisons after generation. Semantic translation
and accessibility findings still require qualified review and are not inferred
from syntax.

### Handling Rejected Translations


Translator saves run configured integrity checkers before writing and return an error without
replacing the current translation. PMs and admins can override checker reports: Workbench offers
`Save anyway` after a failed translation check, and changing a row's status directly applies the
requested status even when its existing translation fails a checker. The direct save endpoint
preserves those PM/admin overrides while still enforcing locale permissions and recording the
normal translation history.

Offline, XLIFF, and localized-asset imports preserve their existing bulk semantics: Mojito stores
an invalid candidate as `TRANSLATION_NEEDED`, excludes it from localized output, and adds an
integrity-check error comment. The number of excluded translations appears on the Repository page.

![Repository with Rejected Translation](./images/repository-rejected-translation.png)

Clicking on the number of rejected translations loads the Workbench with rejected translation.  You can correct the translation and change its status to `Needs Review` or `Accepted`.

![Workbench with Rejected Translation](./images/workbench-warning.png)
