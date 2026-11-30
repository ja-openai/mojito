# Source-change bundles

This operation prepares immutable replacement
source identities and explicit translations. It never edits source files or activates asset usage.
Normal source push or virtual-asset update adopts the prepared identities without fallback leveraging.

## Shared contract

The authoritative wire records are `SourceChangeModels` in
`service.translation.sourcechange`. REST, MCP, CLI, and UI use the same JSON.

- `POST /api/source-change-bundles/export`: `ExportRequest {tmTextUnitIds, locales?}`
  returns `ImportRequest {importId, dryRun:true, strings, reviewProject:null}`.
  Omitted/empty locales includes configured target locales. Explicit unknown locales fail.
- `POST /api/source-change-bundles/save`: accepts that edited `ImportRequest`;
  omitted/null `dryRun` previews. Only `dryRun:false` writes.
- `POST /api/source-change-bundles/search-export`: accepts the existing Workbench search body,
  literal `find`/`replacement`, optional target `locales`, and continuation `importId`/`cursor`.
  Returns `{bundle,nextCursor,scannedSources,unchangedSources}`. Follow every cursor, including
  pages with no changed strings, before previewing or applying the complete search.
- `POST /api/source-change-bundles/finalize-review`: accepts `{importId,itemIds,reviewProject,dryRun}`
  after source saves. It reads the operator's persisted receipts and requires the exact complete
  set of successful source items before routing review. Omitted/null `dryRun` previews.
- All four endpoints require an enabled administrator. MCP authorizes before converting input.
- Backend facade: `SourceChangeService.export(ExportRequest)`,
  `save(ImportRequest)`, and `requireCurrentAdmin()`.

Each source bundle contains `itemId`, `tmTextUnitId`, `assetId`, `assetPath`,
`repositoryName`, `name`, `source`, `comment`, `pluralForm`, `pluralFormOther`,
`newSource`, and `translations`. Export prepopulates `newSource` with `source`;
change it before applying. Item IDs are stable within the import.

Each translation contains `localeId`, `locale`, original
`tmTextUnitCurrentVariantId`, `tmTextUnitVariantId`, `target`, `targetComment`,
`status`, `includedInLocalizedFile`, `updatePolicy`, `newTarget`, and `decision`.
Export prepopulates `newTarget` with `target`. Decisions are:

- `REUSE`: explicitly keep the exact existing target and its status/inclusion for the new source.
- `REPLACE`: explicit target adaptation; saved as `REVIEW_NEEDED` and excluded from output
  until normal review decides otherwise. The desired target may be empty.
- `SKIP`: no target write. Missing and protected translations default to SKIP.

Original fields are validation baselines, not writable metadata. A source that has not changed is
rejected; target-only edits use the existing translation workflow. Donor or destination changes
produce conflicts. Keeping translations is an explicit caller decision for any source edit; the
operation does not assess source equivalence or infer whether a translation remains appropriate.
Normal translation integrity, update-policy, identity, and freshness checks still apply.
Virtual sources use the same preparation flow. A virtual asset's name identifies its active string,
but multiple source versions with that name can coexist in translation memory. Preparation leaves
the active version unchanged. A later normal virtual-asset update with the matching name, source,
and comment adopts the prepared identity and replaces the old active mapping without fallback
leveraging. Direct activation from a source-change bundle is outside this operation.

Save returns `{importId,dryRun,strings,reviewProject}`. Each source result includes
`itemId,tmTextUnitId,newTmTextUnitId,status,translations,error`; status is PREVIEWED,
APPLIED, REPLAYED, CONFLICT, or INVALID. Translation results contain
`localeId,locale,tmTextUnitId,tmTextUnitVariantId,action,target,status,includedInLocalizedFile`.
Review results contain `status` (NONE/PREVIEWED/CREATED/SKIPPED/FAILED), `projectIds`, and `error`.

## Transaction and retry boundaries

Export and request-shape validation precede apply. One source and all its selected locale writes commit
in one short transaction. Different sources commit independently. Exact immutable receipts keyed
by import UUID and item ID make successful retries idempotent; changed payloads under the same
key conflict. A failed item does not undo successful earlier items. Source metadata uses versioned conditional writes. Translation and policy reads register a
revision for each source/locale pair, including absent targets; participating writers validate and
increment these revisions at commit. A concurrent edit, deletion, policy change, or metadata change
rolls back that source, its translations, and its receipt. Ordinary writes for different locales do
not update or lock the parent source. Destination translations are create-only or exact no-ops.
Unique constraints resolve competing destination/receipt creation; an identical committed receipt
can be replayed after the losing transaction rolls back. No pessimistic source/translation reads
are used; the final conditional SQL writes still take normal database write locks until commit. Neither source creation nor extraction adoption invokes fallback leveraging.

## Optional review

