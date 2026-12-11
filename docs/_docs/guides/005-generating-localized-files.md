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


### Check translation progress with the API

Send the exact source revision you plan to publish. For example, to pull a JSON asset and
check whether every string is accepted, send this body to `POST /api/assets/42/localized/7`.

```json
{
  "content": "{\"title\":\"Welcome\",\"action\":\"Continue\"}",
  "filterOptions": ["mojito.converter=portable"],
  "status": "ACCEPTED",
  "includeProgress": true
}
```

The response includes `progress` alongside the localized `content`. Omitting `includeProgress`
keeps the existing response unchanged. For asynchronous pulls, read the job output. For
parallel pulls, read each locale's child job output.

```json
{
  "progress": { "total": 2, "translated": 2, "accepted": 1, "complete": false }
}
```

Here both strings have translations and one still needs review. Use `ACCEPTED` for assets
that require acceptance. Use `ACCEPTED_OR_NEEDS_REVIEW` to allow drafts, which makes
`complete` true in this example. Acceptance records a workflow status and does not identify
who approved a translation.

- `total` counts distinct translatable units in the supplied content, including for MDX.
- `translated` counts accepted translations and drafts awaiting review. `accepted` counts
  only accepted translations. Both exclude rejected translations and parent or source
  fallbacks. For a percentage, divide the relevant count by a nonzero `total` and multiply by 100.
- `complete` requires at least one unit and full coverage in the requested locale. With
  `ACCEPTED` every unit must be accepted. Otherwise every unit must be translated. The default
  `ALL` can return text marked as needing translation, which still counts as unfinished.

### Withholding a locale from generation

Administrators can open **Repository settings → Global generation exclusions**, choose excluded
locales, and select **Save global generation exclusions**. Repositories inherit this list unless they have an override. The picker
includes the full locale catalog, so exclusions can be saved before a locale is enabled on a repo.
To remove global exclusions, choose **Clear selection** and save. Locales remain available for
translation, review, imports, and inheritance.

Under **System Settings → Repository settings → File generation / pull**, choose **Use global
exclusions** to follow future global changes. Choose **Override exclusions** to supply a
complete replacement. Saving an empty override allows every locale for that repository.

| Scope | Endpoint |
| --- | --- |
| Global exclusions | `/api/generation-excluded-locales` |
| Repository override | `/api/repositories/{repositoryId}/generation-excluded-locales/override` |

Authenticated users can read these settings. Administrators can save them. The global endpoint
takes an array such as `["he"]`. The repository endpoint returns `globalLocaleTags`,
`overrideLocaleTags`, and `effectiveLocaleTags`. Send `{"overrideLocaleTags":null}` to inherit
or `{"overrideLocaleTags":[]}` to allow every locale. The legacy repository endpoint without
`/override` still accepts an array of explicit exclusions.

On upgrade, a repository with additional exclusions keeps the combined list it previously used.
A repository without additional exclusions continues to inherit. Exclusions can include the
source locale if it is requested for export. Matching uses canonical locale tags, so excluding
`fr` still allows `fr-CA`.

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
