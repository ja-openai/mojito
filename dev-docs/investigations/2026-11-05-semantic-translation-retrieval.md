# Semantic retrieval for translation quality and freshness

Date: 2026-11-05. Local source inspected at `9afdaffb81`.
This is an investigation and proposed experiment. No hosted index, provider pilot,
live translation, deployment, or account-availability check was performed.

This complements the [broader translation redesign](../design/041-contextual-ai-translation.md)
and [context-quality pilot](2026-11-05-translation-context-pilot.md). That pilot
ran generation/review comparisons with supplied synthetic context; it did not
test hosted retrieval or establish a vector-store quality advantage.

## Recommendation

Evaluate full bilingual document context plus approved examples retrieved from
elsewhere in the repository. Keep the same document context, glossary, model,
instructions, and selected translation IDs in the comparison. For large catalogs,
use the same relevant file/document context in every arm. Semantic retrieval is
an additional quality hypothesis: it may resolve terminology or meaning that the
immediate document does not explain. It does not establish source adjacency,
approval, freshness, or translation correctness.

Compare a fresh isolated bilingual snapshot for each document run with a reusable
source index and authoritative target hydration
from Mojito. The first gives an explicit immutable corpus for a hosted pilot;
the second serves current targets without re-embedding target edits. Neither is
ruled out on cost. Application-controlled search is a useful initial orchestration
choice because references can be inspected before generation. For example, a
synthetic “Pause your membership” case could find approved examples distinguishing
a temporary suspension from cancellation despite different wording. A similarity
score alone cannot tell whether that distinction is correct for this passage.

Also evaluate a periodically refreshed baseline plus a searchable layer of saved
changes. This extends hydration to improve discovery of additions and corrections
while the baseline index catches up. Resolve the layers in the application before
providing context; simply attaching a corrections file is insufficient.

Retain model-driven retrieval as an experimental alternative. For mutable live TM, prefer
a custom search function that performs the same validation before returning data
to the model. Direct hosted `file_search` is more suitable for explicitly pinned
reference documents or a frozen evaluation corpus than mutable bilingual TM.
These are design recommendations, not measured quality results.

## What the platform documents

