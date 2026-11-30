---
layout: doc
title: "Source-change bundles"
categories: guides
permalink: /docs/guides/source-change-bundles/
---

Source-change bundles prepare replacement source strings and selected translations before a normal
source-file push or virtual-asset update. They require an enabled administrator and work on existing
assets, including virtual assets.
Old source identities remain intact. Preparation does not modify source files or activate strings.

## All sources matching a search

In Workbench, administrators choose **Bulk → Prepare source changes** for the current search across
all pages.
The operation groups matching locale rows by source text-unit ID, then proposes a literal,
case-sensitive find-and-replace in each source. Sources without a change are counted and omitted.
Search locale filters select sources; each exported source includes all configured target locales
unless target locales are explicitly restricted. Review the proposed changes and translation
decisions before applying.

The workflow has three steps: **Configure → Review → Apply**. Preview calculates the replacements
and validates the source and translation baselines without saving. Review shows current and proposed
sources side by side, with changed text highlighted. Filter ready or blocked sources and expand locale
details as needed. These display filters do not change which validated sources will be applied.
Blocked sources must be explicitly excluded before applying the remaining batch. **Edit setup** returns
to configuration and clears the preview.

The CLI uses the same search request as `POST /api/textunits/search`. Save a request such as this
to `source-search.json`:

```json
{
  "search": {
    "repositoryNames": ["sample-repository"],
    "source": "'",
    "searchType": "CONTAINS"
  },
  "find": "'",
  "replacement": "’"
}
```

Then gather the complete search into an editable bundle collection:

```sh
mojito source-change-search-export --input source-search.json --output bundles.json
mojito source-change-save --input bundles.json --output preview.json
mojito source-change-save --input bundles.json --apply --output receipt.json
```

Search export follows every cursor before writing the completed file, including pages with no
changed sources. Display pagination and ordering do not limit the export. The collection contains
`importId`, `bundles`, source counts, and an optional top-level `reviewProject`; each bundle has at
most 100 sources. Preserve its complete membership and baseline fields. The Workbench dialog's
downloaded retry file uses this same collection structure and can be saved with these CLI commands.

For a collection, place optional review settings at the top level and leave each bundle's
`reviewProject` null. The CLI saves every source page before requesting review for the complete
successful import. A source conflict or uncertain request defers review; the receipt retains
completed page results so the same file can be retried. A preview describes the pending review
step; actual project validation happens after all sources are applied. Optional review finalization
supports up to 10,000 source items; source export and saving remain paginated.

## Selected source IDs

Find the source text-unit IDs with Workbench or `text_unit.search`, then export a bundle:

```sh
mojito source-change-export --text-unit-ids 123 456 --output bundle.json
```

Use `--locales fr de` to limit target locales; otherwise export includes configured target locales.
Each request accepts at most 100 source strings and 250 locales per string. No file is needed for
the response: omit `--output` or use `--output -` to print JSON.

Edit `newSource` in each source bundle. For each translation, choose:

- `REUSE`: explicitly retain the exact existing target, review status, and inclusion flag for the
  new source. This choice is available for any source edit; the operation does not assess source
  equivalence or whether the translation remains appropriate. Normal translation integrity,
  protection, and freshness checks still apply.
- `REPLACE`: set `newTarget` to the desired translation. It is saved as `REVIEW_NEEDED` and excluded
  from localized output until reviewed. An empty string is a valid explicit target.
- `SKIP`: leave the locale unwritten. Missing and protected translations default to this decision.

Keep the original IDs, text, metadata, `importId`, and `itemId` unchanged. They are freshness
baselines and retry identifiers. Source changes must differ from the exported source. Preview the
edited bundle, examine every result, then apply:

```sh
mojito source-change-save --input bundle.json --output preview.json
mojito source-change-save --input bundle.json --apply --output receipt.json
```

Without `--apply`, the CLI always previews, even if the file contains `"dryRun": false`. Keep the
bundle separately from the receipt. Each source and its selected translations commits in a short
transaction; one failure does not undo another source's successful changes. `CONFLICT` and `INVALID`
results, or a failed review-project operation, produce exit code 2 after writing the full receipt.
An identical retry replays successful items. If you change the proposed edits after applying, export
a new bundle rather than reusing the old import and item IDs.

For optional review routing, add `reviewProject` at the bundle's top level:

```json
{
  "name": "Source punctuation review",
  "locales": ["fr", "de"],
  "assignTranslator": false
}
```

The object also supports an existing `teamId` and an ISO 8601 `dueDate`; an omitted due date defaults
to seven days after project creation. Review projects contain only the exact saved source/locale
pairs. Review creation waits until every source succeeds, then runs after source commits; its status
is returned separately. Retrying the same bundle retries failed review creation without duplicating
successful projects. Review does not itself change translation status or inclusion.

After preparation, update and push the source files through the normal extraction workflow, or
submit the revised sources through the normal virtual-asset update API. With matching name, source,
and comment, either path adopts the prepared identities without fallback leveraging. Virtual assets
keep their previous active strings until that update. Normal translation review and localized-file
generation still determine what is delivered.

REST clients use `POST /api/source-change-bundles/export` with
`{"tmTextUnitIds":[123,456],"locales":["fr","de"]}` and send the edited response to
`POST /api/source-change-bundles/save`. MCP clients use `source_change.export` and
`source_change.save` with the same JSON contract. Both save interfaces default to preview;
only the literal boolean `dryRun: false` applies. Inspect every per-source status and the separate
review status, including in HTTP 200 or successful MCP responses.

For search-based batches, use `POST /api/source-change-bundles/search-export` or MCP
`source_change.search_export` with `search`, `find`, `replacement`, optional `locales`, and optional
`importId`/`cursor`. The response is `{bundle,nextCursor,scannedSources,unchangedSources}`; counts are
per page. Continue with the returned cursor and the first bundle's import ID until `nextCursor` is
null, even when a page's bundle is empty. Preserve the remaining request fields, and gather all
pages before applying any of them. Submit nonempty bundles individually through the existing save
API, with `reviewProject:null`.

After every source is applied, optional review uses
`POST /api/source-change-bundles/finalize-review` or MCP `source_change.finalize_review` with
`{importId,itemIds,reviewProject,dryRun}`. Include the complete item ID set from all pages. Omitted or
null `dryRun` previews against existing successful receipts; `dryRun:false` creates projects. This
review preview requires the sources to have already been applied. A retry preserves previously
created project IDs, and a failed review does not undo source writes.

Translation-only imports continue to use `/api/textunitsBatch`. The former flat `UPSERT` mode is
rejected; source changes use the bundle workflow.
