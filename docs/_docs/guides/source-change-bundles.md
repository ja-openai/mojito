---
layout: doc
title: "Preparing source changes"
categories: guides
permalink: /docs/guides/source-change-bundles/
---

Mojito identifies a source by its asset, key, text and context. Changing the source text can create a new text unit even when its key stays the same. Administrators can prepare its translations before the next extraction or virtual asset update.

## Prepare one source

1. Open the original text unit in Details and choose **Prepare source change**. Enter the exact replacement text that the asset will supply.
2. Review the affected locales. **Keep translation** copies the current target, comment, status and inclusion. **Adapt translation** lets you edit a target. **Skip locale** leaves that locale alone. If a translation already exists on the replacement and matches your proposed text, Mojito keeps it with its current status and inclusion. Different text causes a conflict for that source. Skip the named locale or revise the proposal before applying.
3. Preview the result. The integrity checker evaluates each translation to be added against the new source. A failing translation is saved as **Rejected**, excluded from localized output, with the reason attached. Other locales can still proceed.
4. Apply the preview and use the returned text-unit ID to check the saved targets. A newly prepared source becomes active when a normal source push or virtual asset update supplies the matching text.

## Prepare a Workbench batch

Run the Workbench search for the strings you want to change. Choose **Bulk** and then **Prepare source changes** under **All matching sources**. The batch uses your current search across all pages. If a source matches in several locales, it appears once in the batch. You can still prepare its other configured translations.

Enter the literal text to find and its replacement. **Keep unchanged** copies existing targets. To change targets, choose the literal replacement option or **Adapt with AI** and review the prepared text and statuses. The preview shows kept, added, skipped and rejected translations. When any locale has a conflicting target, the preview names that locale and blocks its source. Select the option to exclude blocked sources before applying the ready sources.

Choose **Open review setup after applying** to create a collection of successful replacement IDs and open the existing review-project form. Choose the locales, team and project settings there. If a request is interrupted, retry the prepared batch to recover its receipts. You can also download the batch and use the CLI to resume it.

## Use the CLI or MCP

Export one or more donor IDs and edit the resulting `newSource` and target decisions. For example, for text unit 123 and its French translation:

```sh
mojito source-change-export --text-unit-ids 123 --locales fr --output bundle.json
mojito source-change-save --input bundle.json --output preview.json
```

Check the preview for conflicts before applying the same edited bundle.

```sh
mojito source-change-save --input bundle.json --apply --output receipt.json
```

The CLI previews unless you pass `--apply`. In MCP, find the source and its current translations with `text_unit.search`, then preview the edited bundle with `source_change.save`. Set `dryRun` to the boolean `false` to apply. Each source and its targets commit together. Inspect each result and keep the same import ID, item IDs and payload when recovering an interrupted request. An exact retry returns the original receipt. After a conflict, review the named locale and preview your revised decisions.
