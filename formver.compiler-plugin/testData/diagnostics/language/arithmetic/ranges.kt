// FULL_JDK
// WITH_STDLIB
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>inclusive<!>(x: Int) {
    if (x in 2..36) verify(2 <= x && x <= 36) else verify(x < 2 || x > 36)
}

fun <!VIPER_TEXT!>exclusive<!>(x: Int, n: Int) {
    if (x in 0 until n) verify(0 <= x && x < n) else verify(x < 0 || x >= n)
    if (x in 0..<n) verify(x < n)
}

fun <!VIPER_TEXT!>inclusiveReachesBound<!>(x: Int, n: Int) {
    if (x in 0..n) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x < n<!>)
}

fun <!VIPER_TEXT!>notIn<!>(x: Int) {
    if (x !in 0..9) verify(x < 0 || x > 9) else verify(0 <= x && x <= 9)
}

fun <!VIPER_TEXT!>longInIntRange<!>(v: Long): Int {
    if (v !in 0..Int.MAX_VALUE) throw IllegalArgumentException()
    return v.toInt()
}

fun <!VIPER_TEXT!>intInLongRange<!>(x: Int, limit: Long) {
    if (x in 0L..limit) verify(x.toLong() <= limit)
}

fun <!VIPER_TEXT!>whenSubject<!>(x: Int): Int {
    postconditions<Int> { result -> result in 0..2 }
    return when (x) {
        in Int.MIN_VALUE..-1 -> 0
        in 0 until 10 -> 1
        else -> 2
    }
}

fun <!VIPER_TEXT!>charInclusive<!>(c: Char) {
    if (c in '0'..'9') verify('0' <= c && c <= '9') else verify(c < '0' || c > '9')
    if (c !in 'a'..'f') verify(c < 'a' || c > 'f')
}

fun <!VIPER_TEXT!>charExclusive<!>(c: Char, end: Char) {
    if (c in 'a'..<end) verify('a' <= c && c < end)
    if (c in 'a' until end) verify(c < end) else verify(c < 'a' || c >= end)
}

fun <!VIPER_TEXT!>charInclusiveReachesBound<!>(c: Char) {
    if (c in 'a'..'f') verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c < 'f'<!>)
}

fun <!VIPER_TEXT!>charWhenSubject<!>(c: Char): Int {
    postconditions<Int> { result -> (result == 1) == (c in '0'..'9') }
    return when (c) {
        in '0'..'9' -> 1
        else -> 0
    }
}

fun <!VIPER_TEXT!>boundsBeforeElement<!>(): Int {
    var log = 0
    val inside = run { log = log * 10 + 3; 5 } in run { log = log * 10 + 1; 0 }..run { log = log * 10 + 2; 9 }
    verify(inside, log == 123)
    return log
}

fun <!VIPER_TEXT!>atLeast<!>(requested: Int, minimum: Int) {
    val capacity = requested.coerceAtLeast(minimum)
    verify(capacity >= requested, capacity >= minimum)
    verify(capacity == if (requested < minimum) minimum else requested)
}

fun <!VIPER_TEXT!>atLeastIsNotStrict<!>(requested: Int) {
    val capacity = requested.coerceAtLeast(10)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>capacity > requested<!>)
}

fun <!VIPER_TEXT!>atMost<!>(v: Long, max: Long) {
    val c = v.coerceAtMost(max)
    verify(c <= max, c == v || c == max)
}

fun <!VIPER_TEXT!>inLiteralBounds<!>(v: Long): Long {
    postconditions<Long> { result -> -5L <= result && result <= 5L && (v in -5L..5L) implies (result == v) }
    return v.coerceIn(-5L, 5L)
}

fun <!VIPER_TEXT!>inBoundsThrowsWhenEmpty<!>(v: Int, min: Int, max: Int): Int {
    val c = v.coerceIn(maximumValue = max, minimumValue = min)
    verify(min <= max, c in min..max)
    return c
}

fun <!VIPER_TEXT!>namedBoundsInWrittenOrder<!>() {
    var log = 0
    val c = run { log = 1; 7 }.coerceIn(
        maximumValue = run { log = log * 10 + 2; 5 },
        minimumValue = run { log = log * 10 + 3; 1 },
    )
    verify(log == 123, c == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c == 1<!>)
}

