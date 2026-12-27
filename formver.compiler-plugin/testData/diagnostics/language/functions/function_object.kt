// DIAGNOSTIC_KINDS

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>unitFunction<!>(@Suppress("UNUSED_PARAMETER") f: () -> Unit) {
}

fun <!VIPER_TEXT!>functionObjectCall<!>(g: (Boolean, Int) -> Int): Int {
    return g(true, 0)
}

fun <!VIPER_TEXT!>functionObjectNestedCall<!>(f: (Int) -> Int, g: (Boolean) -> Int): Int {
    return f(f(g(false)))
}

<!VIPER_TEXT!>class Positive<!> {
    operator fun <!VIPER_TEXT!>invoke<!>(n: Int = 1): Int {
        preconditions { n > 0 }
        postconditions<Int> { it == n }
        return n
    }
}

fun <!VIPER_TEXT!>declaredOperator<!>(f: Positive) {
    val result = f()
    verify(result == 1)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>f(0)<!>
}
