# Batch text-unit upsert (superseded)

The unpublished flat `UPSERT` mode and `text_unit.upsert` tool have been replaced
by [source-change bundles](044-source-change-bundles.md). Use the dedicated export
and save workflow to retain the original source/translation baselines, edit
`newSource` and selected `newTarget` values, preview, and apply with durable receipts.

`POST /api/textunitsBatch` remains the existing translation-only importer. Omitted
mode or `TRANSLATIONS_ONLY` preserves its behavior. Retired `UPSERT` and unknown
modes fail with HTTP 400 rather than falling through to translation-only writes.
The existing `text_unit.search` batch output remains available for translation
workflows; source changes start with `source_change.export`.

The bounded asset-scoped extraction lookup introduced alongside the earlier upsert
is retained. A normal source-file push adopts prepared immutable identities without
fallback leveraging. Creating a prepared identity does not activate asset usage or
schedule a catalog generation. Broader donor-cache freshness work remains tracked
by TM-02.
