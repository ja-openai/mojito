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
`newSource`, and `translations`, with optional `existingTranslationPolicy` and `destinationFingerprint`.
Export prepopulates `newSource` with `source`;
change it before applying. Item IDs are stable within the import.

Each translation contains `localeId`, `locale`, original
`tmTextUnitCurrentVariantId`, `tmTextUnitVariantId`, `target`, `targetComment`,
`status`, `includedInLocalizedFile`, `updatePolicy`, `newTarget`, `decision`, and optional `statusPolicy`.
Export prepopulates `newTarget` with `target`. Decisions are:

- `REUSE`: explicitly keep the exact existing target for the new source.
- `REPLACE`: explicit target adaptation. The desired target may be empty.
- `SKIP`: no target write. Missing translations default to SKIP.

Existing `PRESERVE` and `READ_ONLY` translations default to `REUSE`. They are copied unchanged,
including their update policy and original status/inclusion metadata. Target adaptation is disabled
for them; translation integrity failures still override status and inclusion as described below.
The original translation is never modified, and an existing protected destination is never overwritten.

`existingTranslationPolicy` defaults to `KEEP_EXISTING`: preserve each existing destination
variant and its status, inclusion, comment, and update policy; fill missing selected locales.
`OVERWRITE` explicitly imports prepared targets into existing unprotected locales. A protected
destination conflicts rather than silently accepting an overwrite. `SKIP` never writes or deletes.
Keeping a destination does not run integrity checks or modify its metadata. Preview reports
`KEPT`, `ADDED`, `REPLACED`, or `SKIPPED` for each locale and the existing target for comparisons.
A reused destination may already be active; preview flags this because overwriting its targets
can change currently used translations immediately without changing source usage mappings.

Preview returns a per-source `destinationFingerprint`, echoed in that source's apply payload.
It covers the destination identity and selected locale baselines; changes after preview conflict.
The UI always carries it into apply and download. `OVERWRITE` requires a fingerprint when applying;
legacy default-keep callers may omit it. Choice and fingerprint are part of the immutable retry
payload. Transaction-time optimistic guards still protect reads and writes through commit.
The preview fingerprint includes the current extraction identity and destination usage state,
but excludes metadata counters advanced by the guards themselves. Apply also fences the extraction
version so concurrent virtual-source activation rolls back the source transaction.

Workbench retains prepared source and target text before server validation. Rechecking after a
validation request fails, or after changing only the destination choice or status, reuses those
values and asks the shared backend planner for fresh outcomes. It does not repeat search/replacement
or AI adaptation. Changing text-preparation settings starts a new preparation. Apply and uncertain
retries submit the fixed reviewed payload; the server still checks integrity and optimistic freshness.

`statusPolicy` independently chooses the prepared translation's status:

- `KEEP`: retain the original status and inclusion flag; if there is no original target, use Needs review.
- `NEEDS_REVIEW`: use `REVIEW_NEEDED` with `includedInLocalizedFile=true`.
- `ACCEPTED`: use `APPROVED` with `includedInLocalizedFile=true`.

Omitted/null `statusPolicy` preserves status for `REUSE` and uses `NEEDS_REVIEW` for `REPLACE`.
For every newly added or overwritten translation, preview and apply run the integrity checks
using the **new** source as reference for that locale, including unchanged targets. The source itself
is not integrity-checked. A translation integrity failure overrides the chosen status with Rejected
(`TRANSLATION_NEEDED`, `includedInLocalizedFile=false`). It appears
as `integrityError` in the translation result and is recorded in the saved translation comment.
It does not block preparation of the source. A passing integrity check does not establish semantic
equivalence or translation quality.

Original fields are validation baselines, not writable metadata. A source that has not changed is
rejected; target-only edits use the existing translation workflow. Donor or destination changes
produce conflicts. Keeping translations is an explicit caller decision for any source edit; the
operation does not assess source equivalence or infer whether a translation remains appropriate.
Update-policy, identity, and freshness failures still block preparation. Translation integrity
checks determine the resulting translation status as described above.
Virtual sources use the same preparation flow. A virtual asset's name identifies its active string,
but multiple source versions with that name can coexist in translation memory. Preparation leaves
the active version unchanged. A later normal virtual-asset update with the matching name, source,
and comment adopts the prepared identity and replaces the old active mapping without fallback
leveraging. Direct activation from a source-change bundle is outside this operation.

Save returns `{importId,dryRun,strings,reviewProject}`. Each source result includes
`itemId,tmTextUnitId,newTmTextUnitId,status,translations,error`, plus `destinationFingerprint`
and `destinationActive`; status is PREVIEWED,
APPLIED, REPLAYED, CONFLICT, or INVALID. Translation results contain
`localeId,locale,tmTextUnitId,tmTextUnitVariantId,action,target,status,includedInLocalizedFile`,
plus `outcome`, `existingTarget`, the resulting `updatePolicy`, and optional `integrityError`.
Review results contain `status` (NONE/PREVIEWED/CREATED/SKIPPED/FAILED), `projectIds`, and `error`.

