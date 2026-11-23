---
layout: doc
title:  "Pull - Generating Localized Files"
categories: guides
permalink: /docs/guides/generating-localized-files/
---

In this guide, we use `mojito-cli` to generate localized resource files.  Translations in the repository are used to generate localized resource files.  This process is called `pull` in {{ site.mojito }} because translations are "pulled" from {{ site.mojito_green }} to generate localized resource files.

### Pull

Let's say we have the following source resource file `strings.properties` in the current working directory.

```properties
# Greeting from Main UI
hello = Hello!
# Displayed in the Main UI when user logs out.
bye = Goodbye.  Have a nice day!
```


    mojito pull -r MyRepo


This generates localized resource files from the source resource file for each locale defined in `MyRepo` repository.  {{ site.mojito_green }} finds translations for each string in the source resource file and generates localized resource file by replacing source strings with the translations.

In the above example `MyRepo` has four locales `de-DE es-ES fr-FR ja-JP` and therefore four corresponding localized resource files generated in current working directory.

    strings.properties
    strings_de-DE.properties
    strings_es-ES.properties
    strings_fr-FR.properties
    strings_ja-JP.properties

Let's say only Spanish (es-ES) is fully translated in {{ site.mojito_green }}.
![Repository Statistics](./images/repository-statistics-translated.png)


This is the content of `strings_es-ES.properties`.

```properties
# Greeting from Main UI
hello = ¡Hola!
# Displayed in the Main UI when user logs out.
bye = Adiós. ¡Que tengas un buen día!
```

This is the content of `strings_de-DE.properties`.  Note that this is same as the source resource file because German (de-DE) translations are not yet available in {{ site.mojito_green }}.

```properties
# Greeting from Main UI
hello = Hello!
# Displayed in the Main UI when user logs out.
bye = Goodbye.  Have a nice day!
```


### Withholding a locale from generation

Administrators can open **System Settings → Localized file generation**, choose excluded locales,
and select **Save changes**. Repositories without an override use this list. The picker
includes the full locale catalog, so exclusions can be saved before a locale is enabled on a repo.
**Clear selection** followed by **Save changes** removes global exclusions; **Reset draft** discards
unsaved edits. Locales remain available for translation, review, imports, and inheritance.

For repository exclusions, open **System Settings → Repository settings**, select a repository,
and use **File generation / pull**. Choose **Use global exclusions** to follow global changes, or
**Override exclusions** to replace the global exclusions for this repository. An empty
override excludes nothing, even when the global list is nonempty. Save changes in that section to
update only this setting; use its link to edit the global list. Rules remain saved even when a
locale is not a translation target. Translation locales and AI automation locale exclusions are
separate settings.

The API supports global settings and complete per-repository overrides:

| Scope | Endpoint |
| --- | --- |
| Global | `/api/generation-excluded-locales` |
| Repository effective settings (GET) | `/api/repositories/{repositoryId}/generation-excluded-locales/settings` |
| Repository override (PUT) | `/api/repositories/{repositoryId}/generation-excluded-locales/override` |

Authenticated users can `GET` the saved list. Administrators can replace it with `PUT`, for example:

```http
PUT /api/generation-excluded-locales
Content-Type: application/json

["he"]
```

The repository settings response contains `globalLocaleTags`, `overrideLocaleTags`, and
`effectiveLocaleTags`. Send `{"overrideLocaleTags":null}` to inherit or
`{"overrideLocaleTags":[]}` to exclude nothing. A nonempty array replaces the entire exclusion list.
The `overrideLocaleTags` property is required. The original repository GET/PUT endpoint without a
suffix still accepts arrays: PUT now saves a complete override, and GET returns that override or
`[]` when inheriting. Use the settings endpoint to distinguish those two states.

Global lists start empty; global `PUT []` clears the global list. Tags must exist in Mojito's locale
catalog. Both scopes may exclude the source locale when it is requested for export. Rules survive
repository locale updates and re-onboarding.
Matching uses the canonical locale, not the output filename alias: excluding `fr` does not exclude
`fr-CA`.

V134 preserves existing effective exclusions: repositories with additional exclusions receive an
explicit override containing their previous global-plus-repository union; repositories with no
additional exclusions inherit. Global edits subsequently affect only inheriting repositories.

Existing Java and native CLIs need no update. Parallel pulls omit excluded locales, including
explicit locale mappings and source-less pulls. If all requested locales are excluded, the pull
succeeds without generating files. Synchronous requests for an excluded locale return HTTP 409;
single-async tasks fail. These older single-locale protocols have no
successful skip response, so those pulls fail when they reach an excluded locale.

Existing files and published catalogs are not deleted. Running generation is not cancelled.
Parallel parents filter before scheduling children, which check again when generation begins;
saving a new exclusion after a child is scheduled can therefore fail that child and its parent.

