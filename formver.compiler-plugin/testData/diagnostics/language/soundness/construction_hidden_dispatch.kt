// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

abstract <!VERIFICATION_SKIPPED!>class DefaultBase<!>(val input: Int) {
    init { helper() }
    fun <!VIPER_TEXT!>helper<!>(value: Int = read()): Int = value
    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

<!VERIFICATION_SKIPPED!>class DefaultDerived<!>(input: Int) : DefaultBase(input) {
    val text: String = "a"
    override fun <!VIPER_TEXT!>read<!>(): Int {
        val seen: Any? = text
        verify(seen != null)
        return 1
    }
}

abstract class InheritedDefault {
    abstract fun <!VIPER_TEXT!>helper<!>(value: Int = read()): Int
    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

abstract <!VERIFICATION_SKIPPED!>class FinalOverride<!> : InheritedDefault() {
    init { helper() }
    final override fun <!VIPER_TEXT!>helper<!>(value: Int): Int = value
}

abstract <!VERIFICATION_SKIPPED!>class NestedDefault<!> {
    init { outer() }
    fun <!VIPER_TEXT!>outer<!>(): Int = helper()
    fun <!VIPER_TEXT!>helper<!>(value: Int = read()): Int = value
    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

abstract class FixedDefault {
    init { helper() }
    fun <!VIPER_TEXT!>helper<!>(value: Int = fixed()): Int = value
    fun <!VIPER_TEXT!>fixed<!>(): Int = 1
    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

abstract <!VERIFICATION_SKIPPED!>class InnerConstruction<!> {
    init { Inner() }
    inner <!VIPER_TEXT!>class Inner<!> { init { read() } }
    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

abstract <!VERIFICATION_SKIPPED!>class InnerReference<!> {
    init { val make = ::Inner }
    inner <!VIPER_TEXT!>class Inner<!> { init { read() } }
    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

<!VIPER_TEXT!>class ClosedInner<!> {
    val text: String = "a"
    init { Inner() }
    inner <!VIPER_TEXT!>class Inner<!> { val seen = read() }
    fun <!VIPER_TEXT!>read<!>(): Int = 1
}

abstract <!VERIFICATION_SKIPPED!>class LibraryMember<!> : java.util.concurrent.locks.AbstractQueuedSynchronizer() {
    init { acquire(1) }
}

<!VERIFICATION_SKIPPED!>enum class EnumEntries<!> {
    A {
        val text: String = "a"
        override fun <!VIPER_TEXT!>read<!>(): Int {
            val seen: Any? = text
            verify(seen != null)
            return 1
        }
    };
    init { read() }
    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

enum class PlainEnum {
    A;
    init { read() }
    fun <!VIPER_TEXT!>read<!>(): Int = 1
}
