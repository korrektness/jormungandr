// FULL_JDK
// DIAGNOSTIC_KINDS

import org.jetbrains.kotlin.formver.plugin.*

interface Getter {
    val value: Lazy<Int>?
        <!VIPER_TEXT!>get<!>() = null
}

fun <!VIPER_TEXT!>impure<!>(): Boolean = true

interface GetterWithCheck {
    val value: Lazy<Int>?
        <!VERIFICATION_SKIPPED!>get<!>() {
            verify(<!PURITY_VIOLATION!>impure()<!>)
            return null
        }
}
