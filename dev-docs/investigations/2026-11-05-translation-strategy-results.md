# Translation strategy comparison: experimental results

Experiment started November 5, 2026. This report accompanies the
[decision matrix](2026-11-05-translation-strategy-matrix.md) and
[reusable runner](../../dev-tools/translation-eval/STRATEGY-README.md).
Quality is the primary decision criterion. Performance and cost characterize the
options; they do not override incorrect meaning or missing output.

Status: the frozen comparison is running. Completed measurements will replace
this status after generation, independent artifact accounting and assessment.
No production configuration or translation is changed by the experiment.

## Experimental contract

- Six invented source scenarios, French/German/Japanese/Arabic, ten strategies
  and two repetitions: 480 scope trials, 944 planned generation/review requests
  and 1,840 selected-unit observations. Repetitions and locales are correlated;
  there are six source scenarios, not 1,840 independent quality cases.
- The corpus contains 170 source units, of which 23 are selected in each locale.
  It covers ambiguous UI labels, a virtual-asset role change, reference resolution,
  an eight-unit initial document, a 50-unit guide and a 90-unit resource bundle.
- All generation uses one fixed model, max reasoning, low verbosity, standard
  service and an 8,192-token output ceiling. Exact provider identifiers and raw
  metadata remain outside the source checkout. The public model alias is A.
- A small common evaluation prompt is frozen across generation arms. This is a
  strategy diagnostic, not a replay of Mojito's complete Java request builder,
  deployed configuration, format validators, repair loop or importer.
- The source, selected IDs, comments and locale are always provided. Contextual
  arms additionally receive eligible reference targets, historical selected
  targets marked stale, structure and manually authored usage facts. This corpus
  does not test an extractor's ability to recover those facts.
- Inline and direct-file arms use byte-identical intended scope text. Hosted
  search uses that same frozen text in an isolated store with a maximum of 20
  results and required tool use. Result passages are retained for inspection.
- Every review starts from the exact saved candidate set of its corresponding
  generation arm; a baseline is not regenerated for the reviewer. The output
  contract still permits only the selected IDs. Review includes all available
  scope context, but it does not authorize rewriting unselected translations.

Only the initial-document case translates every source unit. The longer cases
select three outputs and include a few preexisting target references; they test
selected-candidate work with surrounding source context, not complete bilingual
translation or review of a long document. Serialized scope files range from
1,520 to 11,397 UTF-8 bytes. These are moderate snapshots, not context-window
stress tests or evidence for a production size threshold.

## Quality assessment

Two complementary measurements are retained:

1. Frozen semantic/structural probes, including quantities, placeholders and
   selected wrong-sense controls. A probe pass is not linguistic correctness;
   a valid paraphrase can fail a lexical probe.
2. Blinded model-assisted judgments covering accuracy, omissions, terminology,
   grammar, naturalness, register, consistency and format. Model B differs from
   the generator and uses a fixed high reasoning setting. It sees the complete
   intended context and anonymized candidates, without arm names or performance
   data. Identical candidates within a packet are assessed once and mapped back
   to every originating arm. Every selected unit must be accounted for.

Missing/failed generation stays in the requested-output denominator. Failed or
uncertain assessment is not a quality pass. Report actual error severities and
review-induced changes, including previously good targets damaged by review.
There is no independent human linguistic adjudication in this experiment.

## Performance and cost accounting

Four scope trials run concurrently. Within an individual unit-oriented trial,
unit requests run sequentially. This measures the declared scheduling policy,
not the best latency achievable by parallelizing every unit. Job ordering is
seeded and randomized; dependent review trials run after generation completes.

Scope latency excludes preprovisioned file/index setup. Cold upload and index
readiness are recorded separately, with exact file membership checked. Review
pipeline latency and tokens include their saved parent's generation work.
Waiting between phases is reported separately from active processing time.
Reuse of provider prompt caches is observed, not forced: neither repetition is
claimed to have a truly cold model cache.

Cost estimates use reported ordinary input, cache reads/writes, output (including
reasoning) and hosted search calls. Use dated, explicitly supplied public rates;
these estimates are not an invoice. Missing usage/rates remain unknown. Storage
charges depend on residency and shared account allowances; assessment calls are
separate experimental overhead. No comparison treats evaluator cost as a
production translation requirement.

## Data and publication boundary

The tracked fixtures are synthetic and organization-neutral. Raw provider
requests, responses, model identifiers, candidate judgments and manifests stay
outside the source checkout. Private translation evaluations must also run with
external inputs and outputs, separately from this public benchmark. No private
corpus or production translation was accessed for these results.

Public reports contain reviewed aggregate measurements. They do not authorize
publication of a later private dataset's text, candidates, identifiers or hashes.