## Transaction and retry boundaries

Export and request-shape validation precede apply. One source and all its selected locale writes commit
in one short transaction. Different sources commit independently. Exact immutable receipts keyed
by import UUID and item ID make successful retries idempotent; changed payloads under the same
key conflict. A failed item does not undo successful earlier items. Source metadata uses versioned conditional writes. Translation and policy reads register a
revision for each source/locale pair, including absent targets; participating writers validate and
increment these revisions at commit. A concurrent edit, deletion, policy change, or metadata change
rolls back that source, its translations, and its receipt. Ordinary writes for different locales do
not update or lock the parent source. Existing destination translations are retained by default;
explicit overwrites use the same guarded translation import path.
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
locales and shows original source and translation metadata alongside editable values. Preserved
and read-only translations are carried unchanged with their protection. The optional review controls
choose the project name, locales, team, due date, and assignment behavior.

Preview is required before apply; every edit invalidates the previous preview. After an apply
attempt, the payload and import UUID stay fixed so an uncertain response can be retried safely.
To revise an attempted request, export a new bundle. Per-source errors, review failures, saved
IDs, and review-project links remain visible. Source-file changes are still pushed normally.

## Workbench batch UI

Administrators choose **Bulk → Prepare source changes** in Workbench. The action
captures the active search filters, scans all matching source identities, and exports every configured
target locale for each source. Search locale and translation filters select sources; they do not limit
which translations accompany a selected source. Display limits and offsets do not restrict the batch.
Search filters are configured in Workbench; the batch setup does not repeat a read-only filter recap.

Search export reuses the normal Workbench predicate builder, with SQL DISTINCT and source-ID keyset
pagination. Each response scans at most 100 sources; the first response records the highest matching
source ID so later insertions cannot grow the scan indefinitely. This is not a database snapshot:
concurrent edits may change search membership during scanning. The finished preview freezes the
returned identities and baselines, and normal freshness checks protect apply.

The dialog supports literal, case-sensitive source find/replace, with apostrophe replacement as the
initial example. Target handling defaults to **Keep unchanged**. Administrators can instead choose
**Apply same replacement** or **Adapt with AI**, then explicitly select the target locales to change.
Search locales, target-adaptation locales, and optional review-project locales are separate scopes.
The operation considers translations only for sources changed by the source replacement; it does not
perform target-only edits for unchanged sources.

The literal target mode applies the source find/replacement pair to every occurrence in eligible
existing translations in the selected locales. The AI mode uses the existing `requestAiReview`
draft-job client and `/api/ai/review/jobs`; it adds no source-change generation endpoint. Each request
includes the old source, new source, existing translation, target locale, and optional adaptation
instructions. It uses the operator's saved AI Review preset and makes one request per eligible
source/locale pair, with at most two requests in flight. These are ordinary Responses requests,
not provider Batch API requests. AI work can be cancelled during preview. It produces
draft targets and does not save translations. Product names and typography are locale-dependent;
locale selection and adaptation instructions make the requested treatment explicit.
AI leaves existing empty or whitespace-only targets unchanged instead of generating from scratch.
Literal mode still applies the requested replacement to eligible existing targets, including blanks.

Only existing translations with `NORMAL` update policy and a non-`SKIP` decision are eligible
for adaptation.
Unselected locales keep their exported decisions and targets. A literal replacement with no match
or an unchanged AI proposal remains `REUSE`; changed targets use `REPLACE`. The separate status
selector offers **Keep original status**, **Needs review**, and **Accepted**, plus **Let AI decide**
when target mode is **Adapt with AI**. Keep-target mode
defaults to `KEEP`; literal and AI modes default to `NEEDS_REVIEW` for the selected locales even
when their target text does not change. The operator can override that default. Other locales
preserve their original status, subject to the integrity-failure override for every non-skipped
translation. Preserved and read-only translations are copied unchanged with their original policy.
Original IDs, targets, statuses, and policies remain immutable validation baselines.

Source-change AI requests use a dedicated structured response on the existing AI Review job surface.
It assesses the prepared target against the proposed source and returns `ACCEPTED` or `NEEDS_REVIEW`
with a reason in the same generation call. This differs from ordinary AI Review, which assesses the
original target. Recommendations are cached as client metadata even when a fixed status is selected;
status-only repreviews do not regenerate text or status. Missing or unknown recommendations become
Needs review. The client resolves Let AI decide to the existing concrete `statusPolicy` values before
preview/save; downloaded batches and immutable retry payloads contain those resolved values. The
server still decides the final outcome, including kept destinations and integrity rejection.

