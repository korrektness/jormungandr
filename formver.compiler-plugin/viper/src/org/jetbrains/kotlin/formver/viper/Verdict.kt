package org.jetbrains.kotlin.formver.viper

import org.jetbrains.kotlin.formver.viper.errors.VerifierError

/** What the verifier found about one program. Only [Verified] says that the program is correct. */
sealed interface Verdict {
    data object Verified : Verdict

    /** The verifier refuted or could not prove the program. [errors] is never empty. */
    data class Failed(val errors: List<VerifierError>) : Verdict {
        init {
            require(errors.isNotEmpty()) { "A failed verification has no errors." }
        }
    }

    /** The verifier did not finish within [seconds]. */
    data class TimedOut(val seconds: Int) : Verdict
}
