# Configuring Jormungandr

Use this reference when selecting compiler checks or translating a Gradle setting
into a `kotlinc` option. For specification syntax, see
[Writing specifications](../SPECIFICATIONS.md).

## Gradle and command-line options

Put Gradle settings in `formver { ... }`. With `kotlinc`, pass each setting as
`-P plugin:org.jetbrains.kotlin.formver:OPTION=VALUE`.

| Gradle setting | Compiler option | Values and purpose |
|:--|:--|:--|
| `logLevel("full_viper_dump")` | `log_level` | `only_warnings`, `short_viper_dump`, `full_viper_dump`; controls generated Viper diagnostics. |
| `errorStyle("both")` | `error_style` | `user_friendly`, `original_viper`, `both`; selects the rendering of proof failures. |
| `conversionTargetsSelection("all_targets")` | `conversion_targets_selection` | `no_targets`, `all_targets`; selects Viper conversion. |
| `verificationTargetsSelection("no_targets")` | `verification_targets_selection` | `no_targets`, `all_targets`; selects backend verification. |
| `counterexamples(true)` | `counterexamples` | `true`, `false`; requests [counterexample models](../SPECIFICATIONS.md#counterexamples). |
| `verificationTimeout(60)` | `verification_timeout` | Nonnegative integer seconds; see [Timeouts](#timeouts). |
| `verificationWorkers(2)` | `verification_workers` | Nonnegative integer worker count; see [File-batch verification](#file-batch-verification). |
| `verificationCacheDirectory("build/verification-cache")` | `verification_cache_directory` | Nonblank directory path; see [Verification cache](#verification-cache). |
| Not exposed | `verification_cache_report` | Nonblank directory path; see [Verification cache](#verification-cache). |
| `dumpUniquenessCFG(true)` | `dump_uniqueness_cfg` | `true`, `false`; dumps the uniqueness control-flow graph with flow information. |
| `exceptionFreeByDefault(true)` | `exception_free_by_default` | `true`, `false`; see [Exception freedom](#exception-freedom). |
| `overflowChecks("all")` | `overflow_checks` | `bounded`, `all`; see [Overflow checks](#overflow-checks). |
| `verifyOnly("**/ledger/*.kt")` | `verify_only` | Glob pattern; see [Selecting files](#selecting-files). |
| `externalSpec("specs/Library.kt")` | `external_spec` | Existing `.kt` source file; see [External specification inputs](#external-specification-inputs). |
| Managed by the Gradle plugin | `trust_report` | Nonblank output file path; see [Trust reports](#trust-reports). |
| Not exposed | `declaration_report` | Nonblank output file path; see [Declaration reports](#declaration-reports). |

The option registry and parsers are
[`FormalVerificationCommandLineProcessor`](../formver.compiler-plugin/cli/src/org/jetbrains/kotlin/formver/cli/FormalVerificationCommandLineProcessor.kt).
The Gradle API is
[`FormVerExtension`](../formver.gradle-plugin/src/org/jetbrains/kotlin/formver/gradle/FormVerExtension.kt);
[`FormVerGradleSubplugin`](../formver.gradle-plugin/src/org/jetbrains/kotlin/formver/gradle/FormVerSubplugin.kt)
translates those settings and resolves paths. Boolean option values are lowercase.
`external_spec` and `verify_only` accept repeated occurrences.

## Selecting checks

By default, application declarations are selected for conversion and verification.
To inspect conversion without invoking the verifier:

```kotlin
formver {
    verificationTargetsSelection("no_targets")
    logLevel("full_viper_dump")
}
```

The corresponding compiler options are:

```sh
-P plugin:org.jetbrains.kotlin.formver:verification_targets_selection=no_targets \
-P plugin:org.jetbrains.kotlin.formver:log_level=full_viper_dump
```

Conversion diagnostics and generated Viper are evidence about translation, not a
proof that the Kotlin program satisfies its specifications. External-specification
contradiction checks also require verification to be selected. Declaration-level
selection and unsupported constructs are described under
[Verification control](../SPECIFICATIONS.md#verification-control).

### Selecting files

`verifyOnly` limits verification to the source files that match at least one of its patterns, so that a large module
can start with a few files:

```kotlin
formver {
    verifyOnly("**/ledger/Account.kt", "**/pricing/*.kt")
}
```

A pattern is a [glob](https://docs.oracle.com/javase/8/docs/api/java/nio/file/FileSystem.html#getPathMatcher-java.lang.String-)
over the whole path of a file; `**` crosses directories. Without patterns, every file is selected.

A declaration in a file that is not selected is treated as `@NeverConvert`
([Verification control](../SPECIFICATIONS.md#verification-control)): Jormungandr proves nothing about it, and selected code
relies on its contract. The trust report lists the declarations of such files that a verified declaration relies on. The
body of a `@Pure` function there is unknown. Checks of how annotations are written still apply to every file.

A compilation in which a pattern matches no file, such as that of the tests, logs the pattern at INFO. The summary that
Gradle prints after each compilation gives the number of verified declarations.

To disable Viper conversion, set both selections to `no_targets`. Selecting
verification while disabling conversion is an invalid configuration; the invariant
is enforced by
[`PluginConfiguration`](../formver.common/src/org/jetbrains/kotlin/formver/common/PluginConfiguration.kt).

## Diagnostics and progress

Viper dumps are compiler INFO messages. Run Gradle with `--info` to see them.
The default log level is `only_warnings`; the default error style is
`user_friendly`. Diagnostic meanings are described under
[Diagnostics](../SPECIFICATIONS.md#diagnostics).

The compiler drops warnings from a compilation that has errors, including warnings
about unverified declarations. The Gradle plugin passes `-Xreport-all-warnings`;
pass it explicitly when invoking `kotlinc`.

The plugin logs the start and duration of each declaration's verification at INFO.
The compiler buffers these messages until it reports diagnostics, so they identify
slow declarations after completion rather than providing live progress.

## File-batch verification

`verification_workers` defaults to 0 for direct compiler use and 2 in Gradle. Zero
uses declaration-level checking. A positive count selects full-file traversal
and bounds the number of workers per file. Use it only when the host guarantees
that the file callback sees the complete file before descendant checks; PSI
availability or K2 support alone does not establish that capability. In Gradle,
set `verificationWorkers(0)` to select declaration-level checking explicitly.

Each verification program retains an independent proof context, timeout and
cache decision; batching does not combine proofs. Results and diagnostics are
replayed on the checker thread in submission order, independently of worker
completion order. A file's programs are verified in batches of at most 16, so
that the programs of a large file are not all held in memory. Workers reuse
compatible backends and close them on option changes and before the batch returns. Interruption waits for in-flight work and
backend cleanup, so an unbounded verification may delay it indefinitely.

## Timeouts

`verification_timeout` bounds Silicon's verification of each declaration,
separately for each specified lambda. Its default is defined by
[`PluginConfiguration.DEFAULT_VERIFICATION_TIMEOUT_SECONDS`](../formver.common/src/org/jetbrains/kotlin/formver/common/PluginConfiguration.kt).
Zero disables the limit. A declaration that exhausts the limit gets
`VERIFICATION_TIMEOUT`, and verification continues with the next declaration.
The limit covers a single SMT query: Silicon stops waiting, and the plugin then
stops Silicon, which kills its Z3 processes.

With a nonzero `verification_timeout`, each query for an assertion also has a limit of its own,
[`SiliconFrontend.ASSERTION_LIMIT`](../formver.compiler-plugin/viper/src/org/jetbrains/kotlin/formver/viper/SiliconFrontend.kt).
An assertion that Z3 does not decide within it is reported as not established, like one that Z3 refutes, and the
rest of the declaration is still checked. The limit never makes a false claim verify. `refute` succeeds when its
condition is not established, so it also succeeds when Z3 reaches the limit.

The limit counts Z3 resource units, not time: a unit is a step of the solver, so the same program with the same Z3
gives the same outcome on a slow or busy machine. The constant is in Silicon's nominal milliseconds of
10,000 units each, and a query at the limit can take longer or shorter than that. Its value is above what every proof in
this repository's test suite needs: the most demanding one, `scanSuccessors` in
[`arraydeque_bfs.kt`](../formver.compiler-plugin/testData/programs/algorithms/bfs/arraydeque_bfs.kt), fails at 5,000 and
verifies at 7,500. A declaration with many undecided assertions can still exhaust `verification_timeout`. If a proof
needs more than the limit, state intermediate facts with `verify`, or set `verification_timeout` to 0, which removes
both limits.

## Verification cache

Omitting `verification_cache_directory` bypasses the persistent success cache.
Gradle resolves a configured directory relative to the project; direct compiler
invocations resolve relative paths from their working directory.

`verification_cache_report` names a directory that receives one file per cache event (hit, miss, stored,
unstorable or corrupt); it has no effect without `verification_cache_directory` and is not part of the cache key.

Treat the directory as trusted build state. Custom Silicon plugins and obligation
filters require bypassing the cache. Cache keys, hit checks and damaged-entry
handling are described in the [cache design](viper-outcome-cache.md).
The repository test driver's cache is configured separately; see
[test cache controls](agents-dev.md#verification-cache).

## Exception freedom

`exception_free_by_default` defaults to `false`. When set, every source function, property accessor and lambda without
a `throwsOnlyIf` condition must throw no exception, and a call that names it assumes it throws none. The covered declarations and the errors, which name
what raises each escaping exception, are defined in
[Exception freedom](../SPECIFICATIONS.md#exception-freedom). In a [declaration report](#declaration-reports), the
`verification_detail` of a failed program lists these error kinds, so a declaration that verifies apart from
exception freedom is one whose failures are all `EXCEPTION_FROM_*` or `EXCEPTION_IN_TRY`, and its
`exception_callees` name the callees whose calls raise them.

## Overflow checks

`overflow_checks` defaults to `bounded`, under which executable integer operations may overflow. `all` makes every
executable integer operation that does not wrap prove that its result is representable. The modes and the operations
they cover are defined in [Integer arithmetic](../SPECIFICATIONS.md#integer-arithmetic).

## External specification inputs

`externalSpec` accepts the path inputs supported by Gradle's `Project.files` and
may name several files in one call. Gradle tracks these files as compilation
inputs. With `kotlinc`, repeat the option for each file:

```sh
-P plugin:org.jetbrains.kotlin.formver:external_spec=specs/Library.kt \
-P plugin:org.jetbrains.kotlin.formver:external_spec=specs/OtherLibrary.kt
```

These are analysis-only sources. Their binding rules and trust boundary are in
[External specifications](../SPECIFICATIONS.md#external-specifications).

## Trust reports

The Gradle plugin writes a report for each platform compile task to
`build/formver/<task>/trust-report.txt` and prints its summary at the default
logging level. Metadata compilations do not write a report.

For direct compiler use, `trust_report` selects the output file. Without it, the
compiler reports the summary at INFO. A compilation replaces entries for the files
it compiles and retains other entries for incremental compilation. The report's
contents and interpretation are defined in
[The trust report](soundness.md#the-trust-report).

## Declaration reports

`declaration_report` makes a direct compiler invocation write a tab-separated
file with program outcomes for function and property accessor bodies,
standalone lambda programs, default value programs, and class programs. Class programs target selected
constructor, law, and inherited implementation obligations. A compilation
replaces the file. The first line names the columns:

| Column | Value |
|:--|:--|
| `file`, `line` | Source path and 1-based line where the declaration starts. |
| `declaration` | Fully qualified name, as in verification progress messages. |
| `program` | `body` for a function or accessor body, `class` for a class program, `lambdaN` for the declaration's N-th lambda program, numbered as in verification progress messages, `default.NAME` for the default value of its parameter `NAME`, after `constructorN.` for that of the N-th constructor of a class, or `initializer` for the initializer or delegate of a top-level property. Both numbers count from zero. |
| `conversion` | `converted`; `stopped` when an error prevented conversion from completing; `excluded` when the function is not converted by design: marked `@NeverConvert`, a specification, a law, or not selected. |
| `conversion_kind` | For `stopped`, the [`FailureKind`](../formver.common/src/org/jetbrains/kotlin/formver/common/Failure.kt) of the first conversion error. |
| `conversion_reason` | For `stopped`, that error's reason code, the name of the rule or reason its condition carries, or else the condition's type name; for `excluded`, `NEVER_CONVERT`, `SPEC_OF`, `LAW` or `NOT_SELECTED`. |
| `conversion_detail` | For `stopped`, that error's message. |
| `verification` | For a converted program: `verified`, `failed`, `timeout`, `error`, `skipped` when conversion found errors that prevent verification, or `not_selected`. |
| `verification_detail` | For `failed`, the `FailureKind` of each verification error, sorted and comma-separated; for `skipped`, the skip reason; for `error`, the reason and message. |
| `seconds` | Verification time of the program. |
| `exception_callees` | For `failed`, one entry per `EXCEPTION_FROM_UNSPECIFIED_CALL` or `EXCEPTION_FROM_THROWING_CALL` error whose call has a declared callee, sorted and comma-separated. An entry is `KIND:origin:callee`: the error's `FailureKind`; `source` when the callee is declared in the compiled sources, `library` when it is read from a compiled dependency; and the callee's fully qualified name, including its owning class or package, named as the error message names it (see [Exception freedom](../SPECIFICATIONS.md#exception-freedom)), such as `kotlin.Any.toString`. |
| `program_id` | Stable per-compilation identifier for the reporting slot. A source callable, standalone lambda, default value or top-level initializer uses its own region identity, and a class program uses the receiving class's syntax span. The progress label, lambda index and worker completion order are not part of the ID. |
| `target_region_id` | Census region targeted by the callable, standalone lambda, default value or top-level initializer conversion; blank for synthetic programs. |
| `inherited_candidate_region_ids` | Sorted comma-separated source implementation region IDs from the receiving class's selected inherited obligations. A candidate can appear in multiple classes' rows. |
| `direct_body_region_ids` | Sorted comma-separated region IDs with callable bodies in this emitted program. A link requires every body definition and refinement for that region in this program. A header without a body does not qualify. |
| `synthetic_program_reason` | `CLASS_OBLIGATION_BUNDLE` identifies a generated class proof container; its obligations need their own evidence. `DELEGATED_ACCESSOR` identifies a generated getter or setter with no source body. Its program ID is anchored to the property's `PROPERTY_DELEGATE` region and accessor direction, but reports no coverage of the delegate expression or any other source region. `CALLABLE_REFERENCE_ADAPTER` identifies a generated callback body anchored to the reference expression, with no source body of its own. |
| `contract_lambda_candidates`, `spec_only_lambdas` | Sorted comma-separated `region_id:PRECONDITION` or `region_id:POSTCONDITION` entries. A candidate is a directly supplied lambda of a leading contract call (after `exposes`, if present, in a lifted lambda), whose resolved JVM marker passes the bytecode non-invocation check. A spec-only link additionally requires lowering its own contract clauses and emitting all associated callable body definitions and refinements in this program. |
| `constructor_initializer_candidates`, `enclosing_constructor_links` | Sorted comma-separated `region_id:constructor_obligation_id` entries. Candidates name `init` blocks and property initializers reached by a class program's constructors, including opted-out constructors and source delegation. An enclosing link requires the exact initializer to be lowered into that constructor's emitted proof body. Each obligation ID is scoped to its `program_id` and identifies a primary constructor or the syntax span of a secondary constructor. |
| `primary_constructor_candidates`, `primary_constructor_links` | Sorted comma-separated `region_id:constructor_obligation_id` entries for `PRIMARY_CONSTRUCTOR` regions. Candidates follow resolved source constructor delegation, including from opted-out roots. A link identifies an unambiguous primary constructor lowered into the exact emitted constructor obligation in this row. |

The report always includes the identity and membership columns. They remain blank unless
`proof_checkout` (the census checkout root) and `proof_compilation` (the census
compilation ID) are supplied with `declaration_report`. Identity mode uses
compiler PSI (`-Xuse-fir-lt=false`) and is incompatible with `inputs_only`.
A region ID is the lowercase SHA-256 of the UTF-8 serialization
`census-region-v1<TAB>compilation<TAB>root<TAB>path<TAB>sha256<TAB>kind:start:end:discriminator`,
using the [source census](developing.md#production-kotlin-input-evidence) fields. The input digest
binds exact bytes; syntax spans count UTF-16 code units after BOM removal and
line-ending normalization.

Coverage requires establishing the applicable programs and their source
obligations independently of terminal report rows, including separately queued,
class-hosted and lifted programs. Terminal rows alone do not identify jobs that
never ran. Callable targets and inherited implementation candidates identify
required program–region pairs, including on stopped or excluded rows.
Reconcile each pair against an emitted `direct_body_region_ids` link **on that
program** and a terminal `verified`
outcome. Membership describes emission, so it can accompany a nonpassing
outcome. Missing links are unaccounted even if every reported program is green.
Class-hosted copies are separate obligations; a base method's own program does
not discharge them. A callee definition included as proof context does not
replace its own proof program.

For an initializer, require a candidate, matching enclosing link and terminal
`verified` outcome for **every** applicable `(program_id, constructor_obligation_id,
region_id)` triple. Require independently expected class programs and obligations,
including a declaring class's construction obligations where applicable: a subclass's
copy cannot fill a missing constructor proof. The row's terminal outcome applies to
all its emitted links; even a green row cannot fill a missing link for an opted-out
constructor. An initializer link gives no credit to constructor syntax, delegation
arguments or nested regions. A separately lowered lambda, local callable or accessor
needs its own callable evidence. This evidence covers only initializers lowered by
the constructor implementation; it supplies no evidence for other initializer or
builtin lowering. The class program of an enum also verifies the construction of its entries, for
which these columns have no candidates or links.

Apply the same per-obligation reconciliation to primary constructors using their
own columns. A primary constructor of an abstract class can link to a concrete
class's emitted obligation when that obligation lowers it by source delegation.
A primary constructor link supplies no evidence for supertype calls, delegation
arguments, default arguments, initializer regions or nested bodies.

For each applicable contract lambda obligation, require a matching candidate,
spec-only link and terminal `verified` outcome on its program row. A spec-only link accounts for the
contract lambda body, not the containing callable or any nested executable
region. The compiler resolves the marker to a JVM method whose bytecode only returns,
with an optional Kotlin parameter null check. Preconditions constrain the body
proof and postconditions are obligations of it. Empty clauses, termination
measures, other specification constructs, and exclusions such as `SPEC_OF`,
`LAW` or `NEVER_CONVERT` do not supply spec-only links.

Queued verification jobs that never start have no terminal row. This includes
jobs left in a stopped worker batch and jobs queued when checking aborts before
the batch runs. Compilations run by the test facade write no rows for converted
programs, because the facade verifies them itself.
