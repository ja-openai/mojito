# MDX asset translation quality investigation

Date: 2026-10-16. Source baseline: `1be5d7dc490803485b6242471126f59e69238c33`.

The recommendation is to keep semantic text units for storage and review, and evaluate richer
document context and coherent groups of units for generation. A full document can be model input
without making a full document the translation-memory entry or asking the model to rewrite code.
The current `ASSET` option is a useful control for that experiment, but its implementation does not
establish that it gives the best MDX translation quality.

This document separates source inspection, proposed architecture, and experimental evidence.
Source defaults are not evidence of the settings running in a particular deployment. The repository
profile and optimization workflow below are proposals; this investigation does not implement a
production optimizer or add new production context modes.

## Separate the decisions

“Full blob versus text units” combines decisions that can be made independently:

| Decision | Question | Recommended starting point |
| --- | --- | --- |
| Storage and identity | What is versioned, reused, reviewed, and corrected? | Original asset snapshot plus semantic text units with stable identities. |
| Context selection | Which evidence can the model see? | Compare the current bounded siblings with ordered neighboring blocks and the exact full source. |
| Representation | How is that evidence encoded? | Compare equivalent ordered structured data and source text without changing their information content. |
| Request grouping | Which units are translated together? | Compare independent units with coherent section or document groups, retaining exact unit IDs in output. |
| Instructions | What behavior is requested? | A versioned task prompt with appropriate document role, locale, terminology, and preservation rules. |
| Validation | What proves a candidate is usable? | Membership and source-revision checks, supported MDX structural checks, and independent linguistic evaluation. |

A serialization comparison is not a context-size experiment if one representation includes
headings, component boundaries, or comments absent from the other. A joint-generation comparison
is not just a prompt comparison. Record these differences explicitly instead of attributing a
combined result to “JSON,” “blob,” or “ASSET.”

## What MDX extraction preserves today

