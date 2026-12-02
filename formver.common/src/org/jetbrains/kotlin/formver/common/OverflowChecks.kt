package org.jetbrains.kotlin.formver.common

/** Which executable integer operations must prove their result representable; see docs/configuration.md. */
enum class OverflowChecks {
    BOUNDED,
    ALL;

    companion object {
        @JvmStatic
        fun defaultBehaviour(): OverflowChecks = BOUNDED
    }
}
