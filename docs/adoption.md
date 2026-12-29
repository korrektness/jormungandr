# Adopting Jormungandr in an existing project

A project does not have to build with Jormungandr to be verified by it. The build that ships the code keeps its own Kotlin
version and targets and needs only the annotations library. A second build, usually a CI job, compiles the same sources
for the JVM with Jormungandr's Kotlin version and verifies them.

The [`separate-verification`](../formver.gradle-plugin/testData/consumer/separate-verification) test project is a
complete example of this setup.

## The build that ships

Add the annotations library to the source set that holds the annotated code:

```kotlin
kotlin {
    sourceSets.commonMain {
        dependencies { implementation("org.jetbrains.kotlin.formver:formver.annotations-multiplatform:0.1.0-SNAPSHOT") }
    }
}
```

The library supports the JVM, Linux, Windows, macOS and iOS. It is built with an older Kotlin than Jormungandr, because a
Kotlin/Native compiler reads only libraries that its own or an earlier version produced. To publish it to the local Maven
repository, run this in `formver.annotations/multiplatform`, with the oldest Kotlin version that has to read it:

```sh
../../gradlew publishToMavenLocal -PkotlinVersion=2.3.10
```

Let the project find the library there:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenLocal { content { includeGroup("org.jetbrains.kotlin.formver") } }
        mavenCentral()
    }
}
```

Without Jormungandr, specification blocks such as `preconditions { }` and `proof { }` are calls that ignore their lambda. Call
a lemma, or `verify` with a specification-only function such as `forAll`, inside a [`proof` block](../SPECIFICATIONS.md#lemmas):
outside one, the call evaluates its arguments, and a specification-only function throws when it is run.

## The build that verifies

Make the Kotlin version a property, and apply Jormungandr only when verifying. The plugin version and the repository that
holds it go in `settings.gradle.kts`. First publish Jormungandr to the local repository as
[Getting started](../README.md#getting-started) describes, which installs its Silicon fork before publishing:

```kotlin
pluginManagement {
    repositories {
        mavenLocal { content { includeGroup("org.jetbrains.kotlin.formver") } }
        gradlePluginPortal()
        mavenCentral()
    }
    val kotlinVersion = providers.gradleProperty("kotlinVersion").getOrElse("2.3.10")
    plugins {
        kotlin("multiplatform") version kotlinVersion
        id("org.jetbrains.kotlin.formver") version "0.1.0-SNAPSHOT"
    }
}
```

`build.gradle.kts` declares the plugin with `apply false` and applies it from a script:

```kotlin
plugins {
    kotlin("multiplatform")
    id("org.jetbrains.kotlin.formver") apply false
}

if (providers.gradleProperty("verify").isPresent) apply(from = "verification.gradle")
```

`verification.gradle` selects the files to verify, as [Selecting files](configuration.md#selecting-files) describes:

```groovy
apply plugin: "org.jetbrains.kotlin.formver"

formver {
    verifyOnly("**/ledger.kt")
}
```

The CI job compiles the JVM target with the Kotlin version named in
[`gradle/libs.versions.toml`](../gradle/libs.versions.toml):

```sh
./gradlew compileKotlinJvm -Pverify -PkotlinVersion=2.5.0
```

The job needs [Z3](../README.md#z3) and a larger compiler stack and metaspace, as in
[Getting started](../README.md#3-verify-a-function). A failed proof fails the compilation. The
line that starts with `SnaKt verified` gives the number of verified declarations and names the
[trust report](soundness.md#the-trust-report), which lists what the proofs assume.

## Where to start

- Choose a file whose functions compute with values and whose mistakes are costly, such as the one that updates
  balances. Data classes, sealed classes and read-only collections need few annotations.
- Mark a collection that a data class holds `@Immutable`; see
  [Immutable collections](../SPECIFICATIONS.md#immutable-collections).
- State the property that must never break as a `@Pure` function, such as the sum of all balances, and give each
  operation a postcondition that preserves it.
- Jormungandr proves nothing about code in files that are not selected. It has to meet the preconditions of the functions it calls and
  pass only collections that nothing modifies to `@Immutable` parameters.
- Break a verified function on purpose and check that the job fails.
