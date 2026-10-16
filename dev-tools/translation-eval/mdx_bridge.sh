#!/usr/bin/env bash
set -euo pipefail

eval_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
eval_classpath="$eval_root/common/target/mdx-eval.classpath"
eval_main="com.box.l10n.mojito.fileformat.MdxTranslationEvalBridge"

if [[ "${1:-}" == "--build" ]]; then
  cd "$eval_root"
  mvn -Pno-local-config -pl common -am -DskipTests test-compile \
    dependency:build-classpath -Dmdep.includeScope=test \
    -Dmdep.outputFile=target/mdx-eval.classpath
  exit
fi

if [[ ! -f "$eval_classpath" || ! -f "$eval_root/common/target/test-classes/${eval_main//.//}.class" ]]; then
  echo "Build the local MDX validator first: bash dev-tools/translation-eval/mdx_bridge.sh --build" >&2
  exit 1
fi

exec java -cp "$eval_root/common/target/test-classes:$eval_root/common/target/classes:$(cat "$eval_classpath")" "$eval_main" "$@"
