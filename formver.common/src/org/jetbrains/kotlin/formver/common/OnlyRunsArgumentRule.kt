package org.jetbrains.kotlin.formver.common

/** Violated constraint of an `@OnlyRunsArgument` function. */
enum class OnlyRunsArgumentRule { TARGET, SIGNATURE, ACTUAL, BODY }
