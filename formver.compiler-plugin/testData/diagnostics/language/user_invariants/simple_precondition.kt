// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.NeverConvert
import org.jetbrains.kotlin.formver.plugin.verify
import org.jetbrains.kotlin.formver.plugin.preconditions

fun <!VIPER_TEXT!>test<!>(idx: Int) {
    preconditions {
        0 <= idx
        idx < 3
    }
    verify(0 <= idx, idx < 3, idx != 100)
    verify("aaa"[idx] == 'a')
}


@Suppress("NOTHING_TO_INLINE")
inline fun <!VIPER_TEXT!>inlineWithSpecification<!>(bool: Boolean) {
    preconditions {
        true
        bool
    }
}

fun <!VIPER_TEXT!>good_call<!>() {
    test(2)

    inlineWithSpecification(true)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>inlineWithSpecification(false)<!>
}
