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

abstract <!VIPER_TEXT!>class InheritedDefault<!> {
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

abstract <!VIPER_TEXT!>class FixedDefault<!> {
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

<!VIPER_TEXT!>enum class PlainEnum<!> {
    A;
    init { read() }
    fun <!VIPER_TEXT!>read<!>(): Int = 1
}

open <!VERIFICATION_SKIPPED!>class OpenStore<!> {
    open var p: Int = 0
    init { p = 1 }
    val name: String = "x"
}

<!VERIFICATION_SKIPPED!>class OpenStoreSetter<!> : OpenStore() {
    override var p: Int
        <!VIPER_TEXT!>get<!>() = 0
        <!VIPER_TEXT!>set<!>(value) {
            val seen: Any? = name
            verify(seen != null)
        }
}

open <!VERIFICATION_SKIPPED!>class SecondaryStore<!> {
    open var p: Int = 0
    val name: String
    constructor() {
        p = 1
        name = "x"
    }
}

<!VIPER_TEXT!>class ClosedStore<!> {
    <!NON_FINAL_MEMBER_IN_FINAL_CLASS!>open<!> var p: Int = 0
    init { p = 1 }
    val name: String = "x"
}