Preview shows every changed source and its proposed targets and reports ready, blocked, unchanged,
and skipped translation counts. Blocked sources require explicit exclusion before applying ready sources.
The UI shows Configure, Review, and Apply stages. Configuration offers only the preview action;
preview computes proposals and checks baselines, policies, and translation integrity without writing.
Each source preview runs in a read-only transaction and releases its loaded entities afterward,
avoiding automatic flush scans and persistence-context growth across a batch. Workbench sends
preview requests in groups of five sources and reports each completed group. Closing the dialog
aborts the browser's pending preview request and stops further groups; it does not cancel an
Apply request or guarantee cancellation of work already running on the server.
Review uses a viewport-sized surface with visible before/after differences, status filters,
paginated results, and fixed controls.
Only locale details are collapsed. Filters change the displayed rows, not the batch selected for apply.
Editing setup discards the preview; after apply starts, the payload stays fixed for retries.
The preview list has display pagination while retaining the entire batch. Source and target setup
edits invalidate the preview. Existing translations are kept by explicit choice without a
source-equivalence restriction.

Apply sends bounded requests with one import UUID and immutable item IDs. Each source still commits
independently. Pause takes effect between requests; retry uses the fixed payload and replays successful
items safely. Downloadable prepared batches use `{bundles:[ImportRequest,...],reviewProject:null,...}` and
can be resumed through the CLI; receipts are downloaded separately. No source files are changed.

The optional **Open review setup after applying** checkbox creates a separate Workbench collection
after every selected source succeeds, across all save pages. Its membership contains the deduplicated
replacement IDs returned by successful saves, not the original IDs. Existing collections are preserved.
The UI opens the normal `/review-projects/new` page with that collection selected. The existing review
creation form owns project name, locales, team, due date, assignments, and final submission. Source
preparation itself does not create review projects or send review notifications. A failed handoff can
be retried without resaving successful sources or creating another collection.

Review membership follows the normal collection workflow and uses the current translations when
the operator submits that form. REST/CLI/MCP callers can still use receipt-based review finalization
for exact saved variants; that endpoint accepts up to 10,000 source items. It is not invoked by the
Workbench batch dialog.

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
Workbench searches with optional locale-scoped literal or AI target adaptation, a single-source UI
from Details, and optional review routing. A global transformation workspace remains a follow-up.
Keep production data out of public fixtures and docs. Routine tests use mocks and in-memory
databases. The opt-in local MySQL lane uses disposable, randomly named schemas and synthetic rows;
it exercises actual guards and migration SQL without starting application workers or sending
notifications. It does not establish production load, migration duration, or deployment readiness.

Build deployment artifacts with `mvn -pl webapp,cli -am -Pfrontend clean package` so the UI is
included and obsolete upsert classes are removed. Migration V138 adds the receipt table.
V139 adds per-locale translation revisions, V140 adds the review notification outbox, and V141
adds metadata version columns. V133 creates the settings table with its optimistic revision for
settings and membership writes. Deploy these migrations before the matching application. The
receipt entity lives in the application's standard entity-scan package. The entity-discovery
regression test checks the production scan configuration without starting external services.
All application writers must run the revision protocol before source-change apply is used;
older processes in a mixed-version rollout do not advance these guards. Both normal review-project
creation (including the collection handoff) and dedicated snapshot finalization enqueue notifications
in the project transaction. The worker delivers after commit and retries delivery failures. Delivery
is at least once: a crash after sending but before recording completion can cause a duplicate.
Deploy the matching CLI artifact and refresh MCP tool discovery for the new commands.


### Local database checks

With an existing MySQL server on loopback, opt in with `-Dmojito.test.localMysql=true` when running
`ReleaseSettingsMigrationTest`, `SettingsOptimisticConcurrencyTest`,
`AiTranslateAutomationConfigConcurrencyTest`, `TMTextUnitRevisionServiceTest`,
`SourceChangeMetadataGuardTest`, and `ReviewProjectNotificationOutboxTest`. The fixture creates and
removes only its own random schema; it never repairs an existing application database. Port defaults
to 3306 (`mojito.test.localMysql.port` can override it). Credentials come from
`MOJITO_TEST_MYSQL_USER` / `MOJITO_TEST_MYSQL_PASSWORD`, defaulting to a local root account with no
password. Leave the opt-in property unset for routine commits. These checks do not require Docker.

### Rollout and rollback

1. Before deployment, record the target engine version, applied Flyway versions/checksums, and a
   restorable database backup. Verify the table definitions and sizes for the V131/V137 additions
   and all four V141 alters. Check metadata-lock waits and actual migration duration in that
   environment; a successful small local migration is not a timing estimate for production.
2. Stop settings edits, source-change Apply, and translation-writing API/worker activity during
   the transition. Drain existing write transactions. Apply the migrations through V141 and
   validate Flyway history; do not repair checksums merely to make validation pass.
3. Upgrade every API and worker writer before allowing new writes. Old instances cannot safely
   coexist as writers because they do not advance the new optimistic revisions. Start the outbox
   worker only with the matching code, then resume writes and verify a small apply/retry and
   collection-to-review flow, including a notification delivered from a committed project.
4. If rollback is needed, stop writers and outbox delivery first. V134 converts generation additions
   to complete overrides; an older application interprets subsequent edits differently. Reconcile
   settings into the old representation or restore a coordinated database/application backup before
   enabling old writers. An image-only rollback is insufficient. Account for already committed
   source changes and delivered notifications; restoring a database cannot unsend a notification.
