// FULL_JDK
// DIAGNOSTIC_KINDS

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Source<!>(val size: Int, val tag: Int?)

abstract <!VIPER_TEXT!>class Sized<!>(protected val size: Int, private val tag: Int?) {
    constructor(source: Source) : this(source.size, source.tag)

    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

fun <!VIPER_TEXT!>delegating<!>(source: Source) {
    val literal: Any = object : Sized(source) { override fun <!VIPER_TEXT!>read<!>(): Int = size }
    verify(literal is Sized)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}

fun <!VIPER_TEXT!>readResult<!>(source: Source) {
    val value = object : Sized(source) { override fun <!VIPER_TEXT!>read<!>(): Int = 1 }.read()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value == 1<!>)
}

abstract <!VIPER_TEXT!>class Chained<!>(val first: Int) {
    var steps = 1

    constructor(a: Int, b: Int) : this(<!DIVISION_BY_ZERO, DIVISION_BY_ZERO, DIVISION_BY_ZERO!>a / b<!>) {
        verify(steps == 1)
        steps = 2
    }

    constructor(a: Int, b: Int, c: Int) : this(a, b) {
        verify(steps == 2)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>steps == 1<!>)
    }

    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

fun <!VIPER_TEXT!>failingArgument<!>(a: Int, b: Int): Chained = object : Chained(a, b, 0) { override fun <!VIPER_TEXT!>read<!>(): Int = 0 }

fun <!VIPER_TEXT!>throwingArgument<!>(fail: Boolean) {
    var count = 0
    try {
        object : Chained(if (fail) throw IllegalArgumentException() else 1, run { count += 1; 1 }) { override fun <!VIPER_TEXT!>read<!>(): Int = 0 }
        verify(count == 1)
        verify(!fail)
    } catch (e: IllegalArgumentException) {
        verify(count == 0)
    }
}

abstract <!VIPER_TEXT!>class Guarded<!> {
    val value: Int

    constructor(input: Int) {
        preconditions { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>input < 100<!> }
        if (input < 0) throw IllegalArgumentException()
        value = input
    }

    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

fun <!VIPER_TEXT!>throwingConstructor<!>(input: Int) {
    preconditions { input < 100 }
    try {
        object : Guarded(input) { override fun <!VIPER_TEXT!>read<!>(): Int = 0 }
        verify(input >= 0)
    } catch (e: IllegalArgumentException) {
        verify(input < 0)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
    }
}

fun <!VIPER_TEXT!>unguarded<!>(input: Int): Guarded = object : Guarded(input) { override fun <!VIPER_TEXT!>read<!>(): Int = 0 }

<!VIPER_TEXT!>object Registry<!> { var last: Any? = null }

abstract <!VERIFICATION_SKIPPED!>class Leaking<!> {
    constructor(input: Int) { Registry.last = this }

    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

fun <!VERIFICATION_SKIPPED!>leaked<!>(): Leaking = <!UNSUPPORTED_FEATURE!>object : Leaking(1)<!> { override fun <!VIPER_TEXT!>read<!>(): Int = 0 }

abstract <!VERIFICATION_SKIPPED!>class Dispatching<!> {
    val seen: Int

    constructor(input: Int) { seen = read() + input }

    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

fun <!VERIFICATION_SKIPPED!>dispatched<!>(): Dispatching = <!UNSUPPORTED_FEATURE!>object : Dispatching(1)<!> { override fun <!VIPER_TEXT!>read<!>(): Int = 0 }

abstract <!VERIFICATION_SKIPPED!>class FinalDispatching<!>(val input: Int) {
    var seen = 0

    constructor(source: Source) : this(source.size) { seen = helper() }

    fun <!VIPER_TEXT!>helper<!>(): Int = read()

    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

fun <!VERIFICATION_SKIPPED!>dispatchedThroughFinal<!>(source: Source): FinalDispatching = <!UNSUPPORTED_FEATURE!>object : FinalDispatching(source)<!> { override fun <!VIPER_TEXT!>read<!>(): Int = 0 }

abstract <!VERIFICATION_SKIPPED!>class Delegated<!>(input: Int) {
    constructor(source: Source) : this(source.size) { Registry.last = this }

    abstract fun <!VIPER_TEXT!>read<!>(): Int
}

abstract <!VERIFICATION_SKIPPED!>class Between<!> : Delegated {
    constructor(source: Source) : super(source)
}

fun <!VERIFICATION_SKIPPED!>leakedByAncestor<!>(source: Source): Between = <!UNSUPPORTED_FEATURE!>object : Between(source)<!> { override fun <!VIPER_TEXT!>read<!>(): Int = 0 }

fun <!VIPER_TEXT!>withHelper<!>(source: Source): Sized {
    val bound = source.size
    return object : Sized(source) {
        private fun <!VIPER_TEXT!>helper<!>(extra: Int): Int {
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>extra == 1<!>)
            return bound + extra
        }

        override fun <!VIPER_TEXT!>read<!>(): Int {
            val result = helper(1)
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result == bound + 1<!>)
            return result
        }
    }
}

fun <!VERIFICATION_SKIPPED!>specifiedHelper<!>(source: Source): Sized = <!UNSUPPORTED_FEATURE!>object : Sized(source)<!> {
    private fun <!VIPER_TEXT!>helper<!>(extra: Int): Int {
        preconditions { extra > 0 }
        return extra
    }

    override fun <!VIPER_TEXT!>read<!>(): Int = helper(1)
}

fun <!VERIFICATION_SKIPPED!>mutableHelper<!>(source: Source): Sized {
    var count = 0
    return <!UNSUPPORTED_FEATURE!>object : Sized(source)<!> {
        <!UNSUPPORTED_FEATURE!>private fun <!VERIFICATION_SKIPPED!>helper<!>(): Int = ++count<!>

        override fun <!VIPER_TEXT!>read<!>(): Int = helper()
    }
}
