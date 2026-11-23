#!/usr/bin/env bash
set -euo pipefail

eval_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
eval_classpath="$eval_root/webapp/target/translation-eval.classpath"
eval_main="com.box.l10n.mojito.service.oaitranslate.AiTranslateEvaluationRunner"

if [[ "${1:-}" == "--build" ]]; then
  cd "$eval_root"
  mvn -P'no-local-config,!frontend' -pl webapp -am -DskipTests test-compile \
    dependency:build-classpath -Dmdep.includeScope=test \
    -Dmdep.outputFile=target/translation-eval.classpath
  exit
fi

if [[ ! -f "$eval_classpath" || ! -f "$eval_root/webapp/target/test-classes/${eval_main//.//}.class" ]]; then
  echo "Build the Java evaluation runner first: bash dev-tools/translation-eval/java_eval.sh --build" >&2
  exit 1
fi

exec java -cp "$eval_root/webapp/target/test-classes:$eval_root/webapp/target/classes:$eval_root/common/target/classes:$(cat "$eval_classpath")" \
  "$eval_main" "$@" --root "$eval_root"
