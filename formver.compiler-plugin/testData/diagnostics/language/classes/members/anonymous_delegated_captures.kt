// DIAGNOSTIC_KINDS
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*
import kotlin.reflect.KProperty

interface Reader {
    fun <!VIPER_TEXT!>read<!>(): Int
}

<!VIPER_TEXT!>class Logger<!>(val number: Int)

fun <!VERIFICATION_SKIPPED!>memberLazy<!>(n: Int): Reader = <!UNSUPPORTED_FEATURE!>object : Reader<!> {
    <!UNSUPPORTED_FEATURE!>private val <!VERIFICATION_SKIPPED!>logger<!> by <!OPAQUE_CALL!>lazy { Logger(n) }<!><!>
    override fun <!VIPER_TEXT!>read<!>(): Int {
        throwsOnlyIf { false }
        return <!THROWS_CONDITION_NOT_ESTABLISHED!>logger<!>.number
    }
}

<!VIPER_TEXT!>class CountingDelegate<!>(var n: Int) {
    operator fun <!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: KProperty<*>): Int {
        postconditions<Int> { it == 0 || it == 1 }
        if (n < 0) throw IllegalStateException()
        n = if (n == 0) 1 else 0
        return n
    }

    operator fun <!VIPER_TEXT!>setValue<!>(thisRef: Any?, property: KProperty<*>, value: Int) {
        n = value
    }
}

fun <!VIPER_TEXT!>localCapture<!>(delegate: CountingDelegate): Reader {
    val local by delegate
    return object : Reader {
        override fun <!VIPER_TEXT!>read<!>(): Int {
            val first = local
            val second = local
            verify(first in 0..1, second in 0..1, <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
            return second
        }
    }
}

fun <!VERIFICATION_SKIPPED!>mutableCapture<!>(delegate: CountingDelegate): Reader {
    var local by delegate
    return <!UNSUPPORTED_FEATURE!>object : Reader<!> {
        <!UNSUPPORTED_FEATURE!>override fun <!VERIFICATION_SKIPPED!>read<!>(): Int = local<!>
    }
}
