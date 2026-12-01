#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if (( $# > 1 )); then
    printf 'Expected at most one Gradle project path; received %d arguments.\n' "$#" >&2
    exit 2
fi
if (( $# == 1 )) && [[ ! $1 =~ ^(:[a-zA-Z0-9._-]+)+$ ]]; then
    printf 'Invalid Gradle project path: %q\n' "$1" >&2
    exit 2
fi

unset FORMVER_INPUTS_DIR FORMVER_SELF_CHECK_DIR FORMVER_SELF_PROJECT
state="$PWD/build/self-verification"
mkdir -p "$state"
run=$(mktemp -d "$state/run.XXXXXXXXXX")
printf 'Self-verification logs and reports: %s\n' "$run"
gradle=(./gradlew --no-daemon --no-configuration-cache --no-parallel --max-workers=1 --console=plain
    -Pkotlin.compiler.execution.strategy=in-process)
"${gradle[@]}" "-PformverSelfBootstrapDir=$run" prepareSelfVerification 2>&1 | tee "$run/bootstrap.log"

export FORMVER_SELF_CHECK_DIR="$run"
export Z3_EXE="$(<"$run/z3-path")"
export SILICON_PARALLEL_VERIFIERS="${SILICON_PARALLEL_VERIFIERS:-2}"
task=compileKotlin
if (( $# == 1 )); then
    export FORMVER_SELF_PROJECT="$1"
    if [[ $1 == :buildSrc ]]; then task=help; else task="$1:compileKotlin"; fi
fi
"${gradle[@]}" --no-build-cache --continue '-Dorg.gradle.jvmargs=-Xss30m -Xmx4g -XX:MaxMetaspaceSize=2g -Dfile.encoding=UTF-8' \
    "$task" 2>&1 | tee "$run/verification.log"
