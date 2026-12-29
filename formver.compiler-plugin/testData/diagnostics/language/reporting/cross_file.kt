// DIAGNOSTIC_KINDS
// FILE: callers.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>postcondition<!>(): Int = wrong()<!>

// FILE: definitions.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>@Pure
fun <!VIPER_TEXT!>wrong<!>(): Int {
    postconditions<Int> { it == 1 }
    return 0
}<!>
