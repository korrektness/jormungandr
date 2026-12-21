// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Iterable.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Collections.kt

// FILE: pure_callbacks.kt

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>applyTwice<!>(f: @Pure (Int) -> Int, x: Int): Int {
    postconditions<Int> { r -> r == f(f(x)) }
    return f.invoke(f(x))
}

@Pure fun <!VIPER_TEXT!>constant<!>(x: Int): Int = 7

fun <!VIPER_TEXT!>goodCallbacks<!>() {
    val a = applyTwice({ it }, 3)
    val b = applyTwice(::constant, 3)
    val c = applyTwice({ it / 2 }, 12)
    val d = applyTwice({ it + 1 }, Int.MAX_VALUE)
    verify(a == 3 && b == 7 && c == 3 && d == Int.MIN_VALUE + 1)
}

@OverflowSensitive
fun <!VERIFICATION_SKIPPED!>overflowInSensitiveScope<!>() {
    applyTwice(<!UNSUPPORTED_FEATURE!>{ it + 1 }<!>, Int.MAX_VALUE)
}

@Pure @OverflowSensitive
fun <!VIPER_TEXT!>checkedDifference<!>(x: Int): Int = x - x

fun <!VERIFICATION_SKIPPED!>checkedReferencedBody<!>() {
    applyTwice(<!UNSUPPORTED_FEATURE!>::checkedDifference<!>, Int.MAX_VALUE)
}

fun <!VIPER_TEXT!>applyWithSiblings<!>(f: @Pure (Int) -> Int, x: Int = 3, vararg ys: Int): Int {
    postconditions<Int> { result -> result == f(if (ys.size == 2) 10 else x) }
    return f(if (ys.size == 2) 10 else x)
}

fun <!VIPER_TEXT!>callbackWithMappedArguments<!>() {
    val a = applyWithSiblings({ it })
    val b = applyWithSiblings(x = 5, f = { it + 1 })
    val c = applyWithSiblings({ it + 1 }, 7, 10, 11)
    verify(a == 3 && b == 6 && c == 11)
}

fun <!VIPER_TEXT!>wrongCallbackResult<!>() {
    val a = applyTwice({ 5 }, 3)
    val b = applyTwice({ 7 }, 3)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
}

fun <!VERIFICATION_SKIPPED!>mutableCapture<!>() {
    var count = 0
    applyTwice({ <!UNSUPPORTED_FEATURE!>++count<!> }, 3)
}

fun <!VERIFICATION_SKIPPED!>throwingCallback<!>() {
    applyTwice(<!UNSUPPORTED_FEATURE!>{ throw IllegalStateException() }<!>, 3)
}

fun <!VIPER_TEXT!>diverge<!>(x: Int): Int = diverge(x)

fun <!VERIFICATION_SKIPPED!>nonterminatingCallback<!>() {
    applyTwice({ <!UNSUPPORTED_FEATURE!>diverge(it)<!> }, 3)
}

fun <!VERIFICATION_SKIPPED!>partialDivision<!>() {
    applyTwice({ <!UNSUPPORTED_FEATURE!>7 / it<!> }, 0)
}

fun <!VERIFICATION_SKIPPED!>divisionByZero<!>() {
    applyTwice({ <!DIVISION_BY_ZERO, UNSUPPORTED_FEATURE!>it / 0<!> }, 3)
}

fun <!VERIFICATION_SKIPPED!>divisionOverflow<!>() {
    applyTwice({ <!UNSUPPORTED_FEATURE!>it / -1<!> }, Int.MIN_VALUE)
}

fun <!VIPER_TEXT!>unannotatedIdentity<!>(x: Int): Int = x

fun <!VERIFICATION_SKIPPED!>uncheckedReference<!>() {
    applyTwice(<!UNSUPPORTED_FEATURE!>::unannotatedIdentity<!>, 3)
}

