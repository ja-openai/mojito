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

**Target translations** defaults to **Keep unchanged**. To change existing translations alongside
the source, choose one of these options and select the target locales:

- **Apply same replacement** applies the same literal, case-sensitive find-and-replace to the
  selected locales. A translation without a match stays unchanged.
- **Adapt with AI** proposes targets using the old source, new source, existing translation, and
  each target locale. Optional instructions describe how to handle details such as a product name
  that should remain untranslated. Empty or whitespace-only translations are kept unchanged;
  this mode does not generate missing wording from scratch. Review the proposed translations
  before applying them.

AI adaptation uses your saved AI Review preset. It sends one request per eligible source and locale,
with up to two requests at a time, rather than using the provider Batch API. The AI runs during preview;
applying the preview saves those proposals without another AI call.

Choose locales explicitly: a punctuation convention or product-name treatment may differ by
language. Other locales keep their existing translations. Preserved and read-only translations are
copied unchanged, retaining their protection and original status unless integrity checks fail.
Target changes apply only to sources changed by the source replacement. The locales
used to search Workbench do not automatically select the locales to adapt.

**When a translation already exists** controls translations already saved under the replacement
source identity:

- **Keep existing** (default) retains their text, status, inclusion, and protection. Prepared
  translations fill the other selected locales.
- **Overwrite with prepared translation** replaces existing unprotected targets with the prepared
  translations and chosen status. Preserved and read-only destination translations block overwriting.

Preview labels locales **Kept**, **Added**, **Replaced**, or **Skipped**. Replacements compare the
existing destination text with the prepared text. If the replacement source is already active,
overwriting its translations changes that active source's translations when you apply. Keeping an
existing translation does not run integrity checks on it or change its status or protection.

Changing only this choice or the prepared status rechecks the text already prepared, without
repeating replacement or AI adaptation. Apply saves the reviewed values and checks for concurrent
changes; it does not generate another proposal.

Choose the prepared translations' status separately: **Keep original status**, **Needs review**, or
**Accepted**. Keeping targets defaults to their original status. Literal replacement and AI
adaptation default to **Needs review** for the selected locales, including when a proposal leaves
the translation text unchanged. You can override that default; other locales retain their status.
**Adapt with AI** also offers **Let AI decide**. The same adaptation request recommends **Accepted**
when the prepared translation is ready, or **Needs review** when it is uncertain. Preview shows the
recommendation and reason alongside the resulting status. Changing the status choice reuses that
recommendation, and Apply does not ask the AI again. A missing recommendation becomes **Needs review**.
Integrity failures still force **Rejected**, regardless of the AI recommendation.

AI adaptation runs during preview and can be cancelled; it does not save translations. Optional
review projects can route the prepared targets through the normal review workflow.

Preview and apply check each newly added or overwritten translation, using the new source as reference
for its locale. Skipped translations are left alone; the source itself is not integrity-checked.
An integrity failure makes that prepared translation **Rejected** and excludes it from localized
output, overriding the chosen status even if the target is unchanged or was previously accepted.
The preview shows the reason, and apply records it in the translation comment. This does not block
preparing the source. Passing these checks does not establish that the translation's meaning is
appropriate for the source change.

The workflow has three steps: **Configure → Review → Apply**. Preview calculates the replacements
and checks stored IDs and baselines for concurrent changes without saving. Review shows current and
proposed sources side by side, with changed text highlighted. Filter ready or blocked sources and expand locale
details as needed. These display filters do not change which ready sources will be applied.
Blocked sources must be explicitly excluded before applying the remaining batch. **Edit setup** returns
to configuration and clears the preview.

To review the prepared translations, select **Open review setup after applying**. Once the complete
selected batch is saved, Mojito creates a new Workbench collection containing the replacement strings
and opens the normal **Create Review Project** page. Choose the project name, locales, team, due date,
and other review options there. Your existing collections are preserved. No review project is created
until you submit that page; it reviews the current translations of the collected strings. If opening
review setup fails, retry that step without applying the source changes again.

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

- `REUSE`: explicitly retain the exact existing target for the new source. This choice is available
  for any source edit; the operation does not assess source equivalence or whether the translation
  remains appropriate.
- `REPLACE`: set `newTarget` to the desired translation. An empty string is a valid explicit target.
- `SKIP`: leave the locale unwritten. Missing translations default to this decision.

Preserved and read-only translations default to `REUSE` and carry their original update policy to
the new source. They cannot be adapted by this operation, and existing protected destinations
are never overwritten.

Each translation can also specify `statusPolicy`: `KEEP`, `NEEDS_REVIEW`, or `ACCEPTED`. Without it,
`REUSE` keeps the original status and inclusion flag, while `REPLACE` uses Needs review. Needs review
and Accepted translations are eligible for localized output under the normal status filters. Integrity failures override either
decision or status choice with Rejected and excluded, as described above. Protection and freshness
checks still apply.

Each source bundle also accepts `existingTranslationPolicy`: `KEEP_EXISTING` (the default) or
`OVERWRITE`. After preview, copy each source result's `destinationFingerprint` into the matching
input source bundle before applying. Workbench does this automatically, including downloaded
prepared batches. The server rejects destination changes since that preview. `OVERWRITE` requires
a fingerprint; older callers without one retain the default keep-existing behavior.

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