OpenAI hosted vector stores chunk, embed, and index uploaded files. Semantic
matching can retrieve related passages with little lexical overlap; generation
uses retrieved text. Ingestion can be asynchronous, and removed files can remain
in search results briefly because deletion is eventually consistent. A refresh
schedule or mutable “current” attribute therefore cannot establish freshness.
[Retrieval guide](https://developers.openai.com/api/docs/guides/retrieval).

Two API choices share that hosted infrastructure:

| Choice | Control and evidence | Consequence for Mojito |
| --- | --- | --- |
| Application calls `POST /v1/vector_stores/{id}/search` | Query, file-attribute filters, returned file IDs, chunks and scores are exposed | Resolve IDs, validate current state, and hydrate exact bilingual records before constructing generation input |
| Responses `file_search` | The model can search configured stores; request `include: ["file_search_call.results"]` to retain results alongside the response | Search content can reach the model before Mojito validates it; result logging afterward is not a freshness gate |
| Model calls a custom application search function | The application executes the function and returns tool output in a subsequent request | Can use hosted search internally while enforcing hydration before text reaches the model; requires a tool loop in Mojito |

The [search API reference](https://developers.openai.com/api/reference/resources/vector_stores/methods/search)
documents file-level filtering and result identities. The
[File Search guide](https://developers.openai.com/api/docs/guides/tools-file-search)
documents tool configuration, filters, and optional result inclusion. The
[function-calling guide](https://developers.openai.com/api/docs/guides/function-calling)
describes application-executed tools and their continuation flow. Neither hosted
option requires building an embedding/search engine from scratch. Application
scope, eligibility, representation, synchronization, and evaluation remain work.

ChatGPT Enterprise's documented uploaded-document workflow combines text placed
in context with retrieval from a private index described as a vector store.
That supports this pattern's use in that workflow. It does not establish one
universal store for every ChatGPT answer, memory, or training, or identity with
the public API's internal service. Do not generalize the article's model/window
figures to current models or other plans.
[ChatGPT Enterprise upload guide](https://help.openai.com/en/articles/10029836-optimizing-file-uploads-in-chatgpt-enterprise).

## Existing Mojito foundation

These findings concern local code, not a running deployment.

| Component | Reusable behavior | Gap relevant to this proposal |
| --- | --- | --- |
| [TM search](../../webapp/src/main/java/com/box/l10n/mojito/service/tm/search/TextUnitSearcher.java) and [shared search UI](../design/034-review-project-search.md) | Source/target lookup, locale/repository scope, current variants and used-string projections | Search matches are not automatically approved reference examples; the “hybrid” search name does not establish semantic retrieval |
| [OpenSearch service](../../webapp/src/main/java/com/box/l10n/mojito/service/searchindex/SearchIndexService.java) and [design 022](../design/022-search-index.md) | Language analyzers, lexical/fuzzy ranking, durable manual reindex jobs, variant identities and metadata | Mapping reserves a vector field, but document assembly does not populate it; queries are lexical/fuzzy. Results expose indexed text, and incremental updates/deletes are unfinished |
| [Glossary service](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/GlossaryService.java) | Scoped terminology matching and current locale guidance | Semantic examples complement explicit terminology; they must not silently override applicable glossary or style rules |
| [Document queries](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateDocumentContextQueries.java) | Short repeatable-read query, current extraction membership, exact repository/locale joins, aligned targets | Reuse the query pattern for bounded candidate IDs. The current row lacks target variant identity; this is not a general reference hydration API |
| [OpenAI client](../../common/src/main/java/com/box/l10n/mojito/openai/OpenAIClient.java) | Existing Java HTTP/Jackson wrapper, Responses generation, embeddings endpoint, file upload/download | No vector-store endpoint orchestration, Responses tool fields, search result/annotation records, or function continuation loop. This is a custom client, not an SDK version upgrade |
| [Evaluation/lineage](../design/033-translation-evaluation-and-learning.md) and [local pilots](2026-09-18-translation-eval-pilot.md) | Existing task/blob infrastructure, output validation, historical review evidence and synthetic runners | No controlled retrieval experiment or complete frozen Java replay boundary. Historical acceptance rates and the Python pilots do not establish production generation parity |

OpenSearch currently filters repository, target locale, and indexed currentness
in its fuzzy path; that is insufficient for approved references. Manual upserts
can leave old content or deleted records. Its reserved vector mapping and the
client's embedding endpoint are useful building blocks for a self-managed
alternative, but do not mean semantic search is implemented. Hosted search is
worth comparing without first completing a self-managed vector subsystem.

## Fresh isolated snapshots before a translation run

Re-uploading before each document run is a valid quality-first experiment. A run
may translate many selected units through several model calls; it can share one
immutable snapshot. Re-uploading identical content before every individual string
or model call has no established freshness or quality benefit.

Proposed snapshot workflow:

1. Capture a coherent current source/target snapshot for the intended repository,
   branch, locale and document/reference scope. Include identity, order, membership,
   descriptions, source/target revisions, approval/inclusion state, and missing or
   stale relationships. Filter trusted examples under the explicit eligibility
   policy; retain historical targets only where deliberately labeled as such.
2. Build an exact manifest of uploaded bytes and their identities, source/target
   state, applicable glossary/style versions, representation and chunking settings.
   Create an isolated store and upload only that snapshot's files. A complete
   corpus manifest is required; a timestamp or maximum modified date is inadequate.
3. Wait for every required file to finish indexing successfully and verify store
   membership against the manifest. An upload acknowledgment or a terminal batch
   with failed files is not readiness. On partial failure, fail the arm or report
   an explicitly degraded run; never call it a complete snapshot.
4. Bind all requests in the run to that immutable store/version. Do not update it
   during the run. Record the returned hits and selected references. For direct
   model-driven File Search, enable result inclusion and reject unknown identities.
5. Check selected and reference dependencies before applying results. A human edit
   after capture still creates a conflict even when indexing was successful.
   Describe results as based on the capture revision, not perpetually current.
6. Reuse a completed snapshot in a later run only if its exact manifest still
   matches the newly captured intended scope and the store/files remain available
   and ready. Otherwise build a new snapshot. Expire obsolete stores afterward;
   cleanup is independent of freshness correctness.

The isolated-store choice avoids mixing old and new versions and does not depend
on deletion becoming visible. Uploading into the same mutable store without
verified version/membership isolation does not provide that guarantee. Other
exact-version selection mechanisms could work, but need their own evidence.

A fresh upload addresses index staleness at capture time. It cannot repair a
current Mojito target that still translates an older source. Preserve verified
previous-source/stale metadata and do not relabel that pair approved/current
merely because it was uploaded again. It also cannot prevent later edits or
guarantee that search will return the complete document.

If the full bilingual document already fits inline, uploading that same document
does not establish extra context value. The useful retrieval corpus may instead
be a larger, captured library of approved examples from other documents. Keep
that scope identical when comparing architectures.

Snapshot refresh and query orchestration are separate choices. An isolated
bilingual store can use application-controlled search or hosted File Search.
Compare a freshly built store with verified reuse of an identical completed
snapshot before assuming rebuilding improves results. Then compare that snapshot
approach with source-only indexing and current-target hydration. Record quality,
readiness failures, capture-to-ready latency, retrieval results and resource use.
Continuous synchronization is not a prerequisite for an isolated offline pilot.

## Freshness with a mutable candidate index

Proposed request flow:

```mermaid
flowchart LR
    A[Selected source and context] --> B[Candidate search]
    B --> C[Resolve IDs through owned manifest]
    C --> D[Read current Mojito membership and targets]
    D --> E[Validate scope, versions and eligibility]
    E --> F[Aligned references plus document context]
    F --> G[Generate selected translations]
    G --> H[Recheck dependencies before applying]
```

The semantic index locates candidates. Never copy its old target snippets directly
into authoritative prompt context. Resolve each returned file through an
application-owned manifest to repository, asset, text-unit identity, and indexed
source/context fingerprint. An ID read from arbitrary retrieved prose is not
sufficient identity or permission evidence.

In one bounded authoritative read, validate:

- The caller's permitted repository and reference scope, source locale, exact
  requested target locale, and chosen current branch or virtual-asset membership.
  Cross-repository or regional-locale fallback must be explicit policy.
- The indexed source and searchable source-context fingerprints match the current
  records. Source text alone does not detect a changed description, screen role,
  source usage, or other indexed disambiguating context.
- The unit still belongs to the active extraction. A historical TM row can survive
  a source change or deletion; existence of that row is insufficient.
- The current target belongs to this unit and locale, is nonempty, `APPROVED`,
  included in localized output, and satisfies the experiment's reference policy.
  Reject known stale leveraging, unresolved source alignment, and integrity
  failures. Approval is an eligibility signal, not proof of linguistic correctness
  or a human review; stronger human-reviewed eligibility needs its own provenance.
- Read the actual current source, target, description and status together. Keep
  current variant ID, content fingerprint, eligibility state and source/context
  fingerprint in the generation evidence. Recheck authorization at use.

The document provider's `targetState: current` describes alignment and can include
review-needed targets. It is not the approved-example eligibility policy above.
Likewise, a deliberately supplied stale selected target with its prior source
is historical context, not a trusted exemplar.

The [current-target entity](../../webapp/src/main/java/com/box/l10n/mojito/entity/TMTextUnitCurrentVariant.java)
has one pointer per text unit and locale. [TMService](../../webapp/src/main/java/com/box/l10n/mojito/service/tm/TMService.java)
creates variants and changes this pointer for ordinary translation changes.
The [source entity](../../webapp/src/main/java/com/box/l10n/mojito/entity/TMTextUnit.java)
has content and identity fingerprints. The current document query resolves
active branch extraction membership separately from merged search DTOs.

Virtual assets need the same contract. Their extraction hash may be null and
the extraction ID can remain constant across updates. Use source/context
fingerprints and actual membership, not just extraction ID or timestamp, as
version evidence. Reuse the explicit virtual position and usage scope when
needed for context; a semantic score is never a position.

If hydration or scope validation fails, omit the hit and record the reason.
Bound candidate oversampling so discarded hits can be replaced without an
unbounded scan. An unavailable DB means references cannot be validated; do not
fall back to cached raw snippets. If the experiment permits document-only fallback,
label the run degraded and retain it in the attempted retrieval-arm denominator.
Report conditional quality among successful retrievals separately.

With this gate, index lag primarily reduces recall: new or changed sources can
be missing, and stale hits consume candidate slots. It does not promise complete
retrieval, zero races, or that every hydrated reference is useful.

### What triggers an index update

| Change | Required response in the proposed source-only index | What protects generation while indexing lags |
| --- | --- | --- |
| New source, changed source or indexed description/context | Queue indexing after commit; coalesce repeated changes and retry idempotently | Accept only matching source/context revisions; changed/new material may be unavailable |
| Target text edit | No source re-embedding | Load the current target on the next authoritative read |
| Target approval, rejection, inclusion or deletion | No source re-embedding required for eligibility | Recheck the current pointer/status; discard ineligible or missing targets |
| Source deletion, obsolete branch membership or access removal | Queue removal/reconciliation | Current membership and access checks reject old hits even if search still returns them |
| Glossary or style policy change | Load current policy directly, or replace a deliberately versioned document | Validate the exact active policy version; do not treat indexed instructions as current by default |

Use a durable committed-change queue or outbox, retry state, and a periodic
reconciliation sweep. A sweep catches missed events; it is not the correctness
boundary. This lifecycle is proposed: the current manual search reindex job does
not supply transactional update/delete propagation. Existing PollableTask/Quartz
and extraction/virtual-update paths are integration points, not proof that a
reliable retrieval outbox already exists. Measure commit-to-search visibility
and failed/pending ingestion separately from freshness rejection counts.

The [Hibernate post-commit listener](../../webapp/src/main/java/com/box/l10n/mojito/service/eventlistener/EntityCrudEventListener.java)
currently schedules statistics, covers only selected entities, and catches
scheduling failures. It is not a durable source/membership change log.
[Source extraction](../../webapp/src/main/java/com/box/l10n/mojito/service/assetExtraction/AssetExtractionService.java),
virtual updates and removals supply concrete mutation paths to cover. The
[JDBC queue](../../webapp/src/main/java/com/box/l10n/mojito/queue/JdbcAsyncJobStore.java)
has an internal transaction-enlisted enqueue primitive, while ordinary public
submission uses a separate transaction. Correct commit/outbox wiring therefore
needs implementation and failure tests rather than assuming any queued job is atomic
with the source change.

There is no correctness-driven need to re-embed every translation hourly or daily
under this design. Set a source-index lag objective from measured missing-reference
impact. Target-only changes become visible at authoritative read time, without
waiting for a scheduled index refresh.

### Changes while generation is running

A fresh request snapshot becomes historical as soon as somebody edits a dependency.
The current AI importer does not compare against the generation-time expected
source/target versions: [AI Translate](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java)
uses `ALWAYS_IMPORT`; [the batch importer](../../webapp/src/main/java/com/box/l10n/mojito/service/tm/importer/TextUnitBatchImporterService.java)
reloads state and compares desired values but has no such expected-version
contract. Selection-only output prevents writes to reference IDs; it does not
prevent overwriting a newer edit to a selected ID.

Before a live retrieval rollout, add a transactional expected-state check at
application of selected results: selected source identity/content and membership,
expected current target pointer/content/status, and the reference/policy
dependencies used for that request. If a dependency changed, report the conflict
and regenerate or return the result for review; do not silently apply it as
current. A preflight query followed by an unguarded write still has a race.
Do not hold a database transaction open during model generation.

For an offline experiment, freeze both generation inputs and reference state at
one declared snapshot and never import outputs. That tests quality without
claiming to solve the production concurrency gap.

## Periodic baseline plus saved changes

A periodically rebuilt document/search snapshot can be combined with changes
saved since its checkpoint. This is another proposed freshness/availability
design, not current Mojito behavior. It addresses a limitation of hydration alone:
current targets can replace stale hits, but hydration cannot discover a newly
relevant source record that the baseline search never returns.

For a coherent document, load the current records directly when practical. Where
a baseline is useful, reconstruct its current view by applying changes before
serialization. Key changes by stable identity, source revision and locale/scope;
apply source/target edits, membership changes, order changes, deletions and
approval/inclusion changes. Resolve moves and source-identity replacement explicitly.
An old target must not be paired with a new source without its stale relationship.

For cross-document examples, search both the baseline and recent changes, union
and deduplicate candidate IDs, then hydrate and validate authoritative current
records. The recent layer must include new sources, altered source-side meaning,
newly approved targets and terminology corrections. Searching a bounded recent
set directly or through lexical matching can make records available before
embedding finishes. Semantic ranking of that layer is a separate capability;
do not promise immediate semantic recall merely because the edits were saved.
Record any bound that omits recent changes and measure its effect. An edit's
availability also does not guarantee that ranking will select it.

Use a durable change log and a checkpoint tied to a coherent database snapshot,
with a defined order for changes to the same identity. Select a run cutoff and
apply all relevant committed changes through it. A gap must be detected and
recovered from authoritative state, not interpreted as “no changes.” This change
stream is new work; existing statistics callbacks are insufficient.

When consolidating, build a new baseline through a declared checkpoint, verify its
files/indexing and membership, and switch the baseline pointer atomically. Retain
and replay all changes newer than that checkpoint, including edits made while
the baseline was being built. Do not clear the recent layer based on build finish
time or lose tombstones during compaction. Both a delayed rebuild and a delayed
event consumer must be observable; authoritative hydration remains necessary.

Uploading old documents and a corrections file together leaves contradiction
resolution to retrieval and the model. Search could return only the old passage.
An application search wrapper must replace/remove obsolete content before
returning evidence, or materialize a new resolved immutable snapshot for the run.
Raw hosted File Search over both layers does not implement this merge contract.

Saved drafts can inform current-document context when clearly labeled. Reusable
examples should follow the stronger approved-reference policy, and an approved
edit is not proof of alignment with a later source revision. Keep current glossary
and style policy authoritative. Supplying saved edits in context changes the
model's evidence; it does not train or adapt its weights.

LILT describes confirmed translations entering TM and confirmed edits updating
its adaptive AI during a project. That supports the feedback-loop principle.
Its public description does not establish a baseline-plus-changes architecture,
vector-store implementation, or use of OpenAI hosted search. Mojito's proposed
context/retrieval changes should not be described as the same adaptive model
training. [LILT translation-memory lifecycle](https://lilt.com/help-center/translation-memory-systems),
[LILT translation memory and adaptive NMT](https://lilt.com/what-is-translation-memory).

Evaluate a sequential correction case: freeze a baseline, save and approve a
terminology correction, and translate a related passage before any baseline
reindex. Compare hydration alone with baseline-plus-recent search. Check whether
the corrected example was discovered and whether it improved the next translation.
Repeat with an unapproved edit, approval revocation, a source change, deletion and
misleading similar examples. Also test compaction while new edits arrive, reordered
or missing events, and order/membership changes in virtual assets. A successful
merge and a relevant hit are separate from demonstrated linguistic improvement.

## Representation and retrieval alternatives

Start the small source-only pilot with one short source unit and its useful
source-side context per indexed file, mapped through the manifest. File-level
attributes then describe one unit's scope. Hydration reconstructs a whole aligned
source/target pair regardless of which source chunk matched. The source and target
do not have to survive hosted chunking together because the target comes from
Mojito. This representation is a pilot choice; measure file counts, ingestion
limits and update overhead before choosing a production layout.

Larger bundled files require a deliberate chunk-to-unit mapping. Do not assume
every chunk repeats an ID, every file-level filter describes every unit in that
file, or neighboring chunks preserve bilingual alignment. Reject unmappable
results. Preserve source occurrences separately from retrieval identity.

Compare these alternatives without changing unrelated generation settings:

| Alternative | Potential quality value | Freshness and engineering tradeoff |
| --- | --- | --- |
| Existing lexical/fuzzy candidates plus hydration | Exact terms, identifiers, spelling variants; useful control | Same approval/current-state gate is required |
| Fresh isolated bilingual snapshot per run, or exact-manifest reuse | Coherent captured examples and explicit version isolation | Wait for every file; no live freshness after capture; compare rebuild versus verified reuse |
| Hosted source-only semantic candidates plus hydration | Different wording and source-side disambiguation | Avoids target reindex churn; may miss useful target-language matches |
| Periodic baseline plus recent-change search and hydration | Newly useful examples and terminology corrections can be found before a baseline rebuild | Requires a complete change stream, ordered merging and checkpoint-safe consolidation; recent semantic coverage must be measured |
| Hosted bilingual candidates plus hydration | Target wording and bilingual relationships can influence ranking | Target edits require index refresh for accurate ranking; hydrate current text regardless and reject or rerank changed-version hits |
| Model-driven custom search plus hydration | Query reformulation or further searches after an ambiguous result | Adds a bounded tool loop and transcript capture; no presumed quality advantage |
| Direct hosted `file_search` on a frozen or pinned corpus | Tool-managed retrieval over stable guidance and examples | Raw retrieved passages reach the model; pinned validity and coverage must be explicit, and live TM freshness is not guaranteed |
| Embeddings in the existing OpenSearch index | More control over record boundaries and retrieval policies | Requires embedding generation, semantic queries, synchronization and operational work; no quality advantage established |

A source-only search can use the selected source, description, document role and
nearby source as its query. Query rewriting, multilingual queries, ranking and
example count are independent experimental variables. Deduplicate examples
already present in the document context. Retrieved examples are
reference evidence, never higher-priority instructions. Keep glossary/style
precedence explicit and keep retrieved IDs out of required output membership and
any separately reviewed dependent-edit proposals.

For model-driven search, enforce repository/locale scope and query/call/result
bounds in application code. A model-provided ID or filter cannot widen access.
Capture actual queries and hydrated results, not just final citations.

## Controlled comparison and acceptance evidence

Begin with 20–50 synthetic or explicitly authorized independent cases and a frozen
candidate corpus. Split development and held-out documents before tuning. Remove
each evaluation answer, its later reviewed target and near-duplicate copies from
the candidate corpus. Existing neighboring targets legitimately available at the
generation snapshot can remain. Keep these rules identical across all arms.

1. A: complete bilingual document context with the ordinary glossary/style policy.
2. B: exactly A plus approved examples found by semantic search. Compare fresh
   isolated bilingual snapshots (including exact-manifest reuse) with source-only
   indexing and authoritative hydration using the same frozen eligible corpus.
   Hold query construction and generation settings fixed to isolate these choices.
   Document-only versus retrieval is the primary quality comparison.
3. C: exactly A plus lexical/fuzzy examples from the same eligible corpus, using
   the same reference budget. This distinguishes semantic retrieval from simply
   adding examples.
4. After B is useful, compare custom model-driven search and
   direct hosted search on the same frozen corpus. Record absent searches and
   every actual reference supplied. A manually selected relevant-reference arm
   can distinguish retrieval failure from inability to use useful evidence.

Bilingual versus source-only indexing changes searchable representation and
ranking as well as lifecycle. Fresh upload versus reuse of identical completed
bytes isolates rebuilding; do not attribute the whole B contrast to freshness.
Add the sequential baseline-plus-changes comparison above to test learning from
recent corrections and discovery during indexing lag without retraining a model.

For large catalogs, repeat A/B/C with the identical relevant document/file window
as the base. The current document path's 32,768-byte safeguard is not a quality
optimum: a model-aware full-document evaluation may require a separate snapshot
adapter. Reserve the same document content in every arm; do not silently evict it
to fit examples. Record total request/output budgets, examples, formatting,
model/settings, repetitions, validator/repair behavior, and failed requests.
Retain the existing aligned-JSON versus anchored-text comparison as a separate
factor.

Include synonyms, ambiguous senses, terminology across documents, exact labels,
regional variants, human edits, virtual assets, misleading similar examples,
irrelevant references, and no useful match. Have bilingual reviewers compare
blinded candidates for meaning, coherence, terminology, locale appropriateness,
and unnecessary rewrites. Report per-case wins/ties/regressions and uncertainty;
use document-level groups when cases share context. Deterministic integrity checks
remain necessary but do not score linguistic quality.

Record retrieval relevance, useful-reference coverage, missing/filtered hits,
latency, provider usage and indexing work separately from translation quality.
Choose thresholds and promotion criteria before judging held-out outputs. If
retrieval adds no consistent benefit or creates substantive regressions, keep
document context alone; lower token cost is not the success criterion.

Before any live use, mock the freshness boundary for:

- Delayed, failed, duplicated and out-of-order ingestion; new content absent from
  search; obsolete hits occupying the candidate budget.
- Partial snapshot indexing, old and new versions in one store, completed unchanged
  snapshot reuse, unavailable/expired reused stores, changed manifest membership,
  and fresh uploads containing targets still aligned to an old source.
- Target edits between indexing and retrieval; revoked approval, changed inclusion,
  absent target and deletion still returned by search.
- Source changes with old identities still present in TM; changed source context
  with unchanged text; branch removal; repository/access and regional-locale mismatch.
- Virtual-asset edits with the same extraction ID and no raw-source hash.
- Chunk splits, repeated text, forged/unmapped IDs, and stale bilingual ranking.
- Policy changes and selected/reference edits during generation; atomic conflict
  handling before writes; no imports of retrieved IDs or dependent proposals.
- Cached results reused after any version/scope change, and unavailable
  authoritative storage without falling back to unvalidated snippets.

## Minimal next implementation

First implement a generation-only experiment adapter with frozen case and reference
snapshots, then a candidate-search interface, manifest mapping and hydration gate.
Add explicit hosted search to the existing HTTP client and preserve search/hydration
evidence in run artifacts. The isolated-snapshot adapter also needs scoped
store/file creation, every-file readiness checks and exact-manifest reuse. Test
offline with mocked search responses before a
separately scoped hosted pilot. Reuse the Java prompt and validation path rather
than claim parity for a new prompt assembled only in Python.

For a persistent production index, implement the chosen update/reconciliation
policy and measure recall under lag; event-driven indexing is the proposed way
to improve availability. For per-run stores, enforce snapshot readiness and
version isolation. Both need transactional expected-state checks before automatic
import. Direct hosted tool support or a custom model-driven loop remain controlled
alternatives. The document
alignment and ordering work remains useful throughout; retrieval does not replace
it. Hosted capability, configured account/model support, implemented integration,
and measured translation gains are four separate milestones.
