# Translation evaluation through the Java implementation

November 23, 2026. A local synthetic comparison using the same Java generation
code as the online service. No translations were imported and no configuration
was activated or deployed.

The grouped asset path resolved the ambiguous action labels in the two MDX
fixtures and used fewer requests. It did not improve wording in the virtual-asset
case, where both modes already produced the same translations. A screenshot
corrected the status sense of **Open**, while the action case was already correct.
These are narrow
diagnostics, not a production quality estimate or a recommendation to change
defaults everywhere.

## What now runs in Java

`AiTranslateService` and the [evaluation runner](../../dev-tools/translation-eval/JAVA-README.md)
share `AiTranslateGeneration`: grouping, source/plural prompt buckets, document
request bounds, prompt/schema/image construction, response membership checks,
target fixes, configured format validation, and repair request construction.
Calls use Mojito's `OpenAIClient`. The fixture adapter invokes the production
context providers, and MDX fixtures use the production parser, extraction and
localized-output structural validation.

The runner freezes serialized requests, settings, fixture hashes, source revision,
and a compiled-code fingerprint before calling the provider. It keeps results
outside TM and can recompute summaries without calling a model. Offline tests
cover grouping, selected IDs, held-out targets, evaluator-only evidence isolation,
format validation, repairs, partial failure, interrupted calls, replay fidelity,
and budget accounting. The focused Java suite passed 138 tests.

This shares the online generation stages, not database extraction, scheduling,
lineage persistence, import, or the legacy provider Batch API workflow. Ordinary
fixture usage locations are authored adaptations of sections/positions; virtual
assets have no invented usages. Only MDX uses real parser-derived block locations.

## Method and accounting

One configured evaluation model, medium reasoning effort, low verbosity and default
service tier; one repetition per condition. The exact model/provider metadata is
retained with the external raw evidence, not in this public report. The production
format-validation default was retained (disabled); repair was disabled. MDX's
separate structural/protected-literal checks were run on reconstructed candidates.

The completed comparison made **36 calls and returned all 58 selected outputs**,
with no failed requests or missing usage in those plans: 53,761 reported input
tokens and 3,350 reported output tokens. Four earlier local transport failures
are retained separately, with no model response or usage. A separate Java socket
check returned `Operation not permitted`; the completed plans used the required
network permission.

Final review found that generic fixture paths initially included evaluator case
names such as `visual_open_status`, leaking the intended sense. Those paths are
now neutral, with a regression proving paired no-image requests are identical
across all four context modes. Eight non-MDX calls were rerun; their earlier
responses remain retained but are superseded and excluded from the table. All 28
MDX requests, hashes, selected scopes and fixture hashes compared exactly equal
after this fix, so those responses were retained without repeat calls. The source
patch for the initial build and the equality check are saved with the evidence.

Across the session there were **48 attempted calls, 44 responses and four attempts
with unknown usage**: the primary 36 responses below plus eight superseded
responses. None were silently retried or omitted from the retained evidence.

`NONE` disables related/document context but retains the production prompt and
the selected unit's supplied description, glossary and historical target. `ASSET`
changes both context and compatible-unit grouping. This comparison cannot isolate
context quality from joint generation or prompt amortization.

| Scope and condition | Calls | Selected outputs | Reported input tokens | Reported output tokens |
| --- | ---: | ---: | ---: | ---: |
| Two MDX documents, French + Japanese, NONE | 24 | 24 | 32,786 | 1,568 |
| Same MDX scope, ASSET | 4 | 24 | 6,868 | 1,456 |
| Virtual asset, French, NONE | 3 | 3 | 4,164 | 148 |
| Same virtual asset, ASSET | 1 | 3 | 1,797 | 67 |
| Two Open label cases, French, ASSET without images | 2 | 2 | 3,034 | 56 |
| Same label cases, ASSET with images | 2 | 2 | 5,112 | 55 |

Input-token reductions were 79.1% for grouped MDX and 56.8% for the virtual asset.
Images added 68.5% input tokens in the two label cases. These are reported token
counts, not dollar savings or end-to-end latency results. Calls were sequential
within each plan; separate plans could run concurrently. The client has no explicit
output-token cap. Provider reasoning/caching and one-sample variation preclude
stronger performance conclusions.

## Candidate findings

All eight MDX document reconstructions passed the production structural and
protected-literal checks. Those checks also passed the linguistically wrong
isolated labels, demonstrating why structural validity alone is insufficient.

| Source action | NONE | ASSET |
| --- | --- | --- |
| Free, French | **Gratuit**, then **Libre** in the instruction | **Libérer** in both |
| Free, Japanese | **無料**, then untranslated **Free** in the instruction | **解放** in both |
| Charge, French | **Frais**, then **Débiter** in the instruction | **Débiter** in both |
| Charge, Japanese | **料金**, then **請求** in the instruction | **請求する** in both |

The complete source documents establish releasing a room booking and collecting
an approved card payment. The isolated headings instead introduce a price/fee
sense and disagree with their neighboring instructions. Asset context also kept
room terminology consistent where isolated units drifted toward a hotel room.
Some grouped wording remains less idiomatic; context is not a fluency guarantee.

Two model-assisted reviews, one per locale, received the full sources, fixed
rubrics and candidate sets with generation mode labels hidden. Both preferred the
ASSET candidates for both documents after unblinding. They also flagged awkward
French/Japanese payment wording and receipt-delivery details added in both
Japanese candidates (displayed versus arriving), where the source specifies
neither mechanism. These reviews are diagnostic evidence, not human bilingual
adjudication. Review computation is separate from the generation-call accounting
above; packets and judgments are retained with the external evidence.

The virtual asset produced identical French translations in both modes: **Effacer**,
**Conservez les journaux pendant 30 jours.**, and **La demande {ticket} est prête.**
Both preserved the current quantity and placeholder and avoided the obsolete
weather sense. Its probes passed in both modes; the observed benefit was fewer
requests, not better wording.

With neutral fixture paths, the no-image requests for the paired **Open** cases
are identical and both returned **Ouvrir**. The status screenshot changed that
answer to **Ouvert**; the action screenshot retained **Ouvrir**. The image supplies
information absent from the textual asset context. This is one constructed
role-disambiguation result, not a general screenshot quality estimate. The earlier
claim that these images added no wording benefit was withdrawn after the
case-name leak was found and corrected.

## Limits and next work

The fixture sample is small, constructed to expose context ambiguities, and uses
one model and one repetition. Lexical probes are diagnostics, not quality scores.
Human bilingual adjudication, real repository coverage, current extractor output,
long-document truncation and broader retrieval comparisons remain needed before
changing defaults.

The runner supports production modes `NONE`, `USAGES`, `ID_PREFIX`, and `ASSET`;
this live pilot compared `NONE`/`ASSET` plus screenshots. Historical Python
direct-file, search, whole-MDX, editorial, oracle-fact and critic arms were not
ported or rerun as if they were production modes. Their old results remain
historical evidence, separate from this Java comparison.

Primary external evidence is in `mdx`, `virtual-neutral` and `screenshots-neutral`.
Each contains its frozen plan, per-call results, summary and candidate packets.
`mdx-request-check` retains the equivalent new plan and equality result without
provider calls. Earlier `virtual`/`screenshots-network` results and the initial
failed `screenshots` plan remain separately identifiable. Raw provider metadata
stays outside the public repository.
