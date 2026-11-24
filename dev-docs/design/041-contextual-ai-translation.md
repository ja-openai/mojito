# Context, review and evaluation architecture for AI translation

November 5, 2026. Proposed redesign, informed by a synthetic pilot and a source audit at `9afdaffb81`. No production configuration, translation, or retrieval deployment was changed. The reported code-review advantage remains a hypothesis: concrete incidents were unavailable, and reviewers may also suggest preferences or incorrect changes. Missing incident links do not block the design. The pilot and its limits are recorded in the [context-quality report](../investigations/2026-11-05-translation-context-pilot.md).

November 23 implementation update: the online service and the
[Java evaluation runner](../../dev-tools/translation-eval/JAVA-README.md) now share
`AiTranslateGeneration` for request preparation and candidate validation. The runner
reuses the synthetic fixture families through production context providers, without
database access or TM import. This does not implement the complete snapshot/change
model, semantic retrieval, dependent edits, Learning workflow, or import freshness
guards proposed below. Historical Python experiments do not establish Java pipeline
parity and remain labeled exploratory.

## 1. Recommendation

Make the translation task a coherent, versioned document or product surface with a selected write scope. Keep text-unit identity for storage, review, diffs and import, but stop making that identity determine how much the model can understand.

Documents need their current structure, references, surrounding source and existing target text. Resource bundles need the screen, component, workflow, role and variable semantics in which their strings are used. A bundle is a storage container, not necessarily a meaningful translation group. Virtual assets need the same context contract without requiring a physical file or a PR.

Use source changes and PRs as evidence and triggers. Translate against a complete current snapshot, with relevant old state available for interpretation. A patch alone can omit the sentence, call site or target context needed to understand the change. It should not become the canonical translation database.

Give translation and review access to the same evidence. Evaluate a separate critic as an optional pipeline component; do not assume a second call repairs missing information or always improves correct translations. Capture every verified correction as an immutable feedback event and a candidate regression case.

### Practical adoption for location-rich catalogs

The normal generation mode is now `TRANSLATE`; historical `TARGET_ONLY_NEW` inputs remain
accepted. Context selection and permission to replace an existing translation are separate concerns.

Stored usage locations are the practical starting point for a large resource catalog. Current
`USAGES` already selects source strings sharing a file, but supplies source/comment references
without neighboring target translations. The richer `ASSET` request builder first tries complete
bilingual context, then shared usage files and nearby line/column positions. However, its loader
requires the asset snapshot to fit 2,000 units, 10,000 usages and 256,000 characters before that
request trimming can run. An over-limit snapshot supplies selected-only context marked
`unavailable`; selected existing targets are retained. It does not load a bounded neighborhood
directly from a larger catalog.

The next increment should query bilingual neighborhoods by usage path before applying whole-asset
loading limits, group compatible selections within those scopes, and reuse that evidence for AI
review. Keep complete context for small coherent assets, including virtual assets. Verify actual
extracted locations, effective repository settings, request membership and coverage before calling
the feature adopted. A repository-wide language label does not establish that every asset has
usable locations.

Normal interactive/background AI review currently uses per-unit evidence. The full MDX document
preview is for human review and is not evidence that AI review receives the complete blob. A source
usage path also does not supply the source code at that path. Reading an underlying source file
requires a revision-bound adapter; a complete translation catalog blob cannot recover missing
call-site semantics. Compare bounded excerpts or complete small files against the structured
evidence they add rather than assuming raw files are better. No global mode or deployment setting
is changed by this recommendation.

## 2. Findings from the current source

