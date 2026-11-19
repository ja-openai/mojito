# Translation strategy decision matrix and comparison

Date: 2026-11-05. Decision aid and experiment record, not a deployment decision.
Translation quality is the primary criterion. Measure performance and cost for
strategies that complete the same work, and report their tradeoffs without treating
the cheapest response as the best translation.

This complements the [contextual translation design](../design/041-contextual-ai-translation.md),
[audited context pilot](2026-11-05-translation-context-pilot.md), and
[retrieval/freshness investigation](2026-11-05-semantic-translation-retrieval.md).
The matrix includes alternatives to changing generation, particularly retaining
unit-oriented generation and adding a complete-scope review checkpoint.

## The choices are partly independent

A translation unit can remain the storage and write identity under every approach.
Choose these dimensions separately:

- **Evidence:** selected source, local context, complete coherent source/target
  scope, usage/change facts, screenshots, or approved reference examples.
- **Output grouping:** one selected unit, a coherent group, structural chunks, or
  a complete document. Reading broadly does not authorize broader writes.
- **Representation and transport:** aligned records or anchored prose, supplied
  inline or as a direct file input. Uploading is not itself a context strategy.
- **Selection:** deterministic scope selection or retrieval. Retrieved passages
  do not establish complete document coverage.
- **Refinement:** generation alone, a subsequent review/correction stage, or
  multiple candidates and ranking. Model and reasoning settings are another axis.

The thirteen rows below are useful configurations or extensions, not thirteen mutually
exclusive systems. A resource file is a storage boundary: a screen or workflow
can span files, and one file can contain unrelated features. Virtual assets need
the same explicit scope and optional occurrence/order information without Git.

## Decision matrix

| ID and approach | Quality opportunity and useful cases | Quality risks and limits | Scaling, latency and cost considerations |
| --- | --- | --- | --- |
| **S0 — Terms translated individually** | Builds terminology candidates for concepts with an explicit domain, definition and part of speech. Useful as an input to later translation. | A term without its sense can be untranslatable reliably. A glossary entry does not determine agreement, inflection or the meaning of a complete sentence; concatenating translated terms is not sentence translation. | Small inputs, reusable approved entries and easy caching. Approval and sense selection still require work. This study measures ambiguous labels within S1; it does not evaluate a complete terminology approval workflow. |
| **S1 — Isolated unit** | Simple, self-contained messages; establishes a low-context control. Preserves narrow edits and easy retries. | Ambiguous actions, references, role changes and cross-unit terminology can be unknowable. A fluent target can still have the wrong sense. | Small requests and independent scheduling; many calls repeat instructions. Low context cost does not establish acceptable quality. |
| **S2 — Unit plus local context** | Useful when nearby text, a call site, description or screenshot supplies the missing meaning. Retains independent outputs. | A fixed neighborhood can omit a distant referent; filename/ID adjacency may be false. Actual scope and occurrence evidence matter. | Bounded requests; context repeats across units. Measure neighborhood selection and omitted dependencies. |
| **S3 — Unit plus full coherent context** | Each unit receives the complete bilingual document/product scope and relevant facts while keeping the existing output granularity. | Independent calls can make inconsistent choices despite identical evidence. Whole-scope context can contain distractions or stale targets. | Repeats the scope for each unit; total work can grow sharply. Useful quality baseline for separating context from joint output. |
| **S4 — Grouped units without surrounding context** | Tests whether selected units disambiguate one another; can reduce repeated request overhead. | Grouping does not supply an absent referent or action semantics. A coincidental batch is not a coherent document. | Fewer calls but larger outputs and retry scope. Validate exact selected IDs and incomplete responses. |
| **S5 — Coherent group plus full inline snapshot** | Allows shared terminology, reference resolution and joint decisions across selected units with complete available evidence. Strong candidate baseline for scopes that fit. | Long input/output can cause omissions or missed constraints; target context needs explicit alignment/status. Joint generation is not automatically superior. | Amortizes context across outputs, with higher per-request demand. Split outputs when needed while retaining a frozen evidence snapshot. |
| **S6 — Direct attached file** | Supplies the same coherent snapshot through a supported file input; may suit an existing document export or anchored representation. Can serve generation or review. | Parsing, layout or anchor loss can change what the model sees. A file acknowledgment is not proof of semantic completeness. No quality benefit follows merely from upload. | File content still consumes model context. Include upload/preparation and generation in end-to-end timing; compare identical facts against inline input. |
| **S7 — Hosted vector search / File Search** | Finds relevant passages from a corpus too large to supply completely. Application-controlled search and model-driven File Search are distinct variants. | Search may omit essential evidence, return wrong-sense or stale passages, or never be invoked. Raw hits are not current approved bilingual records. It cannot certify full-scope review. | Adds indexing/readiness and search work; may reduce supplied text. Measure actual hits, failures, storage/tool use and cold versus reused indexes. |
| **S8 — Deterministic structural chunks** | Sections, chapters or product components retain known boundaries and exact neighboring/dependency evidence. Useful for output-heavy initial translation and large scopes. | Boundaries can split agreement, references or terminology decisions. Summaries can omit exceptions; serial chunks can propagate an early mistake. | Bounded requests and possible parallelism; overlap repeats input. Compare full context where feasible and reconcile cross-chunk decisions. |
| **S9 — Unit generation plus checkpointed full-scope review** | Preserves incremental generation and adds a bilingual document/product review once a meaningful revision is ready. Can detect cross-unit defects that unit generation missed. | Reviewer omissions, false corrections and anchoring on plausible drafts remain possible. Missing usage facts remain missing. Review completion is not proof of correctness or publication readiness. | Adds a review stage but can amortize full context across many generated units. Reviewing after every arriving unit defeats this benefit; coalesce by scope and locale. |
| **S10 — Contextual generation plus full-scope review** | Tests whether a critic adds value after strong evidence-aware generation, including difficult updates and long dependencies. | Correlated mistakes, unnecessary rewrites and damaged correct targets. A second call must earn its place through measured net quality. | Pays for both stages; compare with equally informed direct regeneration. Include retries and correction work, not just reviewer call time. |
| **S11 — Supplemental retrieved examples** | Adds approved examples from outside the current scope while preserving its exact context. Can help terminology and recurring domain distinctions. | Wrong-sense contamination, stale approval/source alignment and held-out-answer leakage. Similarity and approval are not linguistic truth. | Extra search/context work. Compare lexical and semantic candidates from the same eligible corpus and reference budget; deduplicate examples already present. |
| **S12 — Multiple candidates plus ranking** | Offers alternative phrasings or interpretations when one sample is unreliable; can be combined with contextual generation. | Candidates may share the same missing facts; a judge can prefer fluent errors or style changes. More samples do not establish independent evidence. | Multiplies generation plus ranking work. Measure the selected result, selection failures and all attempts; oracle best-of-set quality is only a diagnostic upper bound. |