fun <!VERIFICATION_SKIPPED!>referenceWithInitializer<!>() {
    applyTwice(<!UNSUPPORTED_FEATURE!>::identityWithInitializer<!>, 3)
}

inline fun <!VERIFICATION_SKIPPED!>inlineConsumer<!>(<!UNSUPPORTED_FEATURE!>f: @Pure (Int) -> Int<!>): Int = f(3)

@Pure fun <!VERIFICATION_SKIPPED!>pureConsumer<!>(<!UNSUPPORTED_FEATURE!>f: @Pure (Int) -> Int<!>): Int = f(3)

<!VIPER_TEXT!>class Consumer<!> {
    fun <!VERIFICATION_SKIPPED!>member<!>(<!UNSUPPORTED_FEATURE!>f: @Pure (Int) -> Int<!>): Int = f(3)
}

fun <!VERIFICATION_SKIPPED!>defaultedCallback<!>(<!UNSUPPORTED_FEATURE!>f: @Pure (Int) -> Int = { it }<!>): Int = f(3)

fun <!VERIFICATION_SKIPPED!>uncheckedCallback<!>(f: (Int) -> Int) {
    applyTwice(<!UNSUPPORTED_FEATURE!>f<!>, 3)
}

fun <!VERIFICATION_SKIPPED!>escape<!>(f: @Pure (Int) -> Int): (Int) -> Int = <!UNSUPPORTED_FEATURE!>f<!>

fun <!VERIFICATION_SKIPPED!>indirectCall<!>() {
    val apply: ((Int) -> Int, Int) -> Int = <!UNSUPPORTED_FEATURE!>::applyTwice<!>
    apply({ throw IllegalStateException() }, 3)
}

fun <!VIPER_TEXT!>wrongApply<!>(f: @Pure (Int) -> Int, x: Int, y: Int): Int {
    postconditions<Int> { r -> r == f(x) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return f(y)<!>
}

fun <A, B> <!VIPER_TEXT!>map<!>(xs: @Unique @Borrowed List<A>, f: @Pure (A) -> B): @Unique List<B> {
    preconditions {
        forAll<Int> { i ->
            triggers(f(xs[i]))
            (i in 0 until xs.size) implies (f(xs[i]) == f(xs[i]))
        }
    }
    postconditions<List<B>> { r ->
        r.size == xs.size
        forAll<Int> { i -> (i in 0 until r.size) implies (r[i] === f(xs[i])) }
        forAll<Int> { i -> (i in 0 until r.size) implies (r[i] == f(xs[i])) }
    }
    val result: @Unique MutableList<B> = mutableListOf()
    var i = 0
    while (i < xs.size) {
        loopInvariants {
            i in 0..xs.size
            result.size == i
            forAll<Int> { j -> (j in 0 until i) implies (result[j] === f(xs[j])) }
            forAll<Int> { j -> (j in 0 until i) implies (result[j] == f(xs[j])) }
            forAll<Int> { j ->
                triggers(f(xs[j]))
                (j in 0 until xs.size) implies (f(xs[j]) == f(xs[j]))
            }
        }
        val next = f(xs[i])
        verify(next == next)
        result.add(next)
        i++
    }
    return result
}

fun <A, B> <!VIPER_TEXT!>applyGeneric<!>(f: @Pure (A) -> B, value: A): B {
    postconditions<B> { result -> result === f(value) }
    return f(value)
}

@Pure fun <T> <!VIPER_TEXT!>identity<!>(value: T): T = value

fun <!VIPER_TEXT!>genericCallback<!>() {
    val a = applyGeneric(::identity, 3)
    val b = applyTwice(::identity, 4)
    refute(false)
    verify(a == 3 && b == 4)
}

// FILE: callback_initializer.kt

import org.jetbrains.kotlin.formver.plugin.Pure

private val setup: Int = error("callback file initialization")

@Pure fun <!VIPER_TEXT!>identityWithInitializer<!>(x: Int): Int = x
