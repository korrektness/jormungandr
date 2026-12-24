// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Range<!>(val size: Int) {
    fun <!VIPER_TEXT!>count<!>(p: @Pure (Int) -> Boolean): Int {
        preconditions { size >= 0 }
        postconditions<Int> { r ->
            r in 0..size
            (r == 0) implies forAll<Int> { i -> (i in 0 until size) implies !p(i) }
        }
        return countFrom(p, 0)
    }

    private fun <!VIPER_TEXT!>countFrom<!>(p: @Pure (Int) -> Boolean, from: Int): Int {
        preconditions { from in 0..size }
        postconditions<Int> { r ->
            r in 0..(size - from)
            (r == 0) implies forAll<Int> { i -> (i in from until size) implies !p(i) }
        }
        if (from == size) return 0
        val rest = countFrom(p, from + 1)
        refute(false)
        return if (p(from)) rest + 1 else rest
    }

    fun <!VIPER_TEXT!>countWrong<!>(p: @Pure (Int) -> Boolean): Int {
        preconditions { size > 0 }
        postconditions<Int> { r -> (r == 0) implies p(0) }
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return countFrom(p, 0)<!>
    }
}

fun <!VIPER_TEXT!>suppliesLambda<!>(range: Range) {
    preconditions { range.size == 5 }
    val n = range.count { it >= 3 }
    refute(false)
    verify(n != 0 || !(4 >= 3))
}

fun <!VIPER_TEXT!>suppliesFalseClaim<!>(range: Range) {
    preconditions { range.size == 5 }
    val n = range.count { it > 7 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n != 0<!>)
}

fun <!VIPER_TEXT!>forwards<!>(range: Range, p: @Pure (Int) -> Boolean): Int {
    preconditions { range.size > 2 }
    postconditions<Int> { r -> p(2) implies (r != 0) }
    return range.count(p)
}

<!VIPER_TEXT!>class Box<!><T>(val value: T) {
    fun <R> <!VIPER_TEXT!>transform<!>(f: @Pure (T) -> R): R {
        postconditions<R> { r -> r === f(value) }
        return f(value)
    }

    fun <!VIPER_TEXT!>test<!>(p: @Pure (T) -> Boolean): Boolean {
        postconditions<Boolean> { r -> r == p(value) }
        return p(value)
    }
}

fun <!VIPER_TEXT!>genericMember<!>() {
    val box = Box(3)
    val a = box.transform { it + 1 }
    val b = box.test { it == 3 && !(it < 0) }
    refute(false)
    verify(a == box.value + 1)
    verify(b == (box.value == 3 && box.value >= 0))
}

fun <A, B> <!VIPER_TEXT!>applyGeneric<!>(f: @Pure (A) -> B, value: A): B {
    postconditions<B> { r -> r === f(value) }
    return f(value)
}

fun <!VIPER_TEXT!>forwardsToGeneric<!>(f: @Pure (Int) -> Int, p: @Pure (Int) -> Boolean) {
    val a = applyGeneric(f, 3)
    val b = applyGeneric(p, 3)
    refute(false)
    verify(a == f(3))
    verify(b == p(3))
}

fun <!VIPER_TEXT!>forwardsToGenericWrong<!>(f: @Pure (Int) -> Int) {
    val a = applyGeneric(f, 3)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == f(4)<!>)
}

@Pure fun <!VIPER_TEXT!>atLeast<!>(x: Int, bound: Int): Boolean = x >= bound

@Pure fun <!MISSING_TERMINATION_MEASURE, VERIFICATION_SKIPPED, VIPER_TEXT!>recursive<!>(x: Int): Boolean = recursive(x)

fun <!VIPER_TEXT!>callsPureFunction<!>(range: Range) {
    preconditions { range.size == 5 }
    val n = range.count { atLeast(bound = 3, x = it) || it == 0 }
    val large = applyGeneric({ x: Int -> atLeast(x, 3) }, 4)
    refute(false)
    verify(n != 0 || !atLeast(4, 3))
    verify(large)
}

fun <!VERIFICATION_SKIPPED!>callsRecursiveFunction<!>(range: Range) {
    preconditions { range.size >= 0 }
    range.count { <!UNSUPPORTED_FEATURE!>recursive(it)<!> }
}

fun <!VERIFICATION_SKIPPED!>callsLibraryMember<!>(range: Range, elements: Set<Int>) {
    preconditions { range.size >= 0 }
    range.count { <!UNSUPPORTED_FEATURE!>elements.contains(it)<!> }
}

fun <!VERIFICATION_SKIPPED!>forwardsUnchecked<!>(range: Range, p: (Int) -> Boolean) {
    preconditions { range.size >= 0 }
    range.count(<!UNSUPPORTED_FEATURE!>p<!>)
}

fun <!VIPER_TEXT!>plain<!>(p: (Int) -> Boolean): Boolean = p(3)

fun <!VERIFICATION_SKIPPED!>forwardsToPlain<!>(p: @Pure (Int) -> Boolean): Boolean = plain(<!UNSUPPORTED_FEATURE!>p<!>)

<!VIPER_TEXT!>object Single<!> {
    fun <!VIPER_TEXT!>member<!>(p: @Pure (Int) -> Boolean): Boolean = p(3)
}

open <!VIPER_TEXT!>class Open<!> {
    open fun <!VERIFICATION_SKIPPED!>overridable<!>(<!UNSUPPORTED_FEATURE!>p: @Pure (Int) -> Boolean<!>): Boolean = p(3)

    fun <!VERIFICATION_SKIPPED!>inheritable<!>(<!UNSUPPORTED_FEATURE!>p: @Pure (Int) -> Boolean<!>): Boolean = p(3)

    private fun <!VIPER_TEXT!>hidden<!>(p: @Pure (Int) -> Boolean): Boolean = p(3)
}

interface Matcher {
    fun <!VIPER_TEXT!>matches<!>(p: (Int) -> Boolean): Boolean
}

<!VIPER_TEXT!>class PureMatcher<!> : Matcher {
    override fun <!VERIFICATION_SKIPPED!>matches<!>(<!UNSUPPORTED_FEATURE!>p: @Pure (Int) -> Boolean<!>): Boolean = p(3)
}

<!VIPER_TEXT!>class Restricted<!> {
    inline fun <!VERIFICATION_SKIPPED!>inlined<!>(<!UNSUPPORTED_FEATURE!>p: @Pure (Int) -> Boolean<!>): Boolean = p(3)

    @Pure fun <!VERIFICATION_SKIPPED!>observed<!>(<!UNSUPPORTED_FEATURE!>p: @Pure (Int) -> Boolean<!>): Boolean = p(3)

    fun Int.<!VERIFICATION_SKIPPED!>extension<!>(<!UNSUPPORTED_FEATURE!>p: @Pure (Int) -> Boolean<!>): Boolean = p(this)
}

fun <!VERIFICATION_SKIPPED!>memberReference<!>(range: Range) {
    val f: ((Int) -> Boolean) -> Int = <!UNSUPPORTED_FEATURE!>range::count<!>
}
