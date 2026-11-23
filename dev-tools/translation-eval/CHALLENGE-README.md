# Visual and semantic translation challenges

This is the historical Python comparison. The [Java evaluation runner](JAVA-README.md)
reuses these fixtures and screenshots through Mojito's production generation code.
Manually authored oracle facts and the separate critic below remain exploratory arms.

This supplement asks which missing information changes a translation. It is an
**information ablation**, not an equal-context comparison of inline text, attached
files and retrieval. The main [strategy comparison](STRATEGY-README.md) tests those
transport and grouping choices separately.

All supplied scenarios and screenshots are invented, organization-neutral examples.
They include ambiguous UI labels, calls to action, emails and notifications. Paired
cases deliberately reuse a source label with a different intended meaning. Such
constructed challenges expose failure modes; they do not estimate their frequency
in a real product.

## Conditions

| Arm | Information supplied | Output grouping |
| --- | --- | --- |
| `isolated` | Selected source and its source comment | One request per selected unit |
| `nearby` | Selected sources plus flattened visible text in fixture order, without layout | Selected units together |
| `screenshot` | Exactly the nearby text plus the authored PNG at high image detail | Selected units together |
| `facts` | Nearby text plus manually specified roles, usage facts and available reference context | Selected units together |
| `isolated_review` | Facts context plus the exact saved isolated candidates | One review of selected candidates |

The four visual cases have screenshots. Screenshot jobs for other cases are marked
**not applicable**, rather than failed or successful. Compare screenshot quality
with nearby/facts quality on the same visual cases and locales; their aggregate
denominators differ from the nonvisual arms.

The facts condition is an **oracle condition**: a person authored the intended
roles and meanings. Success there would demonstrate the value of that information,
not the ability of a source extractor, PR adapter or model to discover it. Source
comments must not disclose facts that the isolated condition is intended to omit.
Renderer metadata, case descriptions, checks and judging rubrics never enter the
translation request. The screenshot condition receives image pixels, not renderer
metadata or textual explanations of the layout.

Nearby, screenshot and facts have the same output grouping. Comparing isolated
against them changes both context and grouping; that contrast alone cannot attribute
an improvement to context. Review also adds a second generation step. Its reported
pipeline totals include the starting candidates' work, while shared execution
artifacts are counted only once when calculating the experiment's actual spend.

## Run outside the source checkout

`plan` freezes cases, screenshot bytes, instructions, output schema, worker count,
model settings and hashes of both Python runtimes. `run` makes paid API calls using
`OPENAI_API_KEY` from the environment. Neither command reads or writes Mojito TM.
Use an explicit model available to your account; the examples do not select one.

```sh
python3 dev-tools/translation-eval/challenge_run.py plan \
  --cases dev-tools/translation-eval/challenge_cases.json \
  --out /tmp/translation-challenge-run --model MODEL_ID --effort max

python3 dev-tools/translation-eval/challenge_run.py run \
  --cases dev-tools/translation-eval/challenge_cases.json \
  --out /tmp/translation-challenge-run --model MODEL_ID --effort max

python3 dev-tools/translation-eval/challenge_run.py summarize \
  --cases dev-tools/translation-eval/challenge_cases.json \
  --out /tmp/translation-challenge-run

python3 -m unittest discover -s dev-tools/translation-eval -p 'test_challenge_run.py'
```

The default limit is four concurrent scope jobs, with sequential calls inside an
isolated scope. The supplement uses one repetition. Recorded wall times describe
that schedule and include retries; they do not establish maximum production
throughput or variance across repeated requests. Model-cache behavior is observed,
not controlled. Image-processing tokens remain part of provider-reported usage.

The saved plan supplies future requests. Editing a source PNG after freezing does
not silently change a run. A new dataset, image, setting or runtime requires a new
plan directory. Exact requests are saved before sending. Existing outcomes,
including failures and interrupted requests, are preserved without silently repeating
an uncertain paid call. Missing outputs stay in the applicable denominators. Review
requires a successful exact baseline; saved requests, parsed provider outputs and
parent hashes are checked when results are reused or summarized.

Raw requests, responses, screenshots embedded in plans, candidate translations,
identifiers and all private evaluation data must remain outside the repository,
including its ignored directories. An independently approved private dataset can
use external case and output paths; its results must not be mixed into the public
synthetic report. Temporary paths in these examples are convenient for local
experiments, not a durable retention policy.

## Assessment

The saved result shape is compatible with `strategy_judge.py`. That assessor uses
the complete intended context and rubric, anonymizes method labels and deduplicates
identical candidates. It is model-assisted assessment, not independent bilingual
human adjudication. Report execution failures, unscored observations, judge
uncertainty, meaning defects and changes to initially correct translations
separately. A lexical probe passing does not establish linguistic quality.

No deployment choice, production quality threshold or safe maximum document size
follows from these challenges alone.

## Fixture families

| Family | Deliberately missing or misleading evidence |
| --- | --- |
| Open | Identical words: a state badge versus an action button. |
| Leave | Identical words: an absence category over a calendar versus a destructive team-exit action. |
| Charge | A payment authorization versus a battery charging schedule; the same short CTA and deadline have different senses. |
| Release | Removing a reservation hold versus a software-version label; the pronoun refers to a hold or a download link. |
| Left | A sorting direction versus remaining stock, combined with a count fragment and a negated instruction. |
| Pending pause email | An incorrect quoted earlier email, a future billing change and three different cancellation/pause actions. |
| Backup notification | A drive/tablet contrast, a pronoun, a completion condition and deadline, plus a prohibition that must survive translation. |

The last two cases select every body and CTA unit while retaining the subject as
context. They are coherent message tests, not native-file round-trip tests. The
twelve scenarios represent seven constructed families; paired variants, locales
and their outputs are correlated. The frozen narrow probes include 40 deliberate
wrong-sense controls; they do not replace semantic judgment of the complete message.

The controlled screens can be inspected directly:

| Status/category | Action |
| --- | --- |
| ![Open status badge](challenge-screens/visual_open_status.png) | ![Open action button](challenge-screens/visual_open_action.png) |
| ![Leave absence category](challenge-screens/visual_leave_category.png) | ![Leave team action](challenge-screens/visual_leave_action.png) |

HTML sources and PNGs are checked in. `challenge_screens.py --browser BROWSER_PATH`
recreates them with a Chromium-compatible browser and a disposable profile. Every
screen uses only local CSS and markup; none contains an application capture,
external asset or organization-specific data. A regenerated image requires a new
experiment plan, since browser/font differences can change its bytes.