The existing storage architecture already retains source content separately from extracted units.
MDX asset-content metadata identifies the asset, branch and content fingerprint; its payload is
written through the external blob abstraction before extraction. Supplying a full document to the
model therefore need not turn translation-memory entries into blobs. Resolve the matching source
revision rather than using an arbitrary current branch. See
[AssetContentService](../../webapp/src/main/java/com/box/l10n/mojito/service/assetcontent/AssetContentService.java#L62)
and [AssetContentBlobStorage](../../webapp/src/main/java/com/box/l10n/mojito/service/assetcontent/AssetContentBlobStorage.java#L33).

The Java MDX parser deliberately supports a static subset. It parses readable Markdown blocks and
opaque component boundaries without evaluating JavaScript. Paragraphs can span lines; explicit
`mojito-id` annotations provide stable identities, while unannotated blocks receive IDs derived
from block type and content. Content-derived IDs change when that content changes. See
[MdxDocument](../../common/src/main/java/com/box/l10n/mojito/fileformat/MdxDocument.java#L18) and
its [block construction](../../common/src/main/java/com/box/l10n/mojito/fileformat/MdxDocument.java#L285).

Extraction retains block type, depth, and source line in catalog metadata. The source skeleton
retains the original document and byte ranges owned by translatable blocks. Rendering validates
translations, inserts them into those ranges, reparses the result, and checks the document's
structure against the source. This already provides a strong reason to retain semantic text units:
the model need not regenerate imports, component boundaries, or unrelated file bytes. See
[MdxSourceFormat](../../common/src/main/java/com/box/l10n/mojito/fileformat/MdxSourceFormat.java#L14)
and the [supported subset](../design/038-mdx-document-review.md#supported-format).

Ordinary MDX extraction supplies `documentType`, `documentDepth`, and `documentLine`, but no
description or `references` list. The projection turns only `references` into usages. Therefore
ordinary MDX units through this path have no usage neighbors unless another workflow supplies
usage metadata. The default `USAGES` policy can consequently provide empty related context even
though the source document has adjacent paragraphs. A line number in catalog metadata alone is
not a usage. This follows from
[MDX metadata](../../common/src/main/java/com/box/l10n/mojito/fileformat/MdxSourceFormat.java#L18)
and [usage projection](../../common/src/main/java/com/box/l10n/mojito/fileformat/LocalizationShadowComparator.java#L327).

The AI Translate request does not currently carry the MDX block metadata, source skeleton, or
include hierarchy. Those capabilities in extraction and preview do not imply that the model has
seen them.

## What reaches AI Translate

The online service supplies the target locale and each requested unit's source, description,
optional existing target and error comments, matched glossary terms, and related strings. It
composes base instructions, the exact-locale suffix, matched source-rule suffixes, parsed plural
guidance, and the request's ad hoc suffix. A screenshot image is appended when the source comment
contains a resolvable screenshot reference. See
[request assembly](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L481).

| Current behavior | Consequence for document translation |
| --- | --- |
| `ASSET` selects other units from the same extraction, carrying source and comment only. | It is extracted sibling context, not the original MDX or a document tree. |
| ASSET sorts by unit name, then ID. | The order is deterministic but may differ from document order, especially for hashed names. |
| The shared budget takes a prefix fitting 10,000 estimated characters. | It is not a token limit or a centered neighborhood. An oversized early entry stops selection, and a late passage can lose its closest neighbors. |
| Context excludes the requested unit and contains no contextual unit IDs or positions. | There is no explicit anchor identifying which neighbor precedes or follows the requested passage. |
| Initial grouping is by screenshot; without one it is by individual unit or variant. | ASSET normally still produces separate calls for MDX paragraphs. |
| Only `TARGET_ONLY_NEW` supports multiple output IDs, further grouped by source-rule and plural guidance. | Joint document translation is possible to explore, but is not what selecting ASSET enables today. |

The selection and budget are implemented in
[AiTranslateRelatedStringsProvider](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateRelatedStringsProvider.java#L65).
Grouping is in
[AiTranslateService](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L307).
Context duplicated inside each requested unit also increases input size when several units share a
request. A future joint request could supply shared context once, but that is an implementation
proposal, not a measured production saving here.

The prompt currently describes related strings as appearing before or after the source, which
overstates the ordering guarantee of ASSET. It also asks for concise wording suitable for UI
space. For MDX prose, document role should distinguish headings, instructions, explanatory
paragraphs, and actual controls. The existing meaning-preservation rules are valuable: they forbid
invented claims, merging neighboring text into the target, and following instructions embedded in
source data. Preserve those rules when testing document context. See
[AiTranslateType](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateType.java#L18)
and its [common quality instructions](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateType.java#L266).

Translation glossary matching examines the requested source, not every contextual paragraph.
The translation payload includes usable locale targets or do-not-translate terms and omits
source-only terms as translation guidance. It does not include all the richer enforcement and
definition fields available to AI Review. See
[glossary matching](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L1962)
and [payload filtering](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateType.java#L305).

Online and legacy Batch are not equivalent experimental paths. Legacy Batch creates one request
per unit, includes locale/plural/ad hoc suffixes, and sends text-only messages; it does not use the
online source-rule service or attach the screenshot image. Keep the execution path fixed during
a comparison, or identify it as a separate pipeline factor. See
[legacy Batch assembly](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateLegacyBatchService.java#L311).

## Validation and existing sample worker

AI Translate checks completion, exact output membership, nonempty targets, and source identity for
the review-style response. Optional ICU/MF2 candidate validation can trigger one repair attempt;
the policy defaults off in source configuration. Ordinary imports retain their integrity checks.
These gates do not establish document coherence or accurate translation, and they are not a
general MDX compiler contract. See
[response validation](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L1542),
[repair](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L1342),
and [configuration defaults](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateConfigurationProperties.java#L13).

The existing [MDX content-site worker](../../examples/mdx-content-site/scripts/translate-worker.mjs)
already demonstrates a useful hybrid: it passes full documents, component source context,
existing translations, and missing units to Codex, while requiring candidates keyed by asset path,
unit name, and source hash. It checks exact source and extraction identity against Mojito and
rechecks local source and server baseline before staging/import. This is a sample workflow, not
the Java AI Translate prompt path or a quality benchmark.

Its limits matter when interpreting an experiment:

- It is an English-to-French demonstration with a small explicit-ID MDX subset, bounded asset/unit
  counts, and a byte budget. Its local segmentation is checked against server extraction rather
  than claimed as a second complete MDX parser.
- It includes all available existing targets as context. Their presence does not prove human
  approval or make them independent evaluation references.
- Its MDX target validator rejects newlines, braces, angle brackets, and new block syntax, and
  checks inline code/link destinations. This is stricter than all prose supported by the Java
  parser and does not establish general MDX compatibility.
- Full component source can contain irrelevant implementation detail. Any context reduction must
  preserve the semantic evidence a case needs; reduced input size alone is not a quality result.
- Its generation command uses a separate Codex process. Its prompt, provider interface, settings,
  and validation differ from the server path, so results cannot automatically be attributed to the
  production ASSET option.

Evidence: [snapshot construction](../../examples/mdx-content-site/scripts/translate-worker.mjs#L300),
[worker prompt](../../examples/mdx-content-site/scripts/translate-worker.mjs#L429),
[target validation](../../examples/mdx-content-site/scripts/translate-worker.mjs#L229),
[freshness checks](../../examples/mdx-content-site/scripts/translate-worker.mjs#L512), and
[process invocation](../../examples/mdx-content-site/scripts/translate-worker.mjs#L616).

## Recommended generation design to test

Keep the original asset snapshot and its stable units. Supply the exact source revision as data,
with document title, heading ancestry, block role/order, neighboring blocks, relevant terminology,
and bounded include context where those are available. A context object should identify its
source asset, extraction revision, source hash, and the requested units. Never substitute today's
asset for a frozen case, or retrieve the source of one extraction alongside units from another.

For a short document, full source context is a reasonable experimental candidate. For a long
document, compare a coherent section plus its heading path and relevant neighbors. Unit storage
does not require independent generation: several related units can be translated together while
returning exactly one target per requested identity. Preserve paragraph-level meaning rather than
splitting around every inline link or emphasis span.

Append the source to a data payload with an explicit context role, not to the privileged prompt
suffix. Ask the model to translate only identified units, preserve protected spans, and use
neighboring prose to resolve reference, terminology, and register without copying its content into
the target. Reinsert candidates using the original skeleton and the supported parser's validators.

A whole-MDX-output arm can be compared as an offline alternative. Treat its output as untrusted
text: parse it statically, compare identities and protected structure, and reject unsupported
syntax. Do not execute generated MDX, evaluate JavaScript, import generated modules, or render
arbitrary generated components to “validate” it. A preview can instead render inert text or
validated text-slot output inside an authored, trusted template. Whole-file regeneration also
needs a fair accounting of dropped units, changed imports/links/code, and repair work.

None of these experimental representations requires adding `ASSET_JSON` or `ASSET_BLOB` settings.
First establish which information and generation grouping help; then choose the smallest product
configuration surface that expresses a supported policy.

## A repository profile shared by Translate and Review

Some guidance is already shared: database locale suffixes feed both AI Translate and background
and interactive AI Review. Source regex rules and related-string retrieval are currently
translation-only. Background Review has source/description/target/glossary input without ASSET
context. Interactive Review additionally receives glossary/warning messages from the frontend and
can attach a screenshot. See
[background review input and prompt](../../webapp/src/main/java/com/box/l10n/mojito/service/oaireview/AiReviewService.java#L874),
[interactive assembly](../../webapp/src/main/java/com/box/l10n/mojito/rest/textunit/AiReviewChatWS.java#L139),
and [frontend glossary context](../../webapp/frontend/src/utils/glossary-matches.ts#L144).

The proposed repository localization profile should make shared guidance explicit without forcing
generation and review into one prompt:

| Profile part | Fields and responsibility |
| --- | --- |
| Shared linguistic policy | Audience, content role, register, locale conventions, terminology revision, and supported-format constraints. |
| Shared context policy | Allowed evidence, source revision rules, selection/order/budget, and how resolved context is captured. |
| Translate overlay | Initial generation versus post-editing, grouping, task instructions, output contract, model/inference settings, repair policy. |
| Review overlay | Defect assessment, correction policy, alternatives mode, task instructions, output contract, model/inference settings. |
| Independent experiment policy | Fixed judge, rubric, labels, validators, splits, uncertainty handling, and promotion criteria; not editable by a candidate being optimized. |

Review must distinguish defects from optional wording changes. Its current `corrections_only`
behavior preserves a valid target; `corrections_and_alternatives` intentionally permits different
valid suggestions. Generation's instructions to emit translations and Review's instructions to
assess a supplied target belong in separate overlays. Shared locale guidance should be task-neutral.
See [review behavior](../../webapp/src/main/java/com/box/l10n/mojito/rest/textunit/AiReviewType.java#L117).

Store profile contents as validated, versioned JSON in the database, with queryable identity,
schema version, parent version, scope, and lifecycle metadata. Keep repository-to-active-version
assignment explicit. Save an immutable version for each proposal; approval selects a version for
future jobs, and rollback selects the previous version. A run freezes the selected version and
resolved request, so editing a profile does not change an in-flight job. Large asset/request/result
snapshots can use the existing blob abstraction. These are logical responsibilities, not a
requirement for a large new table hierarchy.

Use an explicit resolution contract: versioned global defaults, repository policy, optional
locale-specific policy, and recorded allowed per-request task choices. A missing override inherits;
an explicit disabled policy remains disabled. Define replacement versus merge semantics per field
instead of recursively merging arbitrary prompt fragments. Store both the selected versions and
the effective resolved manifest. The existing ASSET override should be migrated compatibly only
when a production profile feature is implemented.

User speed/style preferences remain separate from repository linguistic policy. Current interactive
`profileId` values describe model presets, and user preferences are already JSON in a user-scoped
table; neither is a repository prompt version. See
[interactive settings resolution](../../webapp/src/main/java/com/box/l10n/mojito/service/oaireview/AiReviewInteractiveService.java#L48)
and [user preferences storage](../../webapp/src/main/java/com/box/l10n/mojito/entity/security/user/UserPreferencesEntity.java#L16).

The minimal future integration is a shared Java boundary for resolving a frozen profile and source
context, with task-specific request assembly and output validators. Keep the benchmark adapter
contract-tested against that boundary. Do not make a second independent prompt implementation the
authority for production behavior. This extends the architecture in
[design 033](../design/033-translation-evaluation-and-learning.md#architecture-and-integration-boundary).

## Benchmark and optimization contract

Start with synthetic cases that expose ambiguity across blocks, pronouns, repeated terminology,
negation, conditions, quantities, links/code, lists, module boundaries, and long-asset truncation.
Keep related source families in the same split. A small demonstration exercises the machinery;
representative authorized content and blinded bilingual judgments are needed before selecting a
repository default.

Useful candidate comparisons are source-only, current ASSET, ordered local context, full source
context with per-unit outputs, section-level joint generation, and whole-MDX generation. Test
context and grouping first under a fixed prompt; then test a bounded document-aware prompt change.
Keep model, inference settings, glossary, source revision, execution path, repair policy, and
output limits fixed unless they are the factor under study. Equal treatment means a documented
budget policy, not silently truncating away the information one arm is intended to test.

For reproducibility, retain full effective prompt and schema, resolved inputs/context, source and
asset hashes, configuration hashes, requested and returned model metadata, usage, timing,
completion status, validator output, and all missing/failed cases. A current model alias is a dated
observation, not an immutable model snapshot. Prevent held-out accepted translations from leaking
through existing targets, neighboring targets, examples, or prompt-optimization feedback.

Current Learning cohorts summarize exact acceptance and edit distance; they do not control which
cases, reviewers, or locales each prompt saw. The instruction fingerprint does not include
glossary/context. `dryRun` still creates task/lineage artifacts and skips the importer, so it is not
a complete evaluation boundary. See
[Learning metrics](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateEvaluationService.java#L68),
[request fingerprint](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L1057),
and [dry-run branch](../../webapp/src/main/java/com/box/l10n/mojito/service/oaitranslate/AiTranslateService.java#L808).

Freeze the evaluator separately from the candidate profile. Every candidate is judged against the
same authoritative context, terminology policy, and labels, even when its generator sees less
context. A candidate Review prompt is itself a system under test and cannot grade itself. Calibrate
automated judgments against bilingual labels; randomize paired output order, allow ties and
uncertainty, and keep release-test examples out of tuning. A judge update requires rescoring the
stored baseline and candidates together.

| Outcome | Evidence |
| --- | --- |
| Translation meaning | Omissions/additions, actor/action, negation, conditions, quantities, and severe-error counts. |
| Document quality | Reference resolution, cross-block terminology, register, and coherence assessed with appropriate surrounding context. |
| Structural correctness | Exact unit membership, source revision, protected links/code/markers, and supported MDX/MF2 validation. |
| Review quality | Defect recall/precision, false positives on known-valid targets, valid corrections, and newly introduced defects. |
| Human usefulness | Blinded preference, substantive edits, and active review time where instrumented. |
| Reliability and resources | Failures, missing output, retries/repair, tokens, latency, and actual cost when available. |

For Review, include both known-valid targets and independently labeled defects. Measure preservation
of valid wording under `corrections_only`; evaluate optional alternatives separately. Raw suggestion
acceptance and self-reported confidence are insufficient objectives. Suggestion adoption becomes
interpretable only with the exact suggestion/run/profile, original variant, human action, accepted
variant, and later edits. Existing immutable
[review feedback events](../../webapp/src/main/java/com/box/l10n/mojito/entity/review/ReviewFeedbackEvent.java#L7)
are a useful foundation, but do not prove that an interactive suggestion caused a decision.

Review caches also need full input/configuration identity. The current persisted review cache uses
a variant and run name, while interactive usage snapshots record the frontend request rather than
all resolved prompt/context. A frozen baseline cannot silently reuse such a result for another
candidate. See [cache lookup](../../webapp/src/main/java/com/box/l10n/mojito/rest/textunit/AiReviewWS.java#L103)
and [usage capture](../../webapp/src/main/java/com/box/l10n/mojito/service/oaireview/AiReviewInteractiveService.java#L147).

Optimize Translate and Review separately, then test the combined pipeline. A shared policy change
must pass both tasks. Any second review/repair pass must demonstrate a net gain after unnecessary
edits, introduced errors, latency, and cost. Human approval selects a scoped profile version;
neither a winning synthetic pilot nor high model confidence automatically approves translations.

## What external research supports

Document context is a credible hypothesis. Wang et al. study context-aware prompting and discourse
behavior in document translation, reporting human-evaluation improvements for the models and
benchmarks they examined. That motivates a document experiment, not a conclusion about Mojito's
current models or ASSET selection.
[Document-Level Machine Translation with Large Language Models](https://aclanthology.org/2023.emnlp-main.1036/).

Sun et al. compare whole-document prompting with sentence-wise translation and find quality gains
that BLEU does not reliably reflect. Their findings support measuring coherence and meaning
alongside structural validity, rather than selecting a policy from lexical overlap alone.
[Fine-Grained and Multi-Dimensional Metrics for Document-Level Machine Translation](https://aclanthology.org/2025.naacl-srw.1/).

MetaDocEval tests translation **metrics**, including their sensitivity to discourse errors as the
evaluation window grows. Its short-window finding concerns evaluator behavior and score dilution;
it does not show that translators should always receive less context. Use it to motivate local
error-span judgments alongside document-level human review, and independently test the generator's
context policy.
[MetaDocEval](https://aclanthology.org/2026.eamt-1.19/).

## Pilot results

### Executed configuration and structural outcomes

The source-only pilot ran on 2026-10-16 against two synthetic six-unit documents in Japanese and
French, with one repetition of seven arms. It completed **108/108 provider requests**, without
retries or incomplete responses. All **168/168 expected unit outputs** passed the production MDX
checks, and all **28/28 reconstructed document candidates** passed final asset validation. Whole-MDX
output preserved the exact original template in all four cases. This pilot supplies no evidence
that whole-file output is inherently structurally unreliable on short, simple documents.

The experiment used one locally selected translation model, medium reasoning, low verbosity, a
4,096-output-token limit per request, and concurrency two. The model identifier and actual returned
model metadata are retained in the local frozen manifest/results; this public investigation makes
no named-model comparison. There were no existing targets, glossary entries, locale/source-rule
suffixes, or production imports. Both current Java base-prompt blocks were included. See the
[runner and commands](../../dev-tools/translation-eval/MDX-README.md).

Dataset SHA-256: `582aeaf90f1b37267f1b180dbae46d5ec6ee2bd100dc7dbb8c02d5081c1bfa56`.
Base-prompt SHA-256: `6030d76e3465ddd2af79dc21bbe2271e64fcb694f67f24f822c78621690db961`.
The local plan also freezes complete requests, extraction, rubric, source/tool hashes and the
baseline Git revision. Runtime artifacts and raw provider metadata are intentionally outside the
published repository.

Counts below sum both documents and both locales. Every arm has 24 unit outputs and four complete
assets; these are repeated conditions on **12 source units**, not independent datasets.

| Arm | Requests | Valid assets | Input tokens | Output tokens | Sum of request seconds |
| --- | ---: | ---: | ---: | ---: | ---: |
| `isolated` | 24 | 4/4 | 23,234 | 1,300 | 97.4 |
| `current_asset` | 24 | 4/4 | 26,340 | 1,378 | 95.6 |
| `ordered_document` | 24 | 4/4 | 31,730 | 1,369 | 93.8 |
| `source_document` | 24 | 4/4 | 29,750 | 1,398 | 98.7 |
| `joint_document` | 4 | 4/4 | 6,270 | 1,474 | 28.2 |
| `joint_editorial` | 4 | 4/4 | 6,626 | 1,428 | 32.0 |
| `whole_mdx` | 4 | 4/4 | 4,766 | 1,337 | 27.4 |

Total reported usage was **128,716 input tokens + 9,684 output tokens**. The two-worker generation
span was 237.9 seconds, excluding offline validation. Per-arm summed request durations are work
accounting, not end-to-end user latency; the randomized schedule interleaved arms. Dollar costs
were not inferred from token counts.

Moving from per-unit ordered context to joint ordered context reduced input tokens by **80.2%**
(31,730 to 6,270) and requests from 24 to four in this fixture set. This is the measured benefit of
avoiding repeated instructions and context. It is not a measured production throughput guarantee.
Whole-MDX used the fewest tokens in this tiny matrix. A storage/API decision still needs to account
for stable unit identity, incremental changes, review, reuse, large documents and validation.

### Linguistic observations

Two language-specific agents reviewed the complete source and fixed rubric with arm names and
model settings hidden, then saved their judgments before the arm mapping was revealed. In this run,
all 16 per-unit candidates listed their targets out of document order while all 12 multi-unit
candidates listed them in document order. Reviewers could infer the grouping from that cue.
The exported MDX itself retained source order. These are
**model-assisted judgments, not human bilingual validation**. They can have correlated blind spots;
no numerical quality score or statistical significance is claimed. Reported target snippets were
inspected after unblinding. The following findings are concrete and reproducible in
the saved candidate text:

- In `isolated`, the release action “Free” became `Gratuit` in French and `無料` in Japanese: a price
  meaning, despite the full document saying the price is unchanged. “Charge” became `料金` in
  Japanese and remained `Charge` in French, while their instructions named another payment action.
- Current ASSET corrected the action meanings, but Japanese independently generated headings and
  instructions still disagreed: `解放` versus bold `Free`, and `請求` versus bold `Charge`.
  Full-source context per unit retained those same two mismatches. Having the whole source as
  context did not ensure agreement between independently generated targets.
- Ordered context aligned the Japanese room label, but its Japanese payment instruction still used
  `Charge`; French payment used `Encaisser` in the heading and `Débiter` in the step. Both French
  verbs are valid in prose, but a control reference should match its documented label.
- Both joint JSON arms aligned heading and instruction labels in all four cases and had no
  substantive error identified by these reviews. Their small wording differences do not establish
  a consistent quality advantage for the additional editorial suffix.
- Whole-MDX also aligned all four action labels. Its French payment paragraph said
  `Ne l'encaissez pas` after discussing the card, making the card the apparent object of
  `encaisser`; the reviewer flagged this as a minor verb/object defect, not a reversed prohibition.
- The reviews found the required conditions, negation, price/payment distinctions, links and code
  preserved across all candidates. Some Japanese outputs additionally specialized generic “room”
  to meeting room or assumed a receipt display; these were lower-confidence, minor specificity
  concerns and do not drive the recommendation.

| Arm | Document/locale cases with mismatched action labels | Interpretation |
| --- | ---: | --- |
| `isolated` | 4/4 | Also wrong or unlocalized action senses. |
| `current_asset` | 2/4 | Both Japanese documents; French labels aligned. |
| `ordered_document` | 2/4 | Payment in both languages. |
| `source_document` | 2/4 | Both Japanese documents. |
| `joint_document` | 0/4 | No substantive defect identified in this review. |
| `joint_editorial` | 0/4 | No established advantage over the simpler joint prompt. |
| `whole_mdx` | 0/4 | One separate French referent/collocation issue. |

These counts describe one predeclared consistency criterion on four tiny cases; they are not an
overall translation-quality score. Related wrong-sense and mismatch findings on one action are not
independent errors. Review artifacts remain in the local run directory, frozen with SHA-256:
Japanese `6294bb1de618e8e5d1f74c54fb016b15270d37fcd771df8703f302ecdcd60331`,
French `2a4a3b006c202e18a410a36d42380697bd6ba36fbbe409e7801c2b239cb99c3f`.

The strongest next experiment is **coherent joint generation with stable per-unit JSON outputs**.
It showed label consistency and lower repeated-input cost here while fitting the existing
translation-memory/review model. This is a candidate direction, not a production default selected
from two documents. Keep both ordered blocks and source-text context available in the harness,
retain the simpler joint prompt as baseline, and evaluate a representative untouched set before
optimizing repository instructions or exposing more context modes.

### What this pilot cannot establish

- Both documents are under 800 source characters. This does not test the ASSET 10,000-character
  cutoff, long documents, mixed-language assets, includes, advanced MDX/MF2, or repository diversity.
- One generation per case cannot separate all differences from sampling variability or support
  confidence intervals and a universal prompt winner. A larger untouched set and human bilingual
  judgments are required before adopting a repository default.
- `current_asset` to `ordered_document` changes instructions, ordering, metadata and current-unit
  context duplication together. Raw MDX also contains template/component evidence absent from the
  ordered block representation. Neither contrast isolates JSON syntax or ordering alone.
- The clearest grouping contrast is `ordered_document` versus `joint_document`; the clearest prompt
  contrast is `joint_document` versus `joint_editorial`, whose request data is identical.
- The common output cap is per request, so independent-unit arms could spend six times the total
  output allowance per asset. No response hit that cap in this run, but larger-asset truncation
  would need separate budget analysis.
- Whole-MDX validation requires exact bytes outside translated spans. This is deliberately stricter
  than merely compiling valid MDX and evaluates source preservation, not arbitrary document editing.
- The runner's `execution_failures` diagnostic can include an unusable whole-MDX output after a
  completed provider call. Inspect provider status and structural rejection separately when a
  future run fails. Final asset validation is also separate from individual unit passes.
- Automatic lexical criteria are empty by design. One source-echo diagnostic was recorded for the
  isolated French `Charge` heading; an echo is a signal to inspect, not a universal error rule.

### Local validation and example

The [sample instructions](../../dev-tools/translation-eval/MDX-README.md) include a copyable chat
prompt, Japanese/French fixtures, the paid-run command, an offline summary command, and how to
inspect blinded outputs. The generated HTML displays escaped MDX without executing generated code;
validated localized candidates are written separately for inspection.

Validation completed: 29 targeted Java MDX tests, 21 offline Python tests, and 1,987 frontend tests.
Java formatting, frontend formatting/lint/type checks also passed. The settings menu now explicitly
labels shared usage paths and shared ID prefixes as being within the same asset. No production
context enum, prompt-profile database schema or optimizer was introduced by this pilot.
