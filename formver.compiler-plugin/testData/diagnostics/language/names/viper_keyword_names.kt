// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>viperKeywordNames<!>(exhale: Int): Int {
    preconditions { exhale <= 2147483645 }
    postconditions<Int> { res -> res == exhale + 2 }
    val acc = exhale + 1
    val unfolding = acc + 1
    return unfolding
}

@Pure
fun <!VIPER_TEXT!>lambda<!>(value: Boolean): Boolean = value

@Pure
fun <!VIPER_TEXT!>f_lambda<!>(value: Boolean): Boolean = !value

fun <!VIPER_TEXT!>smtKeywordNames<!>(value: Boolean) {
    verify(lambda(value) == value, f_lambda(value) == !value)
    refute(false)
}
