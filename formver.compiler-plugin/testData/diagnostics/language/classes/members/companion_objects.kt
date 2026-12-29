// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Config<!>(val a: Boolean) {
    companion <!VIPER_TEXT!>object<!> {
        const val LIMIT = 4
        val DEFAULT: Boolean = true

        fun <!VIPER_TEXT!>make<!>(): Config {
            postconditions<Config> { it.a }
            return Config(true)
        }
    }

    fun <!VIPER_TEXT!>again<!>(): Config {
        postconditions<Config> { it.a }
        return make()
    }
}

<!VIPER_TEXT!>object Registry<!> {
    val size: Int = 3
    var current: Int = 0

    fun <!VIPER_TEXT!>same<!>(n: Int): Int {
        postconditions<Int> { it == n }
        return n
    }

    fun <!VIPER_TEXT!>ownSize<!>(): Int = size
}

<!VIPER_TEXT!>class Outer<!> {
    <!VIPER_TEXT!>class Inner<!>(val v: Int)
}

fun <!VIPER_TEXT!>useCompanion<!>() {
    val c = Config.make()
    verify(c.a)
}

fun <!VIPER_TEXT!>readConst<!>() {
    verify(Config.LIMIT == 4)
}

fun <!VIPER_TEXT!>readCompanionProperty<!>(): Boolean = Config.DEFAULT

fun <!VIPER_TEXT!>companionPropertyIsKnown<!>() {
    verify(Config.DEFAULT)
}

fun <!VIPER_TEXT!>useObject<!>() {
    val saved = Registry
    val current = saved.current
    val n = Registry.same(2)
    verify(n == 2)
    verify(saved === Registry)
    val after = Registry.current
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>current == after<!>)
}

fun <!VIPER_TEXT!>objectPropertyIsKnown<!>() {
    verify(Registry.size == 3)
}

<!VIPER_TEXT!>object Early<!> {
    init { checkAnswer() }
    val answer = 7
}

fun <!VIPER_TEXT!>checkAnswer<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Early.answer == 7<!>)
}

fun <!VIPER_TEXT!>nested<!>(i: Outer.Inner): Int = i.v
