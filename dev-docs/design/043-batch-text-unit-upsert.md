# Batch text-unit upsert

## Purpose

Reuse the existing search/export and batch JSON to import exact source identities
and explicit translations. This supports preparing revised sources before a file
push, importing new strings into an existing asset, and guarded translation updates.
It does not require separate source-change, create, or fetch-all-locales endpoints.

## API and identity

`POST /api/textunitsBatch` keeps its existing array and wrapper behavior. Omitted
`mode`, or `mode: "TRANSLATIONS_ONLY"`, uses the existing asynchronous translation
importer and returns its pollable task. `mode: "UPSERT"` uses a bounded synchronous
transaction and returns a receipt. It accepts the same `TextUnitDTO` rows returned
by `/api/textunits/search`:

```json
{
  "mode": "UPSERT",
  "dryRun": true,
  "textUnits": [
    {
      "assetId": 42,
      "name": "ready",
      "source": "It’s ready",
      "comment": "Status label",
      "targetLocale": "fr",
      "target": "C’est prêt",
      "status": "REVIEW_NEEDED",
      "includedInLocalizedFile": false
    }
  ]
}
```

MCP exposes `text_unit.upsert` with the same `textUnits` array and optional
`dryRun`. Both surfaces require an enabled administrator, including previews.
Only explicit `dryRun: false` applies changes; omitted or null means preview.
The legacy integrity-bypass options are rejected in UPSERT mode.

For MCP export, use the existing `text_unit.search` with `outputFormat: "batch"`.
It returns complete DTOs under `textUnits`, including name and plural metadata.
Omit `locale` in this format to search all configured target locales, including
missing translations. The default compact output still requires a locale.
Batch pages are ordered by text-unit, locale, and asset-text-unit IDs. Use
`limit`/`offset`, and submit at most 100 rows per upsert. Search can return multiple
asset-usage rows for one source/locale; deduplicate those before importing.

There are two explicit identity rules:

- With `tmTextUnitId`, the supplied asset, name, source, comment, and plural
  metadata must match that existing unit exactly. Source text is immutable.
- Without `tmTextUnitId`, resolve or create the exact asset/name/source/comment
  identity. A matching hash is checked against the raw fields and plural metadata.
  Never fall back to matching a name alone.

To prepare a changed source from an exported row, edit its source and remove
`tmTextUnitId`, `tmTextUnitVariantId`, and `tmTextUnitCurrentVariantId`. Keeping
an old ID with a changed source fails clearly; IDs are never silently ignored.
Preserve plural metadata and source comments from the export. Multiple locale
rows with the same desired identity create only one source unit.

`assetId`, `name`, and `source` are required. Supplied `assetPath` and
`repositoryName` must agree with the asset. A target requires `localeId` or
`targetLocale`; if both are supplied, they must agree. Locales must be configured
target locales on that repository. Deleted assets/repositories and virtual assets
are rejected; virtual assets retain their existing authoring workflow.

## Translation updates

- `tmTextUnitVariantId` is the expected current destination variant. Updating an
  existing translation requires it. An optional current-row ID must also match.
- Without destination IDs, translations are create-only. An existing translation
  is accepted only as an exact no-op: target, target comment, status, and inclusion
  already match. A retry with a previous variant ID also accepts this exact state.
- Deleted/policy-only current rows are not resurrected. Existing update policies
  are retained; protected translations can only be accepted as exact no-ops.
- Explicit status and inclusion are honored. Omitted status becomes
  `REVIEW_NEEDED`; omitted inclusion is `false`, as in the DTO. These are explicit
  import decisions, not an inference that a changed source preserves meaning.
- `target: null` prepares/reuses only the source and leaves translations alone.
  Translation guard IDs are invalid in such rows. An empty target string is an
  explicit translation and receives normal integrity validation.

All submitted targets use the effective asset integrity checks against the
prospective source and target locale. Text is not normalized. Export-only usage,
branch, timestamps, and display-author metadata do not activate units or impersonate
the original author. New variants record the importing operator. This generic
import does not copy donor update policies, assert donor provenance, adapt targets,
or automatically preserve approval; callers submit reviewed desired data.

## Transactions and receipts

At most 100 rows, 100,000 characters per identity/translation field, and 4,000,000
aggregate characters are accepted. Duplicate source/locale rows are rejected.
Every row is validated before the first write. All source creations and translation
writes in the bounded request commit together or roll back together.

Apply uses READ_COMMITTED, locks existing source parents in ID order, refreshes
asset/repository metadata, and locks current translations in source/locale order
before checking guards. It writes through the existing policy-aware TM import API,
then flushes and re-reads translations. Database uniqueness conflicts require a
fresh preview. After an uncertain response, preview/replay the same desired rows.

The receipt contains `dryRun` and `textUnits` in request order. Each row includes
its zero-based `index`, destination IDs, locale ID, `sourceAction` (`CREATED` or
`EXISTING`) and `translationAction` (`CREATED`, `UPDATED`, `UNCHANGED`, or `NONE`).
Preview actions describe the proposed work; IDs of new objects remain null.
Apply returns durable IDs, suitable for subsequent guarded edits.

## Adoption and scope

Creating a TM identity does not rewrite asset content, change extraction/branch
mappings, mark it used, or schedule translation/catalog generation. Push the actual
changed file normally when ready. During extraction, only identities missing from
the cache receive bounded asset-scoped database lookups (batches of 1,000). Prepared
identities are adopted without fallback leveraging, preserving their translations.
Other stale donor-usage cache concerns remain tracked by TM-02.

Focused local tests cover API compatibility, authorization, preview, identity and
variant guards, grouping, integrity, metadata changes, policies/deletions, retries,
read-back, and cache adoption. Mocked checks do not establish production-engine
locking behavior. Deployment, live MCP registration, normal push, and catalog
publication require separate end-to-end verification.