fun <!VIPER_TEXT!>firstThrowStopsNamedBounds<!>(fail: Boolean) {
    var log = 0
    try {
        7.coerceIn(
            maximumValue = run { log = 1; if (fail) throw IllegalArgumentException(); 5 },
            minimumValue = run { log = 2; 1 },
        )
    } catch (_: IllegalArgumentException) {
        verify(log == 1)
    }
    verify(log == if (fail) 1 else 2)
}

fun <!VIPER_TEXT!>invalidNamedBounds<!>(x: Int): Int {
    postconditions<Int> { result -> result == 0 }
    return try { x.coerceIn(maximumValue = 1, minimumValue = 5) } catch (_: IllegalArgumentException) { 0 }
}

fun <!VIPER_TEXT!>namedBoundsInSpec<!>(x: Long): Long {
    postconditions<Long> { result -> result == x.coerceIn(maximumValue = 5L, minimumValue = 1L) }
    return if (x < 1L) 1L else if (x > 5L) 5L else x
}

fun <!VIPER_TEXT!>coercionInSpec<!>(x: Int): Int {
    postconditions<Int> { result -> result == x.coerceAtLeast(0) }
    return if (x < 0) 0 else x
}

<!VIPER_TEXT!>class Calls<!>(var n: Int)

fun <!VIPER_TEXT!>recorded<!>(calls: Calls, value: Int): Int {
    postconditions<Int> { it == value && calls.n == 1 }
    calls.n = 1
    return value
}

fun <!VIPER_TEXT!>recordedChar<!>(calls: @Unique @Borrowed Calls, value: Char): Char {
    postconditions<Char> { calls.n == 1 }
    calls.n = 1
    return value
}

fun <!VIPER_TEXT!>upperEndLeftOut<!>(calls: Calls, x: Int) {
    calls.n = 0
    val inside = x in 5..recorded(calls, 9)
    verify(inside == (5 <= x && x <= 9))
    verify(x < 5 || calls.n == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>calls.n == 1<!>)
}

fun <!VIPER_TEXT!>upperEndLeftOutOfWhen<!>(calls: Calls, x: Int) {
    calls.n = 0
    when (x) {
        in 5 until recorded(calls, 9) -> verify(calls.n == 1)
        else -> verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>calls.n == 1<!>)
    }
}

fun <!VIPER_TEXT!>upperEndLeftOutOfCharRange<!>(calls: @Unique @Borrowed Calls, x: Char) {
    calls.n = 0
    val inside = x in 'k'..recordedChar(calls, 'z')
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>calls.n == 1<!>)
}

fun <!VIPER_TEXT!>upperEndEvaluated<!>(calls: Calls, x: Int) {
    calls.n = 0
    val inside = x + 1 in 5..recorded(calls, 9)
    verify(calls.n == 1, inside == (5 <= x + 1 && x + 1 <= 9))
}

fun <!VIPER_TEXT!>arrayRecorded<!>(calls: @Unique @Borrowed Calls): IntArray {
    postconditions<IntArray> { calls.n == 1 }
    calls.n = 1
    return intArrayOf(1)
}

fun <!VIPER_TEXT!>receiverOfIndicesLeftOut<!>(calls: @Unique @Borrowed Calls, x: Int) {
    calls.n = 0
    val inside = <!OPAQUE_CALL!>x in <!OPAQUE_CALL!>arrayRecorded(calls).indices<!><!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>calls.n == 1<!>)
}

<!VIPER_TEXT!>class Version<!>(val n: Int) : Comparable<Version> {
    override fun <!VIPER_TEXT!>compareTo<!>(other: Version): Int = if (n < other.n) -1 else if (n == other.n) 0 else 1
}

fun <!VIPER_TEXT!>latest<!>(): Version = Version(9)

fun <!VERIFICATION_SKIPPED!>programRange<!>(low: Version, x: Version): Boolean = <!OPAQUE_CALL!>x in <!OPAQUE_CALL!>low..<!UNSUPPORTED_FEATURE!>latest()<!><!><!>

fun <!VERIFICATION_SKIPPED!>elementReassigns<!>() {
    var y = 0
    val inside = y++ in <!UNSUPPORTED_FEATURE!>y<!>..5
    verify(inside)
}

fun <!VERIFICATION_SKIPPED!>upperEndReassigns<!>() {
    var y = 0
    val inside = <!UNSUPPORTED_FEATURE!>y<!> in 0..y++
    verify(!inside)
}

fun <!VIPER_TEXT!>upperEndInSpecification<!>(xs: @Immutable List<Int>, i: Int) {
    preconditions { i in 0 until xs.size }
    verify(0 <= i, i < xs.size)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>i + 1 < xs.size<!>)
}
