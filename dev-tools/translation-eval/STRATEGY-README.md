# Translation strategy comparison

This is the historical Python comparison. Use the [Java evaluation runner](JAVA-README.md)
to evaluate the same synthetic cases through Mojito's current context selection,
request construction, and candidate validation. File/search transport and critic
arms below remain separate experiments, not supported production configurations.

This standalone Python experiment compares context, output grouping, file transport,
retrieval and review. It uses a small common prompt, not the complete Mojito Java
pipeline. It never imports translations or changes production configuration.
See the [decision matrix](../../dev-docs/investigations/2026-11-05-translation-strategy-matrix.md)
for the alternatives, pros and cons, and audited measurements. No result is implied
by an arm being implemented here.

## Data boundary

The committed [fixtures](strategy_cases.json) are invented, organization-neutral
content. Keep all raw requests, responses, candidates, provider metadata and run
manifests outside the checkout, including for synthetic runs. Both runners reject
output directories inside the repository, even ignored directories or symlinks
resolving there. Use a durable external directory when retaining evidence;
`/tmp` in the examples is suitable only for temporary experiments.

Evaluate private translations in a separate private workspace. Pass an external
`--cases` file and external output directory; never copy private source, targets,
reviewer feedback or provenance hashes into this repository. An ignored directory
is not a substitute. Public export is optional and explicit, and its aggregates
still need a disclosure review before publication. Renaming private examples does
not make them synthetic.

## Freeze, run and inspect

Use Python 3.9 or later and its standard library. Set `OPENAI_API_KEY` through the
environment; never place a key in an argument, fixture or saved configuration.
`plan`, `summarize` and the unit tests do not make provider calls. `run` makes paid
calls, and file/search arms create temporary remote resources.

Replace `MODEL_ID` with an available model supporting the requested settings,
structured outputs, direct file inputs and hosted File Search. Models and reasoning
effort are explicit; there is no model default. From the repository root:

```sh
python3 dev-tools/translation-eval/strategy_run.py plan \
  --model MODEL_ID --effort max --workers 4 \
  --out /tmp/translation-strategy-run

python3 dev-tools/translation-eval/strategy_run.py run \
  --model MODEL_ID --effort max --workers 4 \
  --out /tmp/translation-strategy-run

python3 dev-tools/translation-eval/strategy_run.py summarize \
  --out /tmp/translation-strategy-run

python3 dev-tools/translation-eval/strategy_run.py cleanup \
  --out /tmp/translation-strategy-run
```

Inspect the frozen external `plan.json` before running. It contains cases, prompts,
settings, scope text, selected IDs, job dependencies and hashes. Choose `--arms`,
`--case-id`, `--locales`, `--repetitions` and budgets before freezing. Use a new output
directory for a changed experiment. Re-running reuses existing results, including
failures and interrupted requests, rather than silently paying to replace them.
Cleanup deletes only the file/store IDs recorded as created by that run; retry
cleanup if it reports incomplete deletion. Retain the manifest until cleanup is
verified.

## Cases and arms

The supplied corpus has six source scenarios, 170 source units and 23 selected units
per locale, in French, German, Japanese and Arabic. It includes ambiguous UI labels,
a virtual-asset role change, document references, an eight-unit initial document,
a 50-unit guide and a 90-unit resource bundle. Usage facts are authored synthetic
evidence; this does not test an extractor's ability to recover them.

| Arm | Context and output |
| --- | --- |
| `isolated` | One selected source/comment per call |
| `local` | One output with its section/adjacent units and linked evidence |
| `full_unit` | One output with the entire available scope |
| `grouped` | All selected outputs together, without surrounding context |
| `inline` | Joint output with the full scope as inline text |
| `file` | Joint output with that same scope text in a direct file input |
| `search` | Joint output with required hosted search over the frozen scope file |
| `chunked` | Selected units grouped by section, with section context |
| `isolated_review` | Exact saved isolated candidates, followed by full-context review |
| `inline_review` | Exact saved inline candidates, followed by full-context review |

Selected membership is checked exactly. Existing reference targets exclude selected
answers; historical selected targets are labeled separately. Most cases translate
only a subset of their source scope, and some unselected units lack targets. The
larger cases therefore test selected-candidate work with available context, not
complete long-document bilingual review or a context-window limit.

## Blinded model assessment

After generation, freeze anonymized candidate packets. Identical candidate sets
are deduplicated; the private mapping preserves their originating arms. Supply an
explicit assessment model and reasoning setting:

```sh
python3 dev-tools/translation-eval/strategy_judge.py plan \
  --run-dir /tmp/translation-strategy-run --out /tmp/translation-strategy-judgments \
  --model JUDGE_MODEL_ID --effort high
python3 dev-tools/translation-eval/strategy_judge.py run \
  --run-dir /tmp/translation-strategy-run --out /tmp/translation-strategy-judgments
python3 dev-tools/translation-eval/strategy_judge.py summarize \
  --run-dir /tmp/translation-strategy-run --out /tmp/translation-strategy-judgments
```

Assessment covers meaning, omissions, terminology, language quality, consistency
and formatting. These are model judgments, not independent human grading. Report
uncertainty and failed assessments separately; failed generation remains in the
overall denominator. Frozen lexical/structural probes are diagnostic requirements,
not a translation-quality score. Six scenarios are six source groups; repeated
outputs and their four locale versions are correlated evidence.

## Reading performance and cost

Unit requests run sequentially within each scope; up to four scopes run concurrently.
This declared schedule does not measure the fastest possible parallel unit workflow.
Report preparation/index readiness, request latency and completed-scope duration
separately. Review pipeline totals include the saved parent's generation work;
reviewer-only timing is not comparable to a complete generation strategy. Queue
delay between generation and review is distinct from their active processing time.

Keep cache-read/write usage and resource reuse explicit. File upload does not remove
model-context cost, and search results do not prove whole-scope coverage. Optional
rate arguments enable estimates; missing rates or usage are unavailable, not zero.
Include tool/storage costs where known and label exclusions. Evaluation-judge cost
is experiment overhead, separate from the translation pipeline being compared.

```sh
python3 -m unittest discover -s dev-tools/translation-eval -p 'test_strategy*.py'
```