## Full-scope review is a separate candidate architecture

For S9, retain the existing generator as an explicitly recorded baseline, collect
its outputs, and review the current source/target scope together. Do not describe
that baseline as universally isolated: current Mojito paths already differ in
grouping and context. S10 gives the generator the same stronger evidence before
the corresponding review.

Bind a review checkpoint to scope, locale, complete source membership/revision,
target variants, usages/context and policy versions. Source completeness, missing
targets, review coverage, unresolved findings and publication eligibility are
separate states. A producer-declared completed revision is stronger evidence than
queue silence or a timestamp. Context-only changes, moves/deletions and human edits
can invalidate an earlier checkpoint even when selected source text is unchanged.

Trigger/coalesce reviews at completed generation batches, complete source updates,
explicit requests and relevant target/policy changes. Bound waiting per scope;
an urgent partial review must label its missing coverage. Fence late jobs and
compare expected source/target state when applying any correction. If translations
can export before review, this is a subsequent correction workflow, not a
pre-publication gate. Verify actual export policy before promising that guarantee.

Keep findings and writes distinct. A finding identifies units, evidence, severity
and uncertainty; a proposed correction follows the existing authorization and
guarded-write policy. Preserve valid alternatives and “no change.” Track missed
defects, incorrect findings, accepted/rejected corrections and harm to previously
correct targets. Recording a disposition for every unit helps detect mechanical
omissions but cannot prove the model noticed every linguistic defect.

## Direct files, search and pricing boundaries

