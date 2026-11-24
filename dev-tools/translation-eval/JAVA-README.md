# Evaluate the Java translation pipeline

Use this runner for comparisons of Mojito's online translation implementation.
It shares `AiTranslateGeneration` with `AiTranslateService`: grouping, source/plural
prompt buckets, bounded document context, prompt/schema/image construction,
response membership checks, target fixes, message-format validation, and repair
request construction. Provider calls use Mojito's `OpenAIClient`.

The [November 23 Java pilot](../../dev-docs/investigations/2026-11-23-java-translation-evaluation.md)
records completed MDX, virtual-asset and screenshot comparisons and their limits.

The runner is test tooling under `webapp/src/test/java`; it starts no application
server, scheduler, database, or importer. Fixtures stand in for storage reads.
Production still owns task scheduling, lineage, concurrency, database loading,
and importing candidates. This evaluates generation, not deployed configuration
or the complete translation-delivery workflow.

## Build and run

Use Java 21 and Maven from the repository root. The launcher builds the reactor
dependencies and test classpath without loading personal application configuration:

```sh
bash dev-tools/translation-eval/java_eval.sh --build
```

The runner has `plan`, `run`, and `summarize` commands. `plan` and `summarize` are
offline. `run` makes paid provider calls with `OPENAI_API_KEY` from the environment.
Choose an explicit model and reasoning effort; never put credentials in arguments
or fixture files. Save raw artifacts in a directory outside the repository,
including outside ignored repository directories. Use a durable external directory
when retaining evidence.

For example, compare the two MDX fixtures in French and Japanese. Set `MODEL` to
the model being evaluated and `EVAL_DIR` to a new external directory:

```sh
bash dev-tools/translation-eval/java_eval.sh plan \
  --cases dev-tools/translation-eval/mdx-fixtures/manifest.json \
  --out "$EVAL_DIR" --model "$MODEL" --effort medium \
  --modes NONE,ASSET --locales fr,ja \
  --max-requests 28 --timeout-seconds 120
bash dev-tools/translation-eval/java_eval.sh run --out "$EVAL_DIR"
bash dev-tools/translation-eval/java_eval.sh summarize --out "$EVAL_DIR"
```

`--case-ids` filters fixture IDs. `--screenshots off|on|both` controls supplied
images; image-enabled trials without an image are recorded as not applicable.
`--validate-message-formats true --repair true` enables the production format
gate and at most one repair per invalid selected candidate. Allow extra calls in
`--max-requests` for repairs; the bound includes initial and repair attempts.
Defaults are one repetition, no images, and format validation/repair disabled,
matching the current default validation policy. The existing client has no explicit
output-token cap; the plan records that limitation.

The external directory contains `plan.json`, one saved call/result record per
job, `summary.json`, `report.md`, and `candidates-for-review.json`. A plan records
source revision, compiled generation/validation code fingerprint, fixture hashes,
settings, and exact serialized requests. Candidate review packets are unblinded
diagnostics; they are not independent quality judgments.

Keep the frozen plan and call records together. A changed dataset, configuration,
or code version requires a new plan. Failed and interrupted attempts remain visible;
reusing a run must not silently repeat a call whose provider outcome is unknown.

## Comparisons and fixtures

The normal generation mode is named `TRANSLATE`; `TARGET_ONLY_NEW` remains a read-compatible
alias for historical serialized settings. Historical reports retain the name used in their runs.

The first comparison uses actual context modes: `NONE`, `USAGES`, `ID_PREFIX`, and
`ASSET`. Selected-unit grouping follows production behavior. In particular, the
bilingual `ASSET` path can generate compatible selected strings together, whereas
ordinary no-context strings without a shared screenshot are usually separate calls.
That comparison changes context and grouping together; it does not isolate either
factor's independent effect.

`NONE` disables related-string/document context. It still uses the production
prompt and selected unit's supplied description, glossary, and historical target.
It is not a bare-source baseline and should not be compared directly with a Python
arm that omitted those inputs.

Existing synthetic fixtures are reused:

| Input | Scope |
| --- | --- |
| `mdx-fixtures/manifest.json` | Two short documents, extracted and validated using the production MDX code |
| `strategy_cases.json` | Resource bundles, a virtual asset, and document/reference cases |
| `challenge_cases.json` | Ambiguous labels, email/notification cases, and authored screenshots |

Fixture positions and sections are supplied synthetic evidence. They do not prove
that an extractor can recover document structure or UI relationships. The adapters
exercise the production context providers with fixture-backed storage. MDX uses
the actual parser's identities, source text, and block locations.
Generic asset/usage paths are neutral: evaluator case names must not reveal the
expected sense. Paired visual cases have identical requests when images are omitted.

The selected answer is withheld from current reference targets. Historical targets
are identified separately. Checks, rubrics, and authored oracle explanations are
evaluation data; they must not enter generation requests. Optional screenshots use
the production image-input path, with their bytes retained in the frozen request.

## Reading results

Keep three questions separate:

- Did the production path construct and validate the expected requests and outputs?
- Did the candidate preserve the fixture's meaning, terminology, and format?
- How many requests and reported tokens did that complete scope consume?

Structural and lexical probes are diagnostics, not a general translation-quality
score. An accepted candidate passed the configured generation gates; it has not
been reviewed or assigned an Accepted status in TM. Review the candidates against a fixed rubric, allow equally valid wording,
and record omissions, wrong senses, and cross-unit inconsistencies. Model-assisted
review is not independent human bilingual validation. Small constructed examples
cannot establish production incidence or a universally better context strategy.

Include failed, incomplete, and missing requests in accounting. Repair calls count
toward total provider work. Missing usage is unknown, not zero. The runner's declared
execution schedule is not a measurement of maximum production throughput; summed
request time is distinct from end-to-end latency. Do not infer dollar costs without
dated rates and complete usage.

## Historical experiments

The Python runners and their reports remain available for historical interpretation.
Their direct-file, hosted-search, whole-MDX, editorial, oracle-fact, and critic arms
are exploratory alternatives. They are not Java production modes and are not
silently mapped onto `ASSET` or described as production-equivalent reruns.
New production conclusions should use this shared Java path. Adding one of those
capabilities requires a concrete shared implementation and its own comparison.
