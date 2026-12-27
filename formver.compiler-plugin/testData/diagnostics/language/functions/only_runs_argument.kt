// DIAGNOSTIC_KINDS
// LANGUAGE: +MultiPlatformProjects
// FULL_JDK

// MODULE: common
// FILE: common.kt

import org.jetbrains.kotlin.formver.plugin.*

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>assert<!>(condition: () -> Boolean)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>direct<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>twice<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>writes<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>leaks<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>callsWriter<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>writesInDefault<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>returnsFromThrow<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>returnsFromNothing<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>readsLocked<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>locks<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!VIPER_TEXT!>unmarked<!>(action: () -> Unit)

@OnlyRunsArgument
expect fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>returnsValue<!>(action: () -> Int): Int

@OnlyRunsArgument
fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>common<!>(action: () -> Unit) {}

expect fun <!VIPER_TEXT!>opaque<!>(condition: () -> Boolean)

<!VIPER_TEXT!>class Counter<!>(var n: Int)

fun <!VIPER_TEXT!>keepsSharedVar<!>(c: Counter) {
    val before = c.n
    assert { c.n >= 0 }
    verify(c.n == before)
}

fun <!VIPER_TEXT!>ordinaryCallForgets<!>(c: Counter) {
    val before = c.n
    opaque { c.n >= 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == before<!>)
}

fun <!VIPER_TEXT!>functionValueForgets<!>(c: Counter, condition: () -> Boolean) {
    val before = c.n
    assert(condition)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == before<!>)
}

fun <!VIPER_TEXT!>conditionIsNotKnown<!>(c: Counter) {
    assert { c.n >= 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n >= 0<!>)
}

fun <!VIPER_TEXT!>lambdaWrites<!>(c: Counter) {
    c.n = 0
    direct { c.n = 1 }
    verify(c.n == 0 || c.n == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 0<!>)
}

fun <!VIPER_TEXT!>lambdaMayNotRun<!>(c: Counter) {
    c.n = 0
    direct { c.n = 1 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>lambdaCallsUnknown<!>(c: Counter) {
    val before = c.n
    direct { opaque { true } }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == before<!>)
}

fun <!VIPER_TEXT!>lambdaWritesLocal<!>() {
    var x = 0
    direct { x = 1 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x == 0<!>)
}

fun <!VIPER_TEXT!>bodyKnowsTheCall<!>(a: Array<Any?>) {
    preconditions { a.size == 2 }
    assert { a[1] == null }
    assert { <!POSSIBLE_INDEX_OUT_OF_BOUND!>a[2]<!> == null }
}

fun <!VIPER_TEXT!>ownedElsewhere<!>(c: Counter): Int {
    val before = c.n
    val own: @Unique Array<Any?> = arrayOfNulls<Any?>(2)
    own[0] = c
    assert { c.n >= 0 }
    verify(c.n == before, own[0] === c)
    return before
}

fun <!VIPER_TEXT!>capturesOwned<!>(): Int {
    val own = Counter(3)
    assert { own.n == 3 }
    verify(own.n == 3)
    return own.n
}

fun <!VIPER_TEXT!>afterCatch<!>(c: Counter) {
    val before = c.n
    try {
        assert { c.n >= 0 }
    } catch (e: AssertionError) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == before<!>)
    }
}

<!VIPER_TEXT!>class Range<!>(var low: Int, var high: Int) {
    init { require(low <= high) }

    @Law @Pure
    fun ordered(): Boolean = low <= high

    fun <!VIPER_TEXT!>breaksLawAtCall<!>() {
        preconditions { low < Int.MAX_VALUE }
        low = high + 1
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>assert { true }<!>
        low = high
    }
}

// MODULE: jvm()()(common)
// FILE: jvm.kt

import org.jetbrains.kotlin.formver.plugin.*

val <!VIPER_TEXT!>ENABLED<!>: Boolean = Counter(0).n == 0

// VACUOUS: failed failed EXIT
fun <!VIPER_TEXT!>failed<!>() {
    throw AssertionError("Assertion failed")
}

@OnlyRunsArgument
actual inline fun <!VIPER_TEXT!>assert<!>(condition: () -> Boolean) {
    if (<!OPAQUE_CALL!>ENABLED<!> && !condition()) failed()
}

@OnlyRunsArgument
actual fun <!VIPER_TEXT!>direct<!>(action: () -> Unit) = action.invoke()

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>twice<!>(action: () -> Unit) {
    action()
    action.invoke()
}

val <!VIPER_TEXT!>runs<!> = Counter(0)

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>writes<!>(action: () -> Unit) {
    <!OPAQUE_CALL!>runs<!>.n = 1
    action()
}

<!VIPER_TEXT!>class Slot<!>(var action: (() -> Unit)?)

val <!VIPER_TEXT!>stored<!> = Slot(null)

fun <!VIPER_TEXT!>store<!>(action: () -> Unit) {
    <!OPAQUE_CALL!>stored<!>.action = action
}

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>leaks<!>(action: () -> Unit) {
    store(action)
}

fun <!VIPER_TEXT!>count<!>() {
    <!OPAQUE_CALL!>runs<!>.n = 1
}

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>callsWriter<!>(action: () -> Unit) {
    count()
}

fun <!VIPER_TEXT!>helper<!>(ignored: Unit = count()) {}

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>writesInDefault<!>(action: () -> Unit) {
    helper()
}

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>returnsFromThrow<!>(action: () -> Unit) {
    throw run<Throwable> { <!OPAQUE_CALL!>runs<!>.n = 1; return }
}

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>returnsFromNothing<!>(action: () -> Unit) {
    run<Nothing> { <!OPAQUE_CALL!>runs<!>.n = 1; return }
}

@get:Synchronized
val flag = true

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>readsLocked<!>(action: () -> Unit) {
    if (<!OPAQUE_CALL!>flag<!>) action()
}

@OnlyRunsArgument
@Synchronized
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>locks<!>(action: () -> Unit) = action()

actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>unmarked<!>(action: () -> Unit) {}

@OnlyRunsArgument
actual fun <!INVALID_ONLY_RUNS_ARGUMENT, VIPER_TEXT!>returnsValue<!>(action: () -> Int): Int = action()

actual fun <!VIPER_TEXT!>opaque<!>(condition: () -> Boolean) {
    <!OPAQUE_CALL!>runs<!>.n = 1
}
