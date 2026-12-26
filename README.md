# Jormungandr: Kotlin Formal Verification Plugin

Jormungandr is a plugin for the Kotlin compiler that proves functions correct against their specifications. You write
preconditions, postconditions and invariants in Kotlin, next to the code. The plugin translates each function to
[Viper](https://www.pm.inf.ethz.ch/research/viper.html) and reports a compilation error where the proof fails.

```kotlin
import org.jetbrains.kotlin.formver.plugin.*

class Account(var balance: Int)

fun withdraw(account: @Unique @Borrowed Account, amount: Int) {
    preconditions { 0 <= amount && amount <= account.balance }
    postconditions<Unit> { account.balance == old(account.balance) - amount }
    account.balance -= amount
}
```

Jormungandr is a fork of [SnaKt](https://github.com/JetBrains/SnaKt); see
[Differences from SnaKt](#differences-from-snakt). It keeps SnaKt's plugin ID, package names and artifact names, and its
messages and contributor documentation still use the name SnaKt.

- [Writing specifications](SPECIFICATIONS.md): contracts, ownership and supported Kotlin constructs.
- [Adopting Jormungandr in an existing project](docs/adoption.md): verifying code that ships with another Kotlin version
  or for other targets than the JVM.
- [Configuration reference](docs/configuration.md): Gradle settings, compiler options and conversion-only runs.
- [Soundness and trust](docs/soundness.md): what a successful verification establishes.
- [Architecture](docs/architecture.md): the path from Kotlin source to a proof, and the files that own each stage.
- [Development](docs/developing.md): tests and repository checks.
- [AGENTS.md](AGENTS.md): the entry point for coding agents.

## What it supports

| Area | Support |
|:-----|:--------|
| Specifications | Preconditions, postconditions, loop invariants, `forAll` and `exists`, `old`, `@Pure` functions, [lemmas](SPECIFICATIONS.md#lemmas), and Kotlin's own `contract { }` |
| Classes | [Class laws](SPECIFICATIONS.md#class-laws) and [interface laws](SPECIFICATIONS.md#interface-laws), checks that [overrides](SPECIFICATIONS.md#overrides) meet the inherited contract, data, sealed and enum classes, and [lawful equality](SPECIFICATIONS.md#lawful-equality) |
| Numbers | Finite ranges for [signed](SPECIFICATIONS.md#integer-arithmetic) and [unsigned](SPECIFICATIONS.md#unsigned-integers) integers, optional overflow checks, and [bitwise operations](SPECIFICATIONS.md#bitwise-operations) on `Int` and `Long`; [`Double` and `Float`](SPECIFICATIONS.md#floating-point) have the IEEE 754 order, but no arithmetic laws |
| Mutable state | [Ownership](SPECIFICATIONS.md#ownership) through `@Unique` and `@Borrowed`, and `var` properties and array elements of [shared objects](SPECIFICATIONS.md#unique-and-shared-paths) between the points where other code may change them |
| Arrays and collections | [Primitive arrays](SPECIFICATIONS.md#primitive-arrays) of integers and characters, [`Array<T>`](SPECIFICATIONS.md#arrayt), and models of `List`, `Set`, `Map`, their mutable forms and `ArrayDeque`, including [templates](SPECIFICATIONS.md#collection-iteration) such as `map`, `filter` and `fold` |
| Exceptions | `throw`, `try`, `catch` and `finally`, [conditions for throwing](SPECIFICATIONS.md#conditions-for-throwing), and optional [exception freedom](SPECIFICATIONS.md#exception-freedom) |
| Termination | Required for recursive [`@Pure` functions](SPECIFICATIONS.md#termination-of-pure-functions), and checked for [other functions and loops](SPECIFICATIONS.md#termination-of-functions-and-loops) that declare a measure with `decreases` |
| Function values | Inlined lambdas, [lambda values](SPECIFICATIONS.md#lambda-values), [callable references](SPECIFICATIONS.md#callable-references), and [specified `fun interface`s](SPECIFICATIONS.md#callable-specifications) |
| Libraries | Bundled models of common standard-library functions, and [external specifications](SPECIFICATIONS.md#external-specifications) that you write for other dependencies |

The plugin is under development and does not support all of Kotlin. A function that uses an unsupported construct gets the
warnings `UNSUPPORTED_FEATURE` and `VERIFICATION_SKIPPED` and is not verified, while the rest of the module still is. A call
to a library function without a model gets the warning `OPAQUE_CALL`, and the proof assumes nothing about its result
beyond its type.

A proof relies on assumptions, such as the contracts of library functions. The
[trust report](docs/soundness.md#the-trust-report) lists the trusted contracts and declarations that each verified function
uses, and [Soundness](docs/soundness.md) describes the assumptions behind the translation itself.

## Differences from SnaKt

This section compares Jormungandr with the `main` branch of [JetBrains/SnaKt](https://github.com/JetBrains/SnaKt).

| | SnaKt | Jormungandr |
|:--|:--|:--|
| Functions verified by default | Those with a Kotlin `contract { }` or `@AlwaysVerify` | All functions in the compiled sources |
| Failed proof | Warning | Error |
| Unsupported construct | Error | Warning, and the function is skipped |
| `Int` arithmetic | Unbounded mathematical integers | Finite ranges; a proof can use the exact result only where the operation cannot overflow |
| Other numeric types | No arithmetic model | `Long`, `Short`, `Byte` and unsigned integers; ordered `Double` and `Float` without arithmetic |
| Uniqueness and locality checks | Off unless `checkUniqueness` or `checkLocality` is set | On unless conversion is set to `no_targets` |
| `var` properties of shared objects | Each read gives an arbitrary value | Keep their value until code that may change them |
| Collections | A few `List` and `MutableList` members | Models of lists, sets, maps, `ArrayDeque` and arrays |
| `throw` | Unsupported | Supported, with contracts for exceptions |
| Destructuring and callable references | Unsupported | Supported |
| Termination | Not checked | Required for recursive `@Pure` functions, optional elsewhere |
| Kotlin version | 2.3.0 | 2.5.0 |

Jormungandr also adds class and interface laws, lemmas, observers, `@Immutable` collections, external specifications, the
trust report, counterexamples, a verification cache, and [verification in a separate build](docs/adoption.md).

To move code from SnaKt to Jormungandr:

- Write `@Unique` and `@Borrowed` on the type, as in `n: @Unique Node`, because `@Unique n: Node` does not compile here. On
  a member function, `@Unique` describes the receiver `this`; for a unique result, write `fun make(): @Unique Node`.
- Remove `@AlwaysVerify`, which does not exist here. Use `@NeverVerify` or
  [`verifyOnly`](docs/configuration.md#selecting-files) to leave code out.
- Remove the settings `unsupportedFeatureBehaviour`, `checkUniqueness` and `checkLocality`, and the value
  `targets_with_contract`.
- Add bounds to specifications that rely on unbounded integers. For example, the postcondition `it > x` of a function that
  returns `x + 1` needs a precondition such as `x < 1000`.
- Add a `decreases` measure to each recursive `@Pure` function.

Both projects publish the same plugin ID, artifact names and version, `0.1.0-SNAPSHOT`, so publishing one to the local Maven
repository overwrites the other.

## Structure

This repository consists of three published parts:

- `formver.compiler-plugin`: a K2 compiler plugin that performs formal verification.
  It is published twice: the plain artifact runs against `kotlinc`, while
  `formver.compiler-plugin-embeddable` runs against `kotlin-compiler-embeddable`,
  the compiler Gradle builds with.
- `formver.gradle-plugin`: a Gradle plugin that loads the compiler plugin.
- `formver.annotations`: definitions that are used for adding specifications
  to your code.

Additionally, `formver.common` contains some code shared between these parts.

At present, we do not distribute any part of the plugin through a central repository.
If you would like to use the plugin, clone it and use the `publishToMavenLocal`
task to put it in your local repository.

## Running the plugin

Once you've published to your local Maven repository, you can use the Gradle
plugin to enable verification of your project.
The [`separate-verification`](formver.gradle-plugin/testData/consumer/separate-verification) test project is a complete
example.

### Setup

In your `settings.gradle.kts`, configure your Gradle plugin repositories to allow local plugins:

```kotlin
pluginManagement {
    repositories {
        mavenCentral()
        mavenLocal()
    }
}
```

Then in `build.gradle.kts`, enable the plugin. Make sure that you also enable the Maven
local repository here: it's necessary to find the compiler plugin for the plugin.

```kotlin
plugins {
    kotlin("jvm") version "2.5.0"
    id("org.jetbrains.kotlin.formver") version "0.1.0-SNAPSHOT"
}

repositories {
    mavenCentral()
    mavenLocal()
}
```

The compiler plugin is packaged as a shaded jar: a single jar containing the plugin and
its runtime dependencies, including Silicon and Scala (~40 MB). This lets the compiler
load the plugin without a separate dependency classpath. The Kotlin compiler itself is
not bundled; it is supplied by `kotlinc` or Gradle.

Increase the stack size and metaspace of the Kotlin Daemon to accommodate the plugin:
without a larger metaspace the daemon dies with `OutOfMemoryError: Metaspace` after
roughly a dozen compiles.

```kotlin
kotlin {
    // Set stack size to 30mb and raise the metaspace limit
    kotlinDaemonJvmArgs = listOf("-Xss30m", "-XX:MaxMetaspaceSize=1g")
}
```

To verify a project that ships with another Kotlin version or for other targets than
the JVM, see [Adopting Jormungandr in an existing project](docs/adoption.md).

### Plugin configuration

Plugin options can be enabled using the `formver` configuration block:

```kotlin
formver {
    logLevel("full_viper_dump")
}
```

See the [configuration reference](docs/configuration.md) for every option,
selection of checks and diagnostic visibility.

### Annotations

The plugin provides a number of annotations to add specifications to your code.
Applying the Gradle plugin automatically adds a dependency on `formver.annotations`.

### Running from the command line

Use a `kotlinc` version matching the build's Kotlin version in
[`gradle/libs.versions.toml`](gradle/libs.versions.toml).
[Install Silicon](docs/publish-silicon.md#installing-a-fork-build), then build the shaded compiler
plugin with `./gradlew :formver.compiler-plugin:shadowJar` and the annotation
library with `./gradlew :formver.annotations:jar`. Load the compiler plugin with
`-Xplugin` and put the annotation library on the source classpath:

```sh
kotlinc -Xplugin=path-to-plugin.jar \
    -classpath path-to-annotations.jar \
    -Xreport-all-warnings myfile.kt
```

The [configuration reference](docs/configuration.md) maps Gradle settings to
`-P plugin:org.jetbrains.kotlin.formver:OPTION=VALUE` arguments.

### Z3

The plugin verifies with the SMT solver Z3, version 4.16.0, which it runs as an
external binary. It finds the binary through the `Z3_EXE` environment
variable: either an absolute path, or a command name looked up on `PATH`.
When `Z3_EXE` is unset, it looks up `z3` on `PATH`.

The build's verification test tasks provide Z3 themselves. They use `Z3_EXE`
when it is an absolute path to a file. Otherwise they download the official
4.16.0 release for Linux, macOS or Windows (x64 or arm64), check its SHA-256,
and cache it under the Gradle user home in `formver/z3`.

To use the plugin outside the tests, download v4.16.0 from the
[Releases page](https://github.com/Z3Prover/z3/releases/tag/z3-4.16.0) and put
its `bin/z3` on `PATH` or point `Z3_EXE` at it.

## Contributing

See [Architecture](docs/architecture.md) for how the code is organised and
[Developing the plugin](docs/developing.md) for testing and the checks CI runs.

## Contact

Reach out to kameliya.golova@jetbrains.com if you'd like to use or contribute to the plugin!
We are open to supervising bachelor and master theses about this work.
