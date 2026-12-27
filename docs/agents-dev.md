# The agent scripts

Use this reference for script controls, regeneration, persistent runners and
landing coverage. [Developing the plugin](developing.md#tests) owns test tiers,
fixture modes, source paths and local task selection.

`agent-scripts/` wraps the Gradle test tasks so the loop does not have to be
rediscovered from the build files each time. Nothing in the build depends on
them.

- `test.sh` — the generated compiler/locality fixture driver; see
  [fixture modes](developing.md#fixture-modes), [regeneration](#regenerating),
  and the `--vacuity` check in [soundness](soundness.md).
- `check-all.sh` — aggregate coverage; see [Landing](#landing).
  `--rerun` re-executes tests Gradle considers current.
- `gate-test.sh` — what the land gate runs on each candidate; see [Landing](#landing).
- `check-gradle-consumer.sh` — the [published-plugin consumer driver](developing.md#published-plugin-consumers).
- `check-docs.py` — links in Markdown, and citations of source files and their symbols, that match nothing in the checkout.
- `check-testdata.sh` — missing runnable roots, golden files outside discovery,
  golden files with no source, empty goldens and unstable identity hashes.

`test.sh` and `check-all.sh` take `--help`, and need `python3` on PATH because
the test results they report from are XML; `check-testdata.sh` needs nothing but
a checkout.

## Handwritten tiers

See [Tiers and local selection](developing.md#tiers-and-local-selection) for
source sets and task commands.

Compiler handwritten tasks also expose `<task>RunnerSpec`. Run the generated
`build/test-runner/<task>/client run --spec build/test-runner/<task>/spec.properties`
from the compiler module directory to use a persistent JVM. Each tier has its own
slot; the fixture tasks share the `compiler` slot. The fixture driver selects
only fixture specs in every mode.

## Verification cache

Every mode of `test.sh` uses the shared success cache. Verification modes store
verified programs. Conversion-only runs store the fixtures that passed and skip a
fixture whose [inputs](viper-outcome-cache.md#conversion-results) are unchanged. See the outcome cache note for
[store selection](viper-outcome-cache.md#store),
[cold-run controls](viper-outcome-cache.md#forcing-a-cold-run),
[reporting](viper-outcome-cache.md#reporting) and
[key inputs](viper-outcome-cache.md#key). A verification run also checks
goldens on hits.

## Declaration timings

`./agent-scripts/test.sh --verify --cold --timings /absolute/report/directory <pattern>`
records verification attempts outside goldens. Use an empty directory for each run.
Each attempt writes a separate TSV with source file, declaration label, source
start offset, outcome, elapsed seconds, effective timeout seconds and cache status.
The offset distinguishes overloads. Outcomes are `verified`, `failed`, `timeout`,
`invalid` or `error`; a failed negative fixture still passes its golden test.
Cache status is `off`, `miss`, `hit` or `unavailable`, listed in program order.

The elapsed interval encloses the same declaration group as `VerificationProgress`:
its main program and any selected lambda programs, including frontend work and
cache lookup. Queue wait and verifier construction are outside the interval.
Groups retain their full proof context. Counterexample fixtures include their
ordinary-mode checks in elapsed time; cache statuses describe the main passes.
A group's timeout applies separately to each program. Only declarations selected for verification produce rows;
conversion-only and skipped declarations produce none. The environment variable
`SNAKT_VERIFICATION_TIMINGS` also enables reporting directly from Gradle.

## Landing

`gate-test.sh` runs `check-testdata.sh`, detekt, `apiCheck`, handwritten unit and small
integration tiers, compiler `untilConversion` and locality fixture tests. Conversion
mode checks the per-declaration assumptions of each `.trust.txt`; its summary line
and which declarations it lists depend on verification outcomes and are checked
only when verifying. The gate takes a conversion pass from the shared cache when
the same code has converted the same fixture and goldens, and repeats a
[sample](viper-outcome-cache.md#the-land-gate) of those. It also reads and writes the
[build cache](#shared-gradle-daemons) that sessions use, so it takes compiled classes and handwritten
test results from there. Running `agent-scripts/test.sh` without a pattern, and the handwritten tests with
`-Pkotlin.incremental=false`, on the commit to land, rebased on `main`, therefore makes its gate run
cheap. `gate-test.sh` verifies a
compiler fixture only when a file under `testData/diagnostics` or
`testData/programs` with that test's stem differs from `origin/HEAD`'s merge base, using the shared outcome cache with the cold sample. A
change whose goldens do not move gets no additional fixture verification.

Before landing a change that can alter verification without changing a golden
(the Viper module, compiler test-fixtures, Silicon or Z3 versions, outcome cache,
Gradle plugin, publishing or shading), run verification covering the affected
boundary and name the command and result in the commit message. Use
`agent-scripts/test.sh --verify <pattern>` for affected fixtures,
`agent-scripts/check-gradle-consumer.sh` for packaging, or
`agent-scripts/check-all.sh` for comprehensive coverage.

Root `./gradlew check` runs detekt, `apiCheck` and module checks. Compiler `check`
aggregates handwritten tiers, full fixture verification and conversion.
`check-all.sh` adds the published-plugin consumers, pre-commit and
structural checks. The GitHub Actions workflow `.github/workflows/gradle.yml`
runs `apiCheck`, the locality tests and compiler fixture verification on every
push and pull request to `main`. Nothing runs the published-plugin consumer
check automatically; run `check-all.sh --rerun` (the root `test.sh`, which
runs it without the outcome cache) when a change needs that coverage. Keep published-plugin and other end-to-end checks in
`check-all.sh`; gate selection stays at unit, small integration, conversion and
changed-fixture verification boundaries.

## Stale trust goldens

When a verify-mode trust golden (`*.trust.txt`) is stale, check whether the
changed assumption reflects a SnaKt regression before regenerating.
Regenerating a trust golden, such as `stdlib_member_specs.trust.txt`, can hide
a lost trust entry, such as `snapshot iterator`; compare the entry lists before
and after.

## Gate measurements

`gate-test.sh` prints its fresh external artifact directory. Set
`SNAKT_GATE_ARTIFACTS` to an existing external parent directory to choose its location.
`gate_measure.py` emits command, cwd, monotonic elapsed nanoseconds and shell exit
status as JSON on stderr and in per-boundary JSON files. Gate totals enclose the
checks. `check-gradle-consumer.sh` records each of its Gradle boundaries the same way,
expected failures included, into `SNAKT_GATE_ARTIFACTS` when that is set.
Provenance files record candidate, dirty state, tool versions, build configuration
and relevant environment. `cache/` holds the existing raw verification cache reports;
`declarations/` holds [declaration timings](#declaration-timings), unless
`SNAKT_VERIFICATION_TIMINGS` selects another location. These reports come from the
test harness; consumer compilation does not emit them. Up-to-date tasks produce
no verification attempts. Gradle command records carry cache sampling and daemon flags.

## Shared build slot

The POSIX `gradlew` uses `SNAKT_BUILD_SLOT` (an executable path or command name), or looks for
`bots-build-job` on `PATH` when the variable is unset. If neither is present, Gradle and the kept JVMs run
without admission. An invalid override or a helper failure fails the operation. The gate and interactive
shells need the helper on their respective paths and must use the same pool.

The helper has two commands:

- `run -- COMMAND [ARG…]` waits for the slot, runs the command with inherited streams, forwards cancellation
  and returns its status after its descendants exit. `gradlew` uses it before starting Java, including for
  cache hits and consumer builds. It selects single-use Gradle and in-process Kotlin compilation so a daemon
  cannot outlive the slot.
- `lease` waits for the same slot and writes `READY` and a newline to stdout. Closing stdin cancels the wait
  or releases the slot; the helper must then exit successfully. The kept server owns the pipe through request
  cleanup, even when the client disconnects. A helper that dies during a run takes the server down too.

Regenerate a `RunnerSpec` after changing the helper: the generated client uses the absolute path recorded in
its spec, which also determines whether it can reuse the JVM. Servers without that entry do not discover a
helper themselves, so the runner's integration tests stay inside Gradle's admission. Do not wrap a whole
script in `run`: its Gradle and server requests would wait for the slot it holds.

With admission, the wrapper defaults to four Gradle workers, four processors visible to Java and two
concurrent declaration jobs. These are parallelism settings, not CPU or memory quotas. To limit retained
heaps and solver pools, at most four managed JVMs per runner state root stay warm, for up to five idle
minutes. Others finish their request and retire without waiting for space.

## Shared Gradle daemons

Sessions with the same Gradle user home share a Gradle daemon registry and cache.
Sharing is fine, but `./gradlew --stop` stops every session's daemons, including
single-use `--no-daemon` builds. For throwaway measurements, use `--no-daemon` or your
own `GRADLE_USER_HOME`; never run `--stop`.

The land gate runs with a `GRADLE_USER_HOME` of its own and names the sessions' Gradle caches in
`GRADLE_RO_DEP_CACHE`. `gate-test.sh` passes the build cache in there as the Gradle property
`formver.buildCacheDirectory`, which `settings.gradle.kts` reads.

The gate and `test.sh` runs without a pattern compile Kotlin with `-Pkotlin.incremental=false`; other
builds compile incrementally. The setting is an input of the compile tasks, so the gate never takes
classes from an incremental build. Those can order a class's members differently, which changes the
jars that [conversion results](viper-outcome-cache.md#conversion-results) are keyed on.

## Exit codes

`check-all.sh` reports each of its four checks as passed, failed or skipped.
Exit 0 means success, 1 means failure, and 2 means a check did not run. For a
skip, resolve the missing prerequisite and run again; the command's promised
coverage is incomplete.

## The kept test JVM

`test.sh` does not run the Gradle test tasks. Gradle compiles and, through each
task's `RunnerSpec` task, writes what the task would run; the persistent runner
of `formver.test-runner` then runs it in a JVM that the next run reuses. The
compiler libraries and Silicon stay loaded between runs. The project's classes
and tests stay loaded while their content and mode properties, such as test
mode and `--update-goldens`, are unchanged. A change to either closes what the
loader registered with `Lifetime` (in the bridge) and loads anew. Cache, timing
and assertion-dump destinations do not invalidate the loader or the Gradle
runner spec when using `test.sh`. The verifier pool matches backends and their
Z3 processes on verifier configuration, including the cache report destination.
Changes to server startup inputs start a new JVM; `Client` in
`formver.test-runner` lists what that covers. `testRunnerEnvironment` in
`buildSrc` lists the forwarded shell variables. They include the agent session's
identity variables, by which a host can tell whose server is left when the session ends. Report destinations apply only
to the request.

There is one JVM per runner slot per checkout, and it exits after idling for the
time `registerTestRunnerSpec` in `buildSrc` gives it. It serves one request at a time, so concurrent `test.sh` runs in one
checkout queue. It finishes a request whose `test.sh` was interrupted: run `test.sh --stop` after interrupting a
`--update-goldens` run, because that run otherwise keeps writing goldens. `--fresh-jvm` starts a new
one for a run, `--stop` stops this checkout's, and `SNAKT_TEST_RUNNER=off` runs
the Gradle test tasks instead.

## Recovering the diff

Gradle's cross-JVM result serialization strips the expected/actual values off a
golden-file assertion before they reach the console.
`DumpAssertionDiffExtension`, registered on the compiler-plugin test classpath
by `formver.compiler-plugin/test-resources/`, catches them inside the test JVM
instead. It is registered for every run and stays inert unless given a dump
destination. `test.sh` chooses one; set `SNAKT_TEST_DUMP_DIR` to override it.
The locality module has no test fixtures on its classpath, so `test.sh` prints
its first failure from the JUnit XML instead.

Only golden-file assertions carry values to recover. For a thrown exception
`test.sh` prints the failure from the JUnit XML.

Diffs are printed with source-position offsets replaced by `(_,_)`, so a method
that only moved because of an edit earlier in the file drops out.

## Patterns

`GenerateTestsKt` capitalizes a testData file's stem and turns dashes into
underscores to form the method name, so `assign_local.kt` backs
`testAssign_local` and `non-local-returns.kt` backs `testNon_local_returns`.
Gradle's `--tests` filter is case-sensitive, and the scripts convert for you.

## Regenerating

`--update-goldens` runs the full pipeline, including Silicon, regenerates, and
then prints what each golden now says. It is a separate mode, mutually exclusive
with `--verify`, `--verify-changed` and `--vacuity`; it does not modify the default
conversion-only mode. See the mode-to-task mapping in
[`agent-scripts/test.sh`](../agent-scripts/test.sh).

Full-pipeline regeneration records whatever the run produced, except a change in
a function's verification outcome.

A function's outcome is failed when a verifier diagnostic lies inside it,
skipped when it carries `VERIFICATION_SKIPPED`, `UNSUPPORTED_FEATURE` or
`INTERNAL_ERROR`, and clean otherwise; clean
covers both verified and not selected for verification. The expected outcome is
read from the markers the `.kt` already has. When any function's outcome
differs, the test writes no golden at all and fails with
`OutcomeChangeRefused`, naming each function and quoting the new diagnostics;
`test.sh` lists these under "not regenerated" and exits 1. A failure that
starts verifying is a change too: a negative test that stops failing has lost
what it tests. The check is `VerificationOutcomes` in
`formver.compiler-plugin/test-fixtures/org/jetbrains/kotlin/formver/plugin/services/`.

`--update-goldens --record-outcomes <pattern>` lets outcomes change, for the
one test that is meant to record a new failure, skip or fix. It takes a pattern
so that it covers only that test, and prints the marker changes uncut.