| Finding | Evidence and implication |
|---|---|
| Legacy related-string context is a bounded prefix of source/comment text. ASSET sorts by name/ID; USAGES groups by file, sorts by line, and substitutes an asset-text-unit ID when the line is absent. | [AiTranslateRelatedStringsProvider.java](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateRelatedStringsProvider.java#L125). Relevant context can fall outside the prefix; a source-file reference does not identify the rendered screen or role. |
| The current working copy has a richer ASSET path with bilingual context and optional order. Its request builder caps selected units at 64 and serialized input at 32,768 bytes. | [AiTranslateDocumentRequest.java](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateDocumentRequest.java#L19). This is useful infrastructure, not evidence that those boundaries optimize quality. Bytes are not model tokens or a measured quality ceiling. |
| Production generation already supports multiple units in some paths and includes glossary, locale/source rules and optional screenshots. | [AiTranslateService.java](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L580). “Mojito always translates one string at a time” would be inaccurate. Grouping, context modes, prompt buckets and legacy paths differ. |
| Interactive review builds a per-unit input, integrity context, user messages and an optional screenshot; it does not use the document-context builder in this inspected path. Background review already includes matched glossary terms; interactive review can receive glossary context from the UI, but neither shares the complete snapshot contract. | [AiReviewChatWS.java](../../webapp/src/main/java/com/box/l10n/mojito/rest/textunit/AiReviewChatWS.java#L137). Translation and review need a shared evidence boundary, while retaining different tasks and prompts. |
| Current source defaults use max reasoning for translation/background review, with separate interactive presets. | [translation settings](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateConfigurationProperties.java#L364), [review settings](../../webapp/src/main/java/com/box/l10n/mojito/service/oaireview/AiReviewConfigurationProperties.java#L32). Older notes about review always using no reasoning are stale. Deployment overrides were not inspected. |
| The Learning service calls text equality `exactAccepted`, while its query filters DECIDED decisions without carrying accepted status/inclusion. | [AiTranslateEvaluationService.java](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateEvaluationService.java#L107), [evaluation query](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateTextUnitAttemptRepository.java#L140). An unchanged but problematic target can be counted favorably. This is a source-level reporting gap, not measured production incidence. |
| Immutable review feedback already retains baseline, final text, attribution, reasons, status and problematic flags; agent proposals already carry exact baselines and dispositions. | [ReviewFeedbackCaptureService.java](../../webapp/src/main/java/com/box/l10n/mojito/service/review/feedback/ReviewFeedbackCaptureService.java#L128). Extend these foundations rather than building another disconnected feedback store. |
| Normal AI import passes ALWAYS_IMPORT; the inspected importer compares against current target state, not a supplied generation-time expected-variant/context snapshot. | [AI import](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L947), [import comparison](../../webapp/src/main/java/com/box/l10n/mojito/service/tm/importer/TextUnitBatchImporterService.java#L509). The redesign needs explicit stale-result fencing. Reuse existing guarded-write primitives rather than create a parallel write engine. This inspection does not establish an observed overwrite incident. |

## 3. What the pilot establishes

The [audited pilot report](../investigations/2026-11-05-translation-context-pilot.md)
records 127 completed provider calls and 291 correlated output observations from
nine synthetic units, three scenarios and French/German. Request hashes, selected
response membership, review-parent hashes, usage and arm aggregates were independently
recomputed. These are narrow lexical/structural probes, not human quality ratings.

The main evidence is that supplied meaning and usage can matter more than grouping
alone: isolated units passed 9/18 probes, grouped selected units 10/18, full supplied
source context with independent outputs 14/18, and bilingual context with explicit
usage/change facts 18/18. Review with the same poor context repaired 0/8 failing
probes; review supplied the missing context repaired 8/8. This supports an evidence
parity investigation. It does not establish that all reviewers outperform Mojito,
or that a second pass is necessary when generation has the right information.

The usage facts and code examples were manually authored synthetic evidence.
Treat them as an oracle-context arm. The next experiment must compare those facts
with what real extraction and PR adapters can actually recover, including errors
and missing facts. A successful oracle arm does not validate an extractor.

The pilot found no quality winner between raw code/diff and equivalent structured
facts, or between aligned units and anchored bilingual text. It cannot rank the
models/settings that all reached the probe ceiling. Its nine size probes produced
one selected target amid padding, not full long-document translations. Neither
these results nor the engineering bounds in current code establish a safe size
threshold. Human adjudication and natural, multilingual holdouts remain required.

## 4. The common context contract

Use one immutable `TranslationSnapshot` for generation, review and replay. The conceptual fields are:

```text
identity: repository, branch or virtual revision, source locale, target locale
scope: document / chapter / screen / component / workflow; stable scope ID
units: stable unit identity, current source, source revision, current position
occurrences: every call site or document occurrence, role, parent, local order
targets: variant ID, text, source version, review status, provenance
changes: added / source-edited / moved / deleted / usage-changed / context-changed
evidence: exact source excerpts, relevant code, screenshots, glossary and style versions
selection: units allowed to receive new targets; expected baseline variants
dependencies: hashes of the exact facts and references used by this request
coverage: included and omitted scopes, missing evidence, order certainty
configuration: complete prompt, context policy, model/settings, validators and versions
```

These are proposed concepts, not a requirement for a new graph database. Start with the existing asset/extraction/unit tables and an immutable manifest/blob. Scope manifests, complete dependency tracking and semantic change classification below are proposed capabilities, not guarantees of the current extractors. Record relationships explicitly where extractors know them; use derived relationships with provenance where they do not. Do not turn filename proximity or identical source text into asserted semantic identity.

For documents, retain source-owned structure and stable unit anchors. A model may read the entire document and emit several translations together while the importer still stores each unit separately. Source-owned markup is reconstructed with format adapters. Whole-file output and anchored prose remain evaluation alternatives, particularly when chunk boundaries obstruct natural target-language prose.

For resource bundles, group by actual product scope, including relevant units across resource files. Supply action versus status, variable type and meaning, plural/select branches, role, nearby labels and referenced messages. Namespace and file proximity are fallback evidence. Embedding similarity alone is insufficient: similar strings often have different senses.

For virtual assets, accept a revisioned caller manifest with optional scope IDs, positions, roles, occurrence links and references. Missing order means unknown order; full bilingual context can still help. A virtual change set supplies the same information a repository diff would, without requiring Git.

If one key is reused in incompatible senses, flag a source-authoring conflict and recommend splitting the key. More context cannot make one fixed target satisfy contradictory meanings. If source segmentation prevents grammatical agreement or reordering, support a reviewed larger translation segment or change the source message structure; do not force independent fragments to sound natural through a prompt alone.

### Snapshot completeness and provenance

A snapshot producer must identify the complete revision or explicitly mark it
incomplete. For Git, bind a base/head source revision to the extracted membership
and occurrences. For virtual assets, accept a revision manifest or completion
signal; a list of arriving events, timestamp, or unchanged extraction ID is not
proof that all changes have arrived. Use causal revision relationships and
idempotency keys, not arrival order or lexical hash order, to reject old work.

Git content, TM targets and policies are independently versioned systems. Their
combination is a declared composition of immutable source and database snapshots,
not one globally atomic read. Record the versions, verify source-to-extraction
alignment, and recheck mandatory dependencies at apply. Derived scope and role
inferences need provenance and uncertainty; missing relationships must not be
presented as a complete semantic dependency graph.

Use deterministic generator stubs for event-permutation tests. Verify that final
membership, selected baselines and stale-job fencing converge. Real models can
produce different valid wording across equivalent runs; convergence does not
require identical strings from nondeterministic generation.

### Retrieval and continuously available corrections

Preserve full coherent bilingual context as the quality baseline when it fits.
Semantic retrieval adds reference examples from outside that scope; it does not
replace exact neighboring text, prove reading order or authorize additional writes.
The [retrieval investigation](../investigations/2026-11-05-semantic-translation-retrieval.md)
compares three freshness designs alongside a lexical control:

- An isolated bilingual snapshot captured and fully indexed for a document run.
  Reuse it across the run's calls, and across later runs only when the complete
  manifest still matches and every file is ready. A fresh upload cannot repair
  source/target semantic staleness or prevent edits after capture.
- A source-only candidate index with authoritative current-target hydration.
  Source/context changes need indexing; target edits do not need re-embedding.
  Validate source fingerprints, scope, active membership and approval before the
  model receives a reference. Index lag can still reduce useful-example recall.
- A periodic baseline plus searchable saved changes. Search both layers, resolve
  edits, approval and deletions in the application, then hydrate current records.
  Keep changes newer than the consolidation checkpoint; a corrections file
  alongside an old file does not establish this merge behavior.

Application-controlled search and model-driven search are separate experimental
choices. A custom model-called function can enforce hydration. Raw hosted File
Search over mutable bilingual files can expose obsolete passages before validation;
use explicitly pinned snapshots or guidance when testing that path. Saved drafts
may inform labeled current-document context; reusable exemplars require the
stronger approved-reference policy. This is context reuse, not weight training.

No hosted retrieval experiment ran in the context-quality pilot. Its successful
structured-usage arm must not be presented as semantic-retrieval evidence.

## 5. Size-aware planning

Route by the size and coherence of the relevant scope, not the entire catalog or a fixed byte count. Keep input context size, output size and independent write scope separate.

```text
token feasibility:
  complete input + reserved output/reasoning + safety margin <= model context capacity
quality admission:
  evaluated strategy for the model, locale, scope, representation and evidence mix
```

Count the complete serialized request, including metadata, glossary, schemas and images where applicable. Reserve output for target-language expansion and any reasoning tokens that share the provider's output budget. Reject or split a plan before calling the provider if it cannot fit. Never silently truncate required source or remove a selected unit.

A measured operating range remains conditional and uncertain; quality need not decline monotonically with size. The numbers below are **initial experiment bands**, not validated routing limits:

| Relevant scope | Candidate strategy | Required comparison |
|---|---|---|
| Small, roughly up to 8k input tokens | Full source and available target context; joint selected translation if output fits | Source-only vs bilingual; joint vs separate; aligned units vs anchored prose |
| Medium, roughly 8–32k | Keep full-context translation as a quality baseline. Compare full context with complete section/component context plus exact dependencies. | Full vs scoped at equal output scope; omission, consistency, register, and reference resolution |
| Large, roughly 32–128k or outside the evaluated operating range | Hierarchical sections/chapters; shared document outline, entities and terminology; exact relevant evidence and overlapping boundaries | Full context where feasible, structural chunks, retrieval, and summary-assisted chunks; measure compression-induced errors |
| Very large document or resource catalog | Index the complete revision, build task-specific scopes, retrieve references across scopes; retain coverage and unresolved dependencies | Retrieval recall, wrong-sense contamination, cross-scope terminology, update convergence |

Output-heavy initial translations may need multiple batches even when all source context fits. Reuse the same frozen snapshot and shared terminology plan, record provisional generated context separately from human-approved references, and reconcile shared terms and boundary passages before publication. Compare serial and parallel chunk generation: parallelism can produce inconsistent decisions, while serial generation can propagate the first error.

A summary is a navigation aid and derived hypothesis, not a replacement for exact text supporting negation, quantities, pronouns or exceptions. An LLM-created terminology/entity plan also needs provenance and evaluation. Keep the full-context arm wherever feasible so a cheaper strategy must demonstrate that it preserves quality.

## 6. Initial translation, updates and random arrivals

Initial translation uses the complete current scope and a coherent target plan. Updates use current source plus old source/target and the change set. Preserve unselected human wording, but allow the model to report an affected neighbor separately. Do not import an unselected replacement merely because the model suggested it.

Queue arrival order must not determine document order or current truth:

1. Ingest events with source identity, revision and an idempotency key. Store deletion/move/usage changes as well as new text.
2. Maintain the latest complete scope snapshot. Coalesce pending work by scope and locale with a bounded wait; allow explicitly urgent work to bypass coalescing.
3. Compute affected units from the semantic change set and dependency graph. An unchanged string can require review when a heading, referent, code role, screenshot or terminology policy changes.
4. Freeze the selected units, reference variants, glossary/style revisions and relevant source/usage state. Produce a canonical request independent of event arrival sequence.
5. Generate candidates outside TM. Validate membership, format, meaning probes and cross-unit constraints.
6. At apply time, transactionally compare the current source/usage revision and expected target variants to the snapshot. A human edit or relevant new source event makes the result stale; retain it as evidence and replan. An old completion cannot overwrite a newer decision.
7. For a linked set of dependent translations, stage and publish a coherent set rather than exposing half of a terminology or agreement change. Unrelated references need not invalidate an entire huge repository; track the actual dependency read set.

Missing context should yield a visible `needs_context` or source-conflict outcome where the intended meaning cannot be determined, rather than a confident guess. The system may provide a provisional candidate under project policy, but must expose that state and reconsider it when the context arrives.

Reuse [TMTextUnitSaveGuardService](../../webapp/src/main/java/com/box/l10n/mojito/service/tm/TMTextUnitSaveGuardService.java)
for parent/current locking and exact expected-variant comparison. Reuse the
source/extraction validation pattern in
[ContentTranslationCandidateService](../../webapp/src/main/java/com/box/l10n/mojito/service/content/ContentTranslationCandidateService.java),
whose present scope is initial absent-history MDX/MF2 candidates. Extending that
contract to generic updates is new work. Record mandatory meaning/policy dependencies
separately from optional references; define which changes invalidate each candidate.
Do not invalidate a whole repository because an unrelated example changed, or
silently treat a meaning-changing dependency as optional.

The implementation tests must replay insertions in the middle, moves, deletions, duplicate events, late old revisions, branch divergence, same-text role changes, human edits during generation and old job completion after new job completion. The pilot's list-reversal test does not substitute for these state-machine tests.

## 7. How PRs and review feedback fit

A code-review system may appear stronger because it sees information Mojito did not receive, uses a different model or budget, has tools to inspect the repository, or benefits from a separate criticism task. It may also over-report style preferences. Without matched real incidents, their relative contribution is unknown.

Add a provider-neutral `SourceChangeContext` adapter. For GitHub, GitLab or another review system, resolve the exact base/head revisions; extract changed strings and all current relevant call sites, surrounding document sections, variable/branch semantics and linked screenshots. Preserve the raw hunk as evidence. Compile a compact structured change record and allow bounded source inspection when the record leaves ambiguity. PR descriptions are contextual claims, not an authority overriding actual current source behavior.

Trigger translation from the source change, but keep the complete current snapshot and translation identity in Mojito. Resource-only or translation-only PRs cannot provide source code context by themselves. An initial import has no useful diff; virtual assets may have no repository at all. All must work through the common snapshot contract.

For feedback, add a generic inbox adapter rather than GitHub-specific translation logic:

```text
review suggestion / accepted patch
  → resolve exact unit, locale, source revision and baseline target variant
  → record original comment, proposed target, evidence, author/provider and disposition
  → adjudicate defect vs preference vs wrong/stale suggestion
  → guarded correction in Mojito, where authorized
  → frozen regression case and optional scoped glossary/prompt/source-metadata proposal
  → compare on held-out cases before configuration promotion
```

An export-side mapping manifest should connect repository keys and file paths to exact source/target variants and the export revision. Do not map solely by fuzzy source text. Reuse the current immutable feedback events and agent-proposal states. Dedupe retries by provider/event ID and exact proposal revision. Applying an accepted external correction back to Mojito must verify the original baseline still matches; otherwise route a conflict for review. This closes the loop that would otherwise allow the next export to overwrite a PR fix.

Existing feedback capture occurs with saved decisions/corrections and retains
source, baseline/final variants, status and attribution. It is not a complete
external-suggestion inbox. Extend
[agent-review proposals and dispositions](../../webapp/src/main/java/com/box/l10n/mojito/service/agentreview/AgentReviewDecisionService.java)
and [Workbench feedback receipts](../../webapp/src/main/java/com/box/l10n/mojito/service/review/feedback/WorkbenchReviewFeedbackService.java)
for unaccepted suggestions, disagreement, retries and guarded application. Historic
glossary/style versions can be unknown, and existing lineage can omit payloads or
redact inline images. Preserve new evidence manifests explicitly instead of claiming
old requests are always replayable.

Feedback should improve the appropriate layer: missing context becomes extraction metadata; domain terminology becomes a scoped glossary entry; a recurring behavior becomes a tested instruction; a bad shared key becomes a source-authoring fix. Do not append every review comment to a global prompt, treat every edit as an error, or train on an unverified reviewer suggestion. Preserve disagreement and rejected suggestions so reviewer precision can be measured.

## 8. Validation and review

Always run deterministic checks appropriate to the format: exact selected IDs, no duplicates or omissions, valid syntax, placeholder/tag/URL preservation, selector semantics, protected literals, and rendering/extraction round trips. Validate every relevant plural/select branch and locale rule. Keep these separate from linguistic confidence; structurally valid text can still mean the wrong thing.

Compare three generation policies: one strong context-aware pass; a pass plus an independent evidence-backed critic; and a small candidate set with blinded ranking. Use the same snapshot for translator and critic. Measure how many correct targets each critic damages as well as how many defects it fixes. Test a different model for correlated failure reduction, without assuming model diversity guarantees independence or improvement.

Review budget should follow measured risk and quality: ambiguous short labels, source-role changes, contradictory TM, long dependencies and difficult message formats are candidates for escalation. Model self-reported confidence alone is not a gate. Require concrete error spans/evidence and allow “no change,” “both bad,” “uncertain” and “needs source clarification.” Keep downstream sampling, including good-looking outputs, to detect failures of the risk classifier itself.

## 9. Evaluation needed before choosing production defaults

The next dataset must include real, approved-to-use document and bundle snapshots, not just constructed ambiguities. Continue useful synthetic/public comparisons while incident examples are unavailable; obtaining private examples is not a prerequisite for the first replay interface. Recover complete generation-time input from lineage where available; label missing evidence rather than reconstructing it as fact. Include random successful and unreviewed work as controls alongside confirmed feedback cases. Separate initial translation, targeted update, role/context-only change, and post-editing tasks.

Split by document/feature and time, including near-duplicate clusters. Held-out final accepted targets and later reviewer explanations are evaluation labels, not generation input; historical selected targets legitimately available at the snapshot can remain as labeled context. Existing neighboring targets are allowed only if they existed at the case's snapshot time; retrieving today's glossary or accepted targets can leak the answer. Isolate development examples from final validation and rotate a fresh holdout after repeated tuning.

| Experimental factor | Arms to compare |
|---|---|
| Context availability | Selected strings; complete source; bilingual source/target; actual product/call-site/screenshot context |
| Representation | Aligned unit records; anchored source/target prose; source-preserving whole document |
| Change information | Current snapshot only; snapshot plus raw diff; snapshot plus structured change/usage metadata; manually curated facts versus actual adapter output |
| Output grouping | Independent selected units with identical context; coherent joint output; structural chunks; whole-document output |
| Prompt | Current prompt; surface-specific editorial instructions; compact fact/constraint-oriented prompt |
| Review | None; same-model critic; different-model critic; alternative candidates and ranking |
| Inference | Model and reasoning settings, tested separately from context/prompt changes |
| Retrieval and freshness | No extra examples; lexical versus semantic examples; isolated per-run snapshot versus exact-manifest reuse; source-only hydration; baseline plus recent changes |
| Size and lifecycle | Short through large natural documents, evidence positions, distractor scopes, initial full output, edits/moves/deletes, event permutations |

Use paired runs on the same cases, randomized scheduling, repeated generations for finalists, and complete failure accounting. Start with a manageable real-data pilot, then size the release sample for the regression rate the team needs to detect. Bootstrap uncertainty at document/feature level, not over correlated strings; do not claim significance from eighteen observations.

Primary quality evidence should be blinded bilingual assessment using an MQM-style rubric: accuracy, omissions/additions, terminology, grammar, register, locale conventions and consistency. Record severity and actual error spans, allow alternative valid translations and report regressions per locale/surface. Calibrate model judges to humans and report their false positives/negatives. COMET/MetricX-style metrics and exact-match/edit-distance are supporting signals, not the approval authority for short context-dependent UI strings. A reviewer seeing more context than the generator is appropriate for evaluation, but it must be documented.

Measure scope-level terminology and agreement, reference resolution, valid rendering, preserved unselected human edits, stale write prevention and final-state convergence. Also report total input/output tokens, actual cost when configured, retry counts and end-to-end latency per complete scope. Avoid comparing one isolated call with a whole-document call as if they complete the same work.

A release candidate must improve independently adjudicated quality on untouched cases, show no unacceptable major regressions in any target slice, pass structural/concurrency gates, and have a versioned rollback. The pilot does not establish these conditions. In particular, it has no Japanese/Arabic/Indic evaluation, actual PR incidents, full initial long-document output, screenshot comparison or human linguistic judgments.

## 10. Proposed implementation sequence and decision points

| Stage | Concrete implementation | Gate |
|---|---|---|
| Evidence and parity | Fix acceptance eligibility; freeze full inputs/configuration; expose a snapshot-in, candidate-out generation boundary shared with production. Reuse existing lineage and feedback. | Replay equivalent requests without imports or hidden live-data reads. |
| Controlled comparison | Add saved cases, experiment manifests, candidate storage and blinded judgments to Learning. Reuse current task/blob infrastructure and local runner concepts. | A real feedback case can be reproduced and compared against controls. |
| Generic context | Extend current generic asset context with document/resource/virtual scope manifests, occurrence semantics, target provenance and a coverage-aware context planner. | Measured benefit across actual document and bundle cases; no format-specific eligibility restriction. |
| Update correctness | Add dependency invalidation, coalescing, generation epochs, expected-target guards and coherent staging/publication. | Event-replay and concurrent-edit tests show no stale overwrites or order-dependent final state. |
| Review feedback adapters | Link exports and external findings to exact snapshots; import adjudicated feedback and guarded corrections into existing Mojito workflows. | One external correction survives the next export and becomes a replayable regression case. |
| Size/model policy | Run natural-document size sweeps and bilingual evaluation; select context, model and optional review policies per supported slice. | Quality gates pass with measured costs and rollback; then shadow and gradually enable. |

Do not start by building a new orchestration platform, fine-tuning a model, or globally enabling a second reviewer. First establish the shared evidence/generation boundary and a useful comparison workflow. The resulting architecture should support all of those later if experiments justify them.

## 11. Research supporting the experiment choices

Context-dependent translations can be individually fluent and still wrong in a document; this motivates explicit reference/consistency tests rather than BLEU-style aggregate success alone. [Voita et al., ACL 2019](https://aclanthology.org/P19-1116/).

Translation refinement research reports benefits from feedback while finding that the estimation strategy affects correction quality. This motivates a controlled critic comparison, not a guaranteed improvement for Mojito. [TEaR](https://arxiv.org/abs/2402.16379).

Long-text translation research reports degradation as document size increases in its tested systems; long-context retrieval research demonstrates sensitivity to evidence position. Neither establishes a current Mojito model's cutoff. [Long-text MT benchmark, ACL Findings 2024](https://aclanthology.org/2024.findings-acl.428/), [Lost in the Middle, TACL 2024](https://aclanthology.org/2024.tacl-1.9/).

WMT25's evaluation task reports persistent difficulty with error detection, precision/recall and minimal correction, and variation across languages. This supports human-calibrated judges, correct-translation controls and regression reporting. [WMT25 evaluation findings](https://aclanthology.org/2025.wmt-1.24/).