### Locale Mapping

    mojito pull -r MyRepo -lm "de:de-DE,es:es-ES,fr:fr-FR,ja:ja-JP"

When generating localized resource files, {{ site.mojito_green }} uses locales configured in the repository.  The locales configured in the repository in the form of language-region, for example, `de-DE`.  However, your project may require localized resource files to be in different locale name format, for example, `de`.  Locale mapping helps you to map your locale name in localized resource files to {{ site.mojito_green }} repository locales.

In the above example `MyRepo` has four locales `de-DE es-ES fr-FR ja-JP` and use `-lm` parameter to generate localized resource files with language code without region.

    strings.properties
    strings_de.properties
    strings_es.properties
    strings_fr.properties
    strings_ja.properties



### Overriding Source and Target Directory

    mojito pull -r MyRepo -s relativeSource -t relativeTarget

    mojito pull -r MyRepo -s /home/explicitSource -t /home/explicitTarget


By default, {{ site.mojito_green }} searches source resource files from current working directory and its sub-directories and generates localized files in the same directory of the source resource files.  You can use `-s` parameter to specify the directory of the source resource files.  Likewise, you can use `-t` parameter to specify where to generate localized resource files.  



### Specific Source File Type

    mojito pull -r MyRepo -ft PROPERTIES


{{ site.mojito_green }} processes all supported source resource files in the working directory by default.  If your working directory has many types of source resource files and if you want to only process specific type, you can use `-ft` parameter.  The above example only generates localized files for Java Properties file.

Available file types are `XLIFF`, `XCODE_XLIFF`, `MAC_STRING`, `MAC_STRINGSDICT`, `ANDROID_STRINGS`, `PROPERTIES`, `PROPERTIES_NOBASENAME`, `PROPERTIES_JAVA`, `RESW`, `RESX`, `PO`, `XTB`, `CSV`, `JS`, `JSON` and `TS`.

The difference between `PROPERTIES` and `PROPERTIES_NOBASENAME` is that the source resource file of `PROPERTIES_NOBASENAME` has source locale name as the file name. For example, `strings.properties` vs. `en.properties`. `PROPERTIES_JAVA` is for the JAVA properties file in ISO_8859-1 encoding with escaped unicode characters.

The `XCODE_XLIFF` is for the xliff files generated by Xcode.


### Pulling Strings Missing From Local Source

JSON source catalogs can include translated text units that are active in Mojito but do not yet
exist in the local source file. This is useful for strings staged by the String Authoring workflow
before the corresponding code change lands.

To include missing entries from specific branches:

```bash
mojito pull -r MyRepo -ft FORMATJS_JSON_NOBASENAME \
  --pull-with-no-source-branches authoring/checkout
```

To select Mojito's unnamed default branch (the branch populated by pushes without `-b`), use the
source-less-specific option:

```bash
mojito pull -r MyRepo -ft FORMATJS_JSON_NOBASENAME \
  --pull-with-no-source-null-branch
```

The null-branch selector can be combined with named branches:

```bash
mojito pull -r MyRepo -ft FORMATJS_JSON_NOBASENAME \
  --pull-with-no-source-branches authoring/checkout \
  --pull-with-no-source-null-branch
```

Both branch selectors imply `--pull-with-no-source`; when combined, Mojito includes missing units
from either the default branch or one of the named branches. The literal value `null` passed to
`--pull-with-no-source-branches` remains a normal branch named `null`, not the unnamed default
branch. Passing `--pull-with-no-source` without either selector includes missing entries from all
active branches for each matched asset. Existing local entries always win.

This first version supports literal top-level ids in flat JSON and the FormatJS `defaultMessage`
shape. Nested/path-like ids, plurals, and JSON filter options that transform source content or ids
are rejected because Mojito cannot reconstruct their original file skeleton safely. The normal
`--status` and `--inheritance-mode` options still apply. The command still needs a matching local
source asset file; the option adds entries missing from that file rather than discovering
remote-only assets.


### Overriding Source Locale

    mojito pull -r MyRepo -sl en-US -ft PROPERTIES_NOBASENAME


By default, {{ site.mojito_green }} uses `en` as source locale.  {{ site.mojito_green }} uses soure locale to identity source resource files from localized resource files.  For example, if you have `en.properties` and `en-US.properties` in your working directory, `en.properties` is used as source resource file by default and `en-US.properties` is considered as localized resource file. The above example overrides the default source locale and use `en-US` as source locale using `-sl` parameter.  You must use `-sl` parameter with `-ft` parameter.



### Specific Source File Regex

Let's say you have the following source resource files in working directory.

    release-1.1.xliff
    release-1.2.xliff
    release-2.1.xliff

You can use regular expression to filter source resource files to generate localized resource files from.  The following example only generates localized resource for release-1 related files using `-sr` parameter for regular expression.

    mojito push -r MyRepo -sr "^(release-1).*$"
