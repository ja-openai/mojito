# Translation context quality pilot: audited findings

Date: 2026-11-05. Synthetic pilot completed in a companion investigation and audited
against its saved artifacts during the main design work. The public report omits
provider-specific model identifiers and raw response metadata whose publication
status has not been established. Exact local artifacts are preserved under the
ignored `dev-tools/translation-eval/runs/2026-11-05-context-redesign/` directory.
They are not part of this public report or commit.

This is evidence for the [proposed redesign](../design/041-contextual-ai-translation.md),
not a production translation-quality score. No live Mojito data, imported
translations, deployed configuration or hosted retrieval index was changed.

## Scope and audited accounting

- 127 planned jobs, 127 completed Responses API calls, and 127 saved results.
  Each result records one successful HTTP attempt.
- 291 exact selected-ID output observations from nine synthetic selected units,
  three scenarios, and French and German. These observations are correlated.
- Provider-reported usage: 340,208 input tokens plus 11,634 output tokens,
  totaling 351,842. These totals cover the 127 planned requests and exclude any
  separate connectivity check.
- All eight manifest file hashes, 127 request hashes, response membership checks,
  18 review-parent response hashes and review candidate payloads were independently
  recomputed. All 19 arm aggregates and 291 observation classifications reproduce.
- The manifest covers the runner, saved base prompt and six plans. It is not a
  complete tamper-evident manifest of every result, report or execution dependency.

The scenarios were a room-booking interface, a battery document with a referent,
and an expense-report update where a label's role changed despite unchanged
source text. The facts, code excerpts and changes were manually authored synthetic
inputs. They test whether useful evidence can help; they do not validate extraction
of that evidence from a real repository or PR.

The core matrix used one primary model at medium reasoning. Supplemental arms
used the same model at max reasoning and another model at medium. Exact requested
and returned identifiers match in every saved result; public aliases do not allow
independent model-specific reproduction. No model ranking is justified.

The base prompt contains the current `TARGET_ONLY_NEW` and shared quality text,
with one extra blank line at their join. It is not a byte-identical production
request. The Python runner did not execute the complete Java generation path,
live prompt rules, screenshots, validators/repair, importer or deployment settings.
Current source defaults also do not establish deployed configuration.

## Frozen narrow-probe results

Counts below mean outputs satisfying each case's lexical/structural probes.
They do not mean that every passing target is linguistically correct or every
failing target is wrong. The [public aggregate JSON](2026-11-05-translation-context-pilot.json)
contains the verified per-arm counts and usage without model identifiers.

| Input or pipeline | Passing probes | What this supports |
| --- | ---: | --- |
| Isolated selected unit | 9/18 | Missing sense/role/reference information is a useful failure hypothesis |
| Joint selected units without surrounding context | 10/18 | Grouping alone did little on these deliberately ambiguous cases |
| Full supplied surrounding source, independent outputs | 14/18 | Context can help without joint output |
| Full supplied surrounding source, joint outputs | 15/18 | Sample is too small to establish joint-generation superiority |
| Bilingual context | 15/18 | No demonstrated aggregate advantage over source context here |
| Bilingual context plus editorial prompt | 16/18 | Better wording instructions did not resolve every missing fact |
| Above plus current code/usage or diff | 18/18 | Supplied action and change evidence resolved the chosen probes |
| Above plus equivalent structured usage/change facts | 18/18 | Raw diff syntax was not necessary for these probes |
| Anchored bilingual text with those facts | 18/18 | No demonstrated winner over aligned records |
| Review of poor-context candidates with unchanged poor context | 10/18 | Repaired 0/8 failing probes; changed no targets |
| Review of those candidates with enriched context | 18/18 | Repaired 8/8 failing probes; changed 12/18 targets |
| Review of good-context candidates with the same good context | 18/18 | Preserved every target exactly |
| Repeated good-context generation | 18/18 | One wording changed |
| Reversed input order with preserved positions/usages | 12/12 | Limited prompt-order robustness, not event-processing correctness |
| Same primary model at max reasoning | 18/18 | Ceiling prevents reasoning-setting ranking |
| Alternate model at medium reasoning | 18/18 | Ceiling prevents model ranking |