The official [file-input guide](https://developers.openai.com/api/docs/guides/file-inputs)
describes processing supplied file content as model input. Direct files are not a
way to bypass the context budget. Preserve source/target alignment, stable anchors
and coverage under the chosen format; compare the same facts inline and attached
before attributing a difference to transport.

Hosted [File Search](https://developers.openai.com/api/docs/guides/tools-file-search)
retrieves selected results from configured vector stores. Request search-result
inclusion when auditing the model-driven path; final citations alone are not a
complete retrieval record. The [retrieval guide](https://developers.openai.com/api/docs/guides/retrieval)
describes indexing and search, including asynchronous ingestion and eventual
consistency after deletion. Keep snapshot readiness, index lag and translation
quality separate. The linked freshness investigation compares isolated snapshots,
verified reuse, source-only hydration and baseline-plus-recent-change designs.

Use the official [API pricing page](https://developers.openai.com/api/docs/pricing)
and an explicitly recorded applicable rate/configuration for estimates. Record
input, cached-input and output usage, search/tool charges where applicable, index
storage duration and any separately billed work. Missing rates mean **cost
unavailable**, not zero. Label rate-card estimates separately from invoiced charges;
do not infer a public price for an unidentified evaluation configuration.

Report cold preparation and warm reuse separately. Amortize shared uploads/indexes
over a declared number of completed scopes, and include failures and retries.
Measure actual completed-scope latency rather than adding parallel request times
or comparing one isolated target against an entire document's work.
Observed model-cache usage is another condition: unchanged input does not by
itself establish a cache hit. Record provider-reported cached usage and scheduling;
see the official [prompt-caching guide](https://developers.openai.com/api/docs/guides/prompt-caching).
For review arms, include the saved parent's generation cost and latency alongside
review/correction work, even when the experiment reuses that parent across arms.

## Controlled comparison and quality-first decision rule

Use identical frozen source/target cases, selected output membership, glossary,
locale policy and available usage facts. Keep historical targets that legitimately
existed at the snapshot; exclude held-out final answers and later reviewer feedback.
Record supplied evidence per arm so intentionally less-informed controls are not
mistaken for equivalent-context comparisons. Curated facts and actual extractor
output are separate conditions.

The core workflow comparison is current generation alone, those same saved
candidates plus full-scope review, contextual generation alone, and those same
contextual candidates plus review. Add direct enriched regeneration as a control
for the review stage. Changing to joint output is a separate grouping factor.
Use matched input facts for inline/file transport, matched eligible corpora for
lexical/semantic retrieval, and actual retrieved results rather than manually
selected examples masquerading as retrieval.

Freeze the manifest before execution: cases, arms, models/settings, request
budgets, repetitions, validators, failure handling and scoring rules. Record which
matrix rows actually ran; mark unsupported or unexecuted rows explicitly. Use
randomized scheduling and fixed concurrency for comparable timing, then repeat
finalists. Do not silently replace a failed arm with another strategy.

Primary release evidence is blinded bilingual judgment of meaning, omissions,
additions, terminology, grammar, register and scope consistency, with severity,
valid alternatives and per-locale regressions. Structural checks and narrow
synthetic probes support diagnosis; they are not a production quality score.
Keep model judging separately labeled and calibrate it against humans. Include
already-correct controls and unreviewed/random examples as well as known defects.

Exercise initial translation, targeted updates, role/context-only changes,
virtual assets, misleading similar references and natural long input/output.
Use deterministic state-machine tests for concurrent edits and event order;
stochastic wording need not be identical. Split held-out cases by source family
and time. Repeated outputs from the same strings are correlated observations.

Choose quality requirements before examining held-out results. Reject unacceptable
meaning/omission or stale-write regressions; among strategies with adequate quality
evidence, compare end-to-end latency and total cost. If evidence is inconclusive,
report the uncertainty and the next discriminating experiment rather than declare
a winner from equal probe scores.

## Public benchmark and separate private evaluations

Committed fixtures must be invented, organization-neutral cases. Public results
must not include confidential source/target text, reviewer comments, provider
identifiers, credentials or raw request/response metadata. Use neutral model
aliases in tracked reports and state the resulting reproducibility limits.

Run any actual private translation evaluation separately from the public
repository, using explicitly configured external case and output locations.
Ignoring a directory inside the repository is not the boundary for that work.
Keep private inputs, candidates, provenance/source hashes and raw provider
artifacts outside the repository. Only explicitly approved, sanitized aggregate
findings may enter public documentation; renaming internal examples is not
sanitization. A public synthetic benchmark and a private evaluation are separate
datasets with separate evidence and denominators.

## Hard cases and missing information

The [visual and message challenge supplement](../../dev-tools/translation-eval/CHALLENGE-README.md)
uses paired synthetic screens with identical visible words but different roles,
plus credible emails and notifications. It distinguishes isolated text, flattened
visible text, screenshots, explicit usage facts and review of saved candidates.
The visual pairs test whether role evidence resolves ambiguity; a screenshot is
one way to supply that evidence. Equivalent structured role metadata can also
resolve it. The message cases cover payment versus battery charge, reservation
release versus a software release, direction versus remaining quantity, competing
cancellation actions, old quoted state and conditional deadlines.

This is an information ablation, not an equal-evidence contest between model
transports. A source string that fits two incompatible intended meanings cannot
be resolved reliably from that string alone. Record the missing evidence and
accept valid paraphrases; do not count guessing the authored intent as proof of
reliable translation. The current diagnostic requires an output and does not
measure a production abstention or clarification workflow.

## Existing evidence and pending measurements

The earlier [synthetic pilot](2026-11-05-translation-context-pilot.md) contains
127 calls and 291 correlated observations from nine units. Enriched review started
from grouped `joint_only` candidates, improved their narrow probes from 10/18 to
18/18, and changed 12 targets. It did not review the isolated arm or replay the
current production pipeline. The study has no independent bilingual judgments,
direct-file comparison, hosted retrieval experiment or full long-document output.
Its results motivate S9/S10 and context comparisons without selecting them.

The new comparison's results are pending. Populate this section only from audited
run artifacts; do not carry earlier pilot counts into a new run's denominator.

| Measurement | Required result record | Status |
| --- | --- | --- |
| Execution coverage | Matrix IDs/subvariants run, frozen manifest, cases/locales, repetitions, all attempts/failures and validation outcomes | Pending |
| Quality | Per-case final candidates, blinded judgments or clearly labeled provisional probes/model judgments, regressions and uncertainty | Pending |
| Review behavior | Parent candidate linkage, defects repaired/missed, false findings, unnecessary changes and damaged correct targets | Pending |
| Performance | Preparation/readiness, completed-scope latency, concurrency, retries, cold and reused resources | Pending |
| Usage and cost | Provider usage, applicable rate provenance, storage/tool work, shared-resource allocation and estimate limitations | Pending |
| Decision | Quality evidence first, remaining gaps, supported tradeoffs; no deployment change implied | Pending |
