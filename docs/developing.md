# Developing the plugin

The stages of the plugin and the files that own them: [Architecture](architecture.md).
Install the Silicon build that SnaKt needs before you run Gradle:
[Installing a fork build](publish-silicon.md#installing-a-fork-build). Publishing a new
one: [Publishing Silicon](publish-silicon.md).

## Ownership

SPECIFICATIONS.md, under Ownership, describes what `@Unique`, `@Borrowed` and
`@Manual` mean to users and which constructs are rejected. A function with a
uniqueness or locality error, or with a rejected ownership construct
(`UNSUPPORTED_OWNERSHIP`), is converted but not verified, and reports
`VERIFICATION_SKIPPED`. A `var` write or array store through a local holding a
shared constructor result is dropped and reports `UNTRACKED_WRITE`, unless the program also reads that `var` on a
shared object, or reads an element of a shared array of that class or searches one.

## Running the verifier on itself

Run `agent-scripts/verify-self.sh` to verify the production Kotlin in this checkout, including
`buildSrc` and generated sources. It builds the compiler plugin first, provisions Z3 as the
verification tests do, then recompiles the production `compileKotlin` tasks with that plugin.
It uses the default checks and bundled specifications. It does not publish to Maven, verify
Java or tests, or change which checks run in an ordinary build.

To investigate one module, pass its Gradle project path, for example
`agent-scripts/verify-self.sh :formver.compiler-plugin:uniqueness`. Only that project's
Kotlin is checked; its dependencies compile normally. Use `:buildSrc` for the build logic.

A run reuses the stored proof of each program whose text and verifier are unchanged and prints how many it reused;
pass `--cold` before the module to verify every program. See the
[outcome cache](viper-outcome-cache.md#artifact-digests) for what a stored proof depends on.

The command prints the directory containing the Gradle logs and per-compilation declaration
and trust reports. A compiler or verifier error fails the command. A successful compilation
can still report unsupported declarations as warnings; see the
[declaration report](configuration.md#declaration-reports) for what was verified.

## Production Kotlin input evidence

Run `agent-scripts/capture-kotlin-inputs.sh` to compare the sources of the
production JVM `compileKotlin` tasks, including build logic in `buildSrc`, with
the files seen by Kotlin FIR. The command stages its recorder and expected task
IDs during bootstrap, then runs the Kotlin tasks serially with the PSI parser.
The printed run directory contains the raw manifests and, on success,
`reconciled.json` and `census.tsv`.

The reconciled inventory lists one row per file, including generated files,
using slash-separated checkout-relative paths and SHA-256 digests of the raw bytes. The checker
also compares the text in the parsed syntax tree with the file after removing a
leading UTF-8 BOM and normalizing line endings to LF. A task without Kotlin
sources needs an explicit `confirmed-empty` record. Sources outside the checkout
and missing or inconsistent evidence fail the command.

A standalone Kotlin PSI pass reads the reconciled input identities and checks
that the bytes still match before parsing. Its census includes one `FILE` row
for every input, even a file with no executable regions. A row key consists of
compilation ID, logical root ID, relative path, raw SHA-256, region kind,
normalized half-open UTF-16 span, and the zero-based occurrence of that
kind and span in PSI traversal order. A parent reference uses
`kind:start:end:discriminator` in the same file identity. It names the nearest
enclosing region anchor in the syntax tree (the outer region when anchors
share a node), or the `FILE` row. `const val` initializers and annotation
parameter defaults do not create runtime regions. Construction is recorded at
runtime declarations, not at their `expect` signatures. The census records no
proof outcomes or lowering links. The command does not run Formver checks or the verifier.
Java-only tasks, Gradle script evaluation, tests, and test fixtures are outside
this inventory.

## Tests

Choose a tier by the boundary under test; choose a fixture mode by the work
needed on that boundary. Tier and mode are independent: both small feature
fixtures and complete programs support conversion and verification.

### Tiers and local selection

| Boundary | Source home | Local entry point |
|:---------|:------------|:------------------|
| Unit: in-process logic with controlled dependencies | Compiler, core and uniqueness `test/unit` | `:formver.compiler-plugin:unitTest`, `:formver.compiler-plugin:core:unitTest`, `:formver.compiler-plugin:uniqueness:unitTest` |
| Integration: compiler/PSI services, Silicon protocol, runner processes | Compiler and runner `test/integration` | `:formver.compiler-plugin:integrationTest`, `:formver.test-runner:integrationTest` |
| Feature fixtures: one language, ownership, specification or library feature | Compiler `testData/diagnostics/` | `agent-scripts/test.sh <pattern>` |
| Programs: complete algorithms | Compiler `testData/programs/` | `agent-scripts/test.sh <pattern>` |
| Published-plugin consumers: packaging and application in independent Gradle builds | Gradle plugin `testData/consumer/` | `agent-scripts/check-gradle-consumer.sh` |

Prefix task paths with `./gradlew`. Handwritten tasks accept
`--tests '<class or method pattern>'`, `--test-dry-run` for discovery and
`--rerun`. Integration provisions Z3 for Silicon checks. Core, uniqueness and runner `:test` tasks execute their
module's complete handwritten tier.

Use the smallest relevant local entry point. For fixture changes, start with
conversion, then verify the affected fixture. Aggregate selection and the
requirement for changes without golden diffs are owned by
[Landing](agents-dev.md#landing).

### Fixture modes

We use the test framework built for kotlinc. A runnable fixture is a `.kt`
file in the [fixture layout](#fixture-layout), annotated with expected diagnostics,
alongside golden files holding the diagnostic text:

- `.fir.diag.txt` — the conversion diagnostics.
- `.viper.txt` — the generated Viper code.
- `.viper.diag.txt` — verification diagnostics. Present only where verification
  reported something.
- `.trust.txt` — the trust report of the verified declarations, for fixtures
  with the `TRUST_REPORT` directive. Conversion mode checks the trusted
  assumptions of each declaration it lists; verification also checks which
  declarations it lists.

GitHub collapses generated `.viper.txt` diffs by default; expand one in the pull
request to inspect the Viper. Diagnostic and trust diffs remain visible, and the
golden checks use all of these files.

`compileTestKotlin` runs `generateTests` to discover fixtures in `testData` and
write runners to `build/generated/test-gen`. Handwritten tiers have separate
tasks and discovery roots.

The pipeline splits into conversion (uniqueness checking, conversion, purity
checking, Viper consistency checking) and verification:

| Fixture driver | Compiler task | Conversion | Verification |
|:---------------|:--------------|:-----------|:-------------|
| `agent-scripts/test.sh [pattern]` | `:formver.compiler-plugin:untilConversion` | selected fixtures | never |
| `agent-scripts/test.sh --verify [pattern]` | `:formver.compiler-plugin:test` | selected fixtures | selected fixtures |
| `agent-scripts/test.sh --verify-changed [pattern]` | `:formver.compiler-plugin:update` | selected fixtures | where conversion changed |

Without a pattern, selection covers all generated fixtures. A pattern matches
generated test names; even if you pass a path, the driver uses only the basename.
For example, `agent-scripts/test.sh --verify loop_termination_measures` selects
the termination fixture. Give new compiler fixtures distinct basenames so they
can be selected individually. These modes check goldens; they do not regenerate
them. The driver also selects locality fixtures, which have no verification stage.

For regeneration and its outcome-change safeguard, see
[Regenerating](agents-dev.md#regenerating).
Regeneration writes golden files and diagnostic markers into the `.kt`, which a
new test needs.

For shared verification caching and cold runs, see
[the agent script cache controls](agents-dev.md#verification-cache).

### Fixture layout

Under `formver.compiler-plugin/testData/`:

| Path | Boundary |
|:-----|:---------|
| `diagnostics/language/<feature>/` | Small language/conversion examples |
| [`diagnostics/language/classes/<subject>/`](../formver.compiler-plugin/testData/diagnostics/language/classes/) | Class fixtures by subject, such as constructors, laws and observers |
| `diagnostics/ownership/<feature>/` | Ownership checker examples |
| `diagnostics/specifications/<feature>/` | Specification examples, including `external/` bindings and loading |
| `diagnostics/stdlib/<API>/` | Small standard-library API examples |
| `programs/algorithms/<algorithm>/` | Complete algorithms and their negative variants |
| `support/libraries/` | Helper library inputs, including correspondence-check inputs |
| `support/specifications/` | Helper external specification inputs |

Fixtures are written for this repository. Sources copied or ported from another
project, and notes and results about verifying a specific project, belong in that
project's `verified-<project>` repository, not here.

`GenerateTests.kt` discovers only `diagnostics/` and `programs/`, recursively.
Keep each runnable source and its goldens together. Keep existing subject groups
intact; classify a fixture by its boundary as a whole. Helper inputs are resolved
by explicit directives or auxiliary checks and have no generated fixture runner.
Choose handwritten tasks from [Tiers and local selection](#tiers-and-local-selection).

### Call forms

The fixtures in `diagnostics/language/call_forms/` form a table. Each object is a row, a form of call or access from
[Code paths for calls and accesses](architecture.md#code-paths-for-calls-and-accesses). Each one-line member is a cell, in
this order:

| Cell | Contents |
|:-----|:---------|
| `verifies` | A true claim, which verifies |
| `conditional` | The operand is one of two objects |
| `borrowed` | The operand is `@Borrowed`, and the callee may keep it |
| `moved` | A later operand moves the operand's object to another owner |
| `nullPlatform` | The operand has a platform type and is null |
| `kept` | The caller uses an owned operand that the callee may have kept |

Every cell but `verifies` makes a claim that is false when the program runs, or uses the form in a way that is rejected.
These cells do not exist:

| Row | Without | Reason |
|:----|:--------|:-------|
| `Checks` | `moved` | `require` and `check` take a Boolean, and `error` has one operand |
| `RangeLoop` | `borrowed`, `moved`, `kept` | The bounds are integers |
| `PropertyRead`, `CallableReference`, `SamConversion`, `SuperinterfaceDelegate` | `moved` | There is one operand |
| `OnlyRunsArgumentCall` | `moved`, `nullPlatform` | The one operand is a lambda literal |
| `PureCall` | `kept` | The result is a value; `PureCallWithoutBody` returns an object |
| `ClassLaw` | `borrowed`, `moved`, `kept` | A law does not run |

### Published-plugin consumers

`formver.gradle-plugin/testData/consumer/` contains independent Gradle projects:

- `external-specifications-jvm/`: stand-in and verified library modules, external
  and bundled spec callers, trust reporting, spec erasure, and rejection of spec
  references, missing bindings, contradictory specs and false claims. Optional
  source sets and spec files select negative variants. A rebuild followed by a
  spec-only edit checks caller invalidation.
- `production-batch/`: the small `language/soundness/file_batch.kt` fixture through
  the production registrar, with positive and negative variants in declaration,
  one-worker, two-worker and default modes. The driver compares diagnostics and
  checks suppression, declaration ownership and independent proof contexts.
- `bundled-specifications-multiplatform/`: common, JVM and JVM-test callers of
  bundled collection specs, compiled with explicit API mode, extra warnings and
  warnings as errors; compiled output is checked for spec leakage.

- `separate-verification/`: annotated common code that a build without SnaKt compiles with an older Kotlin and runs as
  a native program, and that a second build verifies; see [Adopting Jormungandr](adoption.md).

`agent-scripts/check-gradle-consumer.sh` publishes to a private Maven repository,
then copies each project into isolated temporary storage. Settings and build
scripts read the repository from `-Dformver.repo`. The driver supplies the daemon
JVM criteria and uses the repository wrapper. In-process Kotlin compilation in
fixture `gradle.properties` passes this run's Z3 environment to the plugin.
The driver derives positive BFS and negative successor-scan sources from the
`testData/programs/algorithms/bfs/` program fixtures, strips diagnostic markup, and
edits only the scratch copy for caller invalidation. Assertions and expected diagnostic locations
stay in the driver. These consumer sources have no generated fixture runners or
goldens.

Run `./agent-scripts/check-gradle-consumer.sh` for this end-to-end boundary. It
needs network access for dependencies and an executable Z3: `Z3_EXE`, `z3` on
PATH, or the copy provisioned by verification tasks under the Gradle user home.

### Verification timeout

The test facade verifies each declaration with the plugin's default verification
timeout, described in [Timeouts](configuration.md#timeouts). A test that runs
out of time reports `VERIFICATION_TIMEOUT`, which counts as a failed outcome when
goldens are regenerated.

### Negative tests

A test whose functions verify also holds functions that must fail, in the same
file and over the same classes:

- A sibling that breaks one thing the verified function relies on, such as
  writing through a shared root instead of an owned one.
- Vacuity probes inside positive impure functions: put `refute(false)` after
  the specification blocks when there is a precondition, at the end of every
  loop body, and after the last loop. An unreachable point or inconsistent
  assumptions make the probe fail; success is a reachability check in the
  verifier's state, not a proof of concrete execution. A probe after an `if`
  or `when` covers only the paths that reach it, so a dead branch needs a probe
  of its own. The builtin's public contract is in
  `formver.annotations/src/org/jetbrains/kotlin/formver/plugin/Builtins.kt`.
  `./agent-scripts/test.sh --vacuity` adds the entry and exit probes of every
  method itself; `docs/soundness.md` describes the check and the `// VACUOUS:`
  mark of a context that is contradictory on purpose.

### Directives

Test files support directives that control how they run, written as `// NAME` at
the top of the file. `FULL_JDK` and `WITH_STDLIB` come from the Kotlin test
framework; ours are declared in `FormVerDirectives`, in
`formver.compiler-plugin/test-fixtures/org/jetbrains/kotlin/formver/plugin/services/ExtensionRegistrarConfigurator.kt`.

Every test compiles against the full JDK and the standard library, and loads the bundled specifications of
`formver.compiler-plugin/plugin/resources`, as the plugin does for every compilation. `PROBE_BUNDLED_SPECS` treats the
bundle as user-supplied. A test records diagnostics in a specification file only when it names that file with
`EXTERNAL_SPEC`.

Which checks run:

Locality and uniqueness checking run in every mode that converts.

- `NEVER_VALIDATE` — convert but do not verify. Consistency checking still runs.
  This is how a test that is not meant to reach the verifier says so.
- `UNIQUE_CHECK_ONLY` — locality and uniqueness checking only. No conversion.
- `LOCALITY_CHECK_ONLY` — locality checking alone, uniqueness off. No conversion.
- `FULL_FILE_VERIFICATION` — convert and verify from the file checker, as Gradle builds do by default, instead of at
  each declaration. A class is then converted before the checkers reach its members.
- `ALWAYS_VALIDATE` — verify every target. Verification is already the default,
  so this changes nothing on its own; it earns its place by overriding the two
  `*_CHECK_ONLY` directives above.
- `OVERFLOW_CHECKS_ALL` — check executable integer operations for overflow, as `overflow_checks=all` does.
- `EXCEPTION_FREE_BY_DEFAULT` — check every function without a `throwsOnlyIf` block as exception-free.
- `VERIFY_ONLY: <glob>` — verify only the files that match, as the `verify_only` option does.

What the diagnostic contains:

- `FULL_VIPER_DUMP` — the whole Viper program.
- `RENDER_PREDICATES` — class predicates. Cannot be combined with the above.
- `DUMP_UNIQUENESS_CFG` — the control-flow graph with flow information.
- `DIAGNOSTIC_KINDS` — the kind of each diagnostic, such as `INTEGER_OVERFLOW`, instead of its message. Put it in every
  new fixture that reports a diagnostic, unless the message is what the fixture tests, so that rewording a message
  leaves the golden alone.
- `COUNTEREXAMPLES` — the verifier's counterexample, for a failure whose values are uniquely determined.
- `TRUST_REPORT` — compare the trust report with the `.trust.txt` golden.

What else is compiled:

- `EXTERNAL_SPEC: <path>` — analyse the file at this path, relative to the repository root, as an external
  specification.
- `EXTERNAL_TEST_LIBRARY: <path>` — compile against the helper library at this path.

And `REPLACE_STDLIB_EXTENSIONS` substitutes stdlib functions such as `run` with
versions whose bodies the plugin can see.

## Checks

For aggregate `check` and gate task selection, see
[Landing](agents-dev.md#landing).

A separate CI workflow runs `pre-commit`; install the hook locally with
`pre-commit install`. Besides the formatting hooks it runs three checks that need
no build: one over the testData tree, one over the references in Markdown files, and the tests for the repository's own
scripts.