`reviewProject` accepts `name`, optional `locales`, `teamId`, `dueDate`, and
`assignTranslator`. Omitted due dates default to seven days from initial project creation.
After every source item succeeds, create projects only for exact saved source/locale
pairs. A source conflict defers review so a resumed import can create the complete membership. No status/inclusion changes happen while creating projects. Retry project creation separately
from imports, without duplicating successfully created projects. Existing review assignment and
locale/project grouping remain authoritative. Each locale's project and immutable receipt commit
in a separate transaction. An identical retry returns the original project IDs, even if review
has since progressed. Changed review options or membership under that same import/locale receipt
fail explicitly. Review membership comes from the exact committed receipt variants, checked
against current translation and policy revisions before commit, without locking parent sources.
A notification outbox entry commits with the project and receipt. A worker claims committed entries
with conditional updates and delivers outside the database transaction, with bounded retry backoff
and expiring leases. Rolled-back projects cannot notify. Delivery is at least once: a process crash
after a successful send can cause a duplicate notification. A failed review does not roll back saved sources; result status remains `FAILED`
with any successfully created project IDs so a retry can resume.

## Single-source UI

Administrators can choose **Prepare source change** from a text unit's full Details view once
any existing translation draft is saved or discarded. The dialog exports all configured target
locales and shows original source and translation metadata alongside editable values. Missing
or protected translations are skipped initially. The optional review controls choose the
project name, locales, team, due date, and assignment behavior.

Preview is required before apply; every edit invalidates the previous preview. After an apply
attempt, the payload and import UUID stay fixed so an uncertain response can be retried safely.
To revise an attempted request, export a new bundle. Per-source errors, review failures, saved
IDs, and review-project links remain visible. Source-file changes are still pushed normally.

## Workbench batch UI

Administrators choose **Bulk → Prepare source changes** in Workbench. The action
captures the active search filters, scans all matching source identities, and exports every configured
target locale for each source. Search locale and translation filters select sources; they do not limit
which translations accompany a selected source. Display limits and offsets do not restrict the batch.

Search export reuses the normal Workbench predicate builder, with SQL DISTINCT and source-ID keyset
pagination. Each response scans at most 100 sources; the first response records the highest matching
source ID so later insertions cannot grow the scan indefinitely. This is not a database snapshot:
concurrent edits may change search membership during scanning. The finished preview freezes the
returned identities and baselines, and normal freshness checks protect apply.

The dialog supports literal, case-sensitive source find/replace, with apostrophe replacement as the
initial example. It previews every changed source and reports ready, blocked, unchanged, and skipped
translation counts. Blocked sources require explicit exclusion before applying ready sources.
The UI shows Configure, Review, and Apply stages. Configuration offers only the preview action;
preview computes proposals and checks baselines, policies, and translation integrity without writing.
Review uses a viewport-sized surface with visible before/after differences, status filters,
paginated results, and fixed controls.
Only locale details are collapsed. Filters change the displayed rows, not the batch selected for apply.
Editing setup discards the preview; after apply starts, the payload stays fixed for retries.
The preview list has display pagination while retaining the entire batch. Review inputs and source
edits invalidate the preview. Missing and protected translations remain skipped; existing translations
are kept by explicit choice without a source-equivalence restriction.

Apply sends bounded requests with one import UUID and immutable item IDs. Each source still commits
independently. Pause takes effect between requests; retry uses the fixed payload and replays successful
items safely. Downloadable prepared batches use `{bundles:[ImportRequest,...],reviewProject,...}` and
can be resumed through the CLI; receipts are downloaded separately. No source files are changed.

Optional review is finalized after every selected source succeeds, across all save pages. It creates
projects for the complete saved set per locale rather than per page. Receipt lookups are bounded;
project creation retains the existing independent transaction per locale. Review finalization accepts
up to 10,000 source items and reports that limit explicitly; paginated source preparation has no such
total-item cap. Any larger review must use the existing review workflow separately.

## CLI and MCP

CLI commands `source-change-export`, `source-change-search-export`, and `source-change-save` share the REST contract.
Save previews by default regardless of the file's `dryRun`; `--apply` is required to write.
CLI output preserves the complete receipt before reporting partial source/review failure with
a nonzero exit. MCP tools `source_change.export` and `source_change.save` share the same payload;
clients must inspect every source status and the independent review status. `source_change.search_export`
exposes the search cursor contract and `source_change.finalize_review` routes the complete saved import.
CLI search export follows every page into an editable collection, and save accepts both individual
bundles and collections. Only explicit `--apply` permits writes, including for downloaded UI batches.
The retired flat
UPSERT surface fails explicitly; existing translation-only batch uploads are unchanged.

## Delivery and validation

The delivery includes server preparation, guarded apply, REST/CLI/MCP, batch source changes from
Workbench searches, a single-source UI from Details, and optional review routing. General AI adaptation
and a global transformation
workspace remain follow-ups. Keep production data out of public fixtures and docs. Tests use mocks
and in-memory databases. Local checks do not establish deployment or production-engine concurrency or contention behavior.

Build deployment artifacts with `mvn -pl webapp,cli -am -Pfrontend clean package` so the UI is
included and obsolete upsert classes are removed. Migration V138 adds the receipt table.
V139 adds per-locale translation revisions, V140 adds the review notification outbox, and V141
adds metadata version columns. Deploy these migrations before the matching application. The
receipt entity lives in the application's standard entity-scan package. The entity-discovery
regression test checks the production scan configuration without starting external services.
All application writers must run the revision protocol before source-change apply is used;
older processes in a mixed-version rollout do not advance these guards. Local HSQL tests cover
conflict and rollback behavior, but do not certify contention on the deployment database engine.
Deploy the matching CLI artifact and refresh MCP tool discovery for the new commands.
