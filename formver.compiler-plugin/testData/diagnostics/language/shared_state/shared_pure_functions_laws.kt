// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Range<!>(var low: Int, var high: Int) {
    init { require(low < high) }
    @Law @Pure fun ordered(): Boolean = isBelow(high)
    @Pure fun <!VIPER_TEXT!>isBelow<!>(bound: Int): Boolean = low < bound
}

@Pure fun <!VIPER_TEXT!>share<!>(r: @Borrowed Range): Int {
    preconditions { r.low >= 0 }
    postconditions<Int> { r.high > r.low }
    return 100 / r.high
}

@Pure fun <!VIPER_TEXT!>unguarded<!>(r: Range): Int = <!DIVISION_BY_ZERO!>100 / r.low<!>

fun <!VIPER_TEXT!>callsShare<!>(r: Range) {
    preconditions { r.low >= 0; share(r) != 7 }
    val s = share(r)
    verify(s != 7)
    verify(r.ordered())
    refute(false)
}

fun <!VIPER_TEXT!>between<!>(r: Range, low: Int, high: Int) {
    preconditions { 0 <= low && low < high }
    r.low = low
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>share(r)<!>
    r.high = high
}

fun <!VIPER_TEXT!>verifyBetween<!>(r: Range, low: Int, high: Int) {
    preconditions { 0 <= low && low < high }
    r.low = low
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>share(r)<!> == share(r))
    r.high = high
}

fun <!VIPER_TEXT!>lawBetween<!>(r: Range, other: Range, low: Int, high: Int) {
    preconditions { r !== other && low < high }
    r.low = low
    verify(other.ordered() && other.isBelow(other.high))
    verify(r.isBelow(high))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r.ordered()<!>)
    r.high = high
}

fun <!VIPER_TEXT!>otherBetween<!>(r: Range, other: Range, low: Int, high: Int) {
    preconditions { r !== other && low < high && other.low >= 0 }
    r.low = low
    share(other)
    r.high = high
}

fun <!VIPER_TEXT!>ownedRange<!>(r: @Unique @Borrowed Range) {
    preconditions { r.low >= 0 }
    share(r)
    r.high = r.low
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>share(r)<!>
    r.high = r.low + 1
}

<!VIPER_TEXT!>class Filled<!>(var n: Int, var buffer: @Unique Array<Any?>) {
    init { require(n == 1 && buffer.size == 1 && buffer[0] != null) }
    @Law @Pure fun filled(): Boolean = n == 1 && buffer.size == 1 && buffer[0] != null
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>@Pure fun <!VIPER_TEXT!>elementLaw<!>(f: Filled): Int {
    postconditions<Int> { it == 1 }
    return f.n
}<!>

@Pure fun <!VIPER_TEXT!>count<!>(f: Filled): Int = f.n

fun <!VIPER_TEXT!>callsCount<!>(f: Filled) {
    verify(count(f) == 1)
}

fun <!VIPER_TEXT!>throwsUnlessSmall<!>(r: Range) {
    preconditions { r.low >= 0 }
    throwsOnlyIf { share(r) > 10 }
    if (share(r) > 10) throw IllegalStateException()
}

sealed <!VIPER_TEXT!>class Shape<!>(var width: Int) {
    init { require(width >= 0) }
    @Law @Pure fun wide(): Boolean = width >= 0
}

<!VIPER_TEXT!>class Square<!>(width: Int, var tag: Int) : Shape(width) {
    init { require(tag > 0 && width < 10) }
    @Law @Pure fun tagged(): Boolean = tag > 0
    @Law @Pure fun narrow(): Boolean = width < 10
}

@Pure fun <!VIPER_TEXT!>widthOf<!>(s: @Borrowed Shape): Int {
    postconditions<Int> { it >= 0 }
    return s.width
}

@Pure fun <!VIPER_TEXT!>tagOf<!>(s: @Borrowed Square): Int {
    postconditions<Int> { it > 0 }
    return s.tag
}

fun <!VIPER_TEXT!>ownedBase<!>(s: @Unique @Borrowed Shape, q: Square) {
    verify(widthOf(s) >= 0 && widthOf(q) >= 0 && tagOf(q) > 0)
}

fun <!VIPER_TEXT!>repair<!>(q: @Unique @Borrowed Square) {
    q.width = -1
    val narrow = q.narrow()
    q.width = 1
    verify(narrow)
    tagOf(q)
    q.tag = 0
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>tagOf(q)<!>
    q.tag = 1
}
