#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
# shellcheck source=agent-scripts/lib.sh
source agent-scripts/lib.sh

cold=0
if [[ ${1:-} == --cold ]]; then
    cold=1
    shift
fi
if (( $# > 1 )); then
    printf 'Expected at most one Gradle project path; received %d arguments.\n' "$#" >&2
    exit 2
fi
if (( $# == 1 )) && [[ ! $1 =~ ^(:[a-zA-Z0-9._-]+)+$ ]]; then
    printf 'Invalid Gradle project path: %q\n' "$1" >&2
    exit 2
fi

unset FORMVER_INPUTS_DIR FORMVER_SELF_CHECK_DIR FORMVER_SELF_PROJECT FORMVER_SELF_CACHE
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
store="$(verification_cache_store)"
if (( ! cold )) && [[ $store != off ]]; then
    need_python3
    python3 agent-scripts/verification_cache.py prune "$store"
    FORMVER_SELF_CACHE="$(cd "$store" && pwd)"
    export FORMVER_SELF_CACHE
    mkdir "$run/cache"
fi
task=compileKotlin
if (( $# == 1 )); then
    export FORMVER_SELF_PROJECT="$1"
    if [[ $1 == :buildSrc ]]; then task=help; else task="$1:compileKotlin"; fi
fi
status=0
"${gradle[@]}" --no-build-cache --continue '-Dorg.gradle.jvmargs=-Xss30m -Xmx4g -XX:MaxMetaspaceSize=2g -Dfile.encoding=UTF-8' \
    "$task" 2>&1 | tee "$run/verification.log" || status=$?
if [[ -n ${FORMVER_SELF_CACHE:-} ]]; then
    python3 agent-scripts/verification_cache.py summary "$run/cache"
else
    echo "Verification: cache off"
fi
exit "$status"
