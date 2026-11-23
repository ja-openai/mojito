# Compare Mojito translation prompts in Java

The Java evaluator uses Mojito's online translation code to build requests and
validate the returned candidates. Fixture adapters supply the source units and
context. The two bundled MDX documents contain six units each and can be
compared in French and Japanese. The runner keeps translations out of TM.

## Run the comparison

From the repository root, build with Java 21 and Maven. Set `MODEL` to a model
available to your provider account and `EVAL_DIR` to a new directory outside
the checkout. The live step reads `OPENAI_API_KEY` from the environment.

```sh
bash dev-tools/translation-eval/java_eval.sh --build

bash dev-tools/translation-eval/java_eval.sh plan \
  --cases dev-tools/translation-eval/mdx-fixtures/manifest.json \
  --out "$EVAL_DIR" --model "$MODEL" --effort medium \
  --modes ASSET --types TARGET_ONLY_NEW,TARGET_ONLY_DOCUMENT_V1 \
  --locales fr,ja --repetitions 1 --max-requests 28

bash dev-tools/translation-eval/java_eval.sh run --out "$EVAL_DIR"
bash dev-tools/translation-eval/java_eval.sh summarize --out "$EVAL_DIR"
```

`plan` freezes the serialized requests, fixture hashes, compiled-code fingerprint,
settings, and selected IDs. Inspect `plan.json` before making paid calls with
`run`. `summarize` can be repeated offline. It writes `report.md`,
`summary.json`, and `candidates-for-review.json` next to the per-request records.
Use a new output directory if you change code, fixtures, or settings.

## Interpret the results

`--types` selects the production translation prompt. `--modes` selects the source
of related-string context. Holding the latter at `ASSET` gives both prompts the
same fixture scope. With these MDX inputs, the text-unit prompt translates
individual units and the document prompt groups the selected units in document
order. The comparison therefore measures each mode as Mojito runs it, including
its grouping and input representation.

Compare accepted and missing IDs, request count, provider-reported input and
output tokens, and MDX reconstruction. Review the translated wording against the
rubric in the fixture manifest. A valid document can still translate an action
label incorrectly. Report scope and sample size alongside any linguistic judgment.