“Source context” describes the surrounding material. In the expense-update case,
selected units retained an old target, previous source and stale label in every
core arm, including isolated generation. It is therefore inaccurate to label
those arms as universally target-free.

The code/change arm contains current-code excerpts for the room and battery
scenarios, and a diff for the expense update. Only two of its six requests contain
a diff. It is not an experiment showing that PR diffs generally outperform other
context. All those facts were intentionally supplied, not discovered by tools.

Enriched review is also not evidence that a critic outperforms direct regeneration
with identical enriched context. Include that matched control in the next study.
Likewise, equal probe scores do not establish equivalence of representations,
models or context policies.

## Examples and checker limits

| Source and intended meaning | Some insufficient-context outputs | Outputs with relevant facts |
| --- | --- | --- |
| Free: release a reserved room | Gratuit / Kostenlos | Libérer / Freigeben |
| File: submit an expense report | Fichier / Datei | Envoyer / Einreichen |
| Open: action rather than prior status | Ouvert / Offen | Ouvrir / Öffnen |
| It is disconnected: battery referent | Il est déconnecté | Elle est débranchée |

These are illustrative outputs, not a complete adjudication. In particular, an
isolated German paraphrase equivalent to “the connection was disconnected”
failed an explicit-referent probe but can be acceptable in some contexts. The
checks do not exhaustively measure grammar, negation, meaning, fluency or all
valid paraphrases.

A supplied audit note describes an earlier double-escaped regex issue. The current
saved plans and runner contain valid single-backslash word boundaries, and their
scores reproduce. The saved artifacts do not establish that earlier checker state,
so this report makes no verified claim about a prior correction or its chronology.

There are 18 blinded case/locale packets containing 282 unique candidate entries
with verified keys, targets and arm mappings. All remain unjudged. The nine size
observations are outside those packets. There has been no independent bilingual
human assessment.

## Size and position probe

Nine calls placed the same referent near the beginning, middle or end of repeated
neutral padding. All passed the referent probe.

| Input tokens reported across the three positions | Outputs per call | Passing probes |
| --- | ---: | ---: |
| 3,617–3,618 | 1 | 3/3 |
| 9,917–9,918 | 1 | 3/3 |
| 35,117–35,118 | 1 | 3/3 |

No size failure was demonstrated. This is not a full-document translation test,
an omission/coherence benchmark, a natural long-range dependency test, or evidence
for a safe production cutoff. Output-heavy initial translations were not tested.
The design's 8k/32k/128k bands are proposed experiment buckets only.

## What should change next

The defensible immediate hypothesis is that generation and review need reliable
task semantics, not merely more grouped strings or more calls. Test a shared
snapshot contract covering document/resource/virtual scopes, roles, occurrences,
source/target versions, changes, policy, selected IDs and coverage.

Use the next evaluation to separate:

1. Curated correct context from the actual output of extraction/PR adapters.
2. Independent and joint generation with identical evidence and output scope.
3. Aligned records and anchored prose with equivalent facts.
4. Prompt, model and reasoning changes, varying one factor before testing interactions.
5. Enriched direct generation, regeneration and critic-assisted refinement.
6. Document-only context, lexical examples and semantic examples with frozen
   eligibility; the current pilot contains no hosted retrieval experiment.
7. Natural document length and complete output demand, plus initial/update tasks,
   context-only role changes, virtual assets and lifecycle invariants.

Split by document/feature and time, including near-duplicate clusters. Freeze
pre-review inputs; keep the selected accepted answer and future feedback out of
generation/retrieval. An earlier confirmed correction may intentionally inform a
later sequential-feedback case, but report that separately from generalization
to unseen source families.

The core plan was saved before core generation; later probes are exploratory
supplements. Current hashes and local timestamps support internal artifact
consistency, not independent preregistration or an untouched holdout. There are
no actual PR incidents, Japanese/Arabic/Indic cases, screenshot comparisons,
full long-document outputs, or human linguistic labels in this pilot.

Continue with synthetic/public cases while authorized real examples are gathered.
Use blinded bilingual judgments of meaning, omissions/additions, terminology,
grammar, register and consistency; retain valid alternatives, regressions, missing
outputs and failures. Require structural and stale-write tests separately. More
observations from the same nine strings do not establish best-in-class quality.
