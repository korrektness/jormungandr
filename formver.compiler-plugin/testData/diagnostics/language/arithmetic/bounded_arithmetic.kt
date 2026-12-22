// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>addUnbounded<!>(x: Int): Int = x + 1
fun <!VIPER_TEXT!>addExact<!>(x: Int): Int {
    preconditions { x < 2147483647 }
    postconditions<Int> { it == x + 1 }
    val r = x + 1
    refute(false)
    return r
}
fun <!VIPER_TEXT!>multiplyExact<!>(x: Int, y: Long): Long {
    preconditions { 0 <= x; x <= 1000; 0L <= y; y <= 1000L }
    postconditions<Long> { it <= 1000000L }
    return x * y
}
fun <!VIPER_TEXT!>resultInRange<!>(x: Int, y: Int) {
    val r = x * y
    verify(-2147483648 <= r, r <= 2147483647)
    verify(r == x * y)
    refute(false)
}
fun <!VIPER_TEXT!>successorNotGreater<!>(x: Int) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x + 1 > x<!>)
}
fun <!VIPER_TEXT!>successorAtMaxUnknown<!>(x: Int) {
    preconditions { x == 2147483647 }
    refute(false)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x + 1 == -2147483648<!>)
}

fun <!VIPER_TEXT!>negate<!>(x: Int): Int = -x
fun <!VIPER_TEXT!>negateNotNonNegative<!>(x: Int): Int {
    preconditions { x <= 0 }
    postconditions<Int> { it >= 0 }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return -x<!>
}
fun <!VIPER_TEXT!>negateExact<!>(x: Long): Long {
    preconditions { x <= 0L; x > -100L }
    postconditions<Long> { it >= 0L }
    return -x
}
fun <!VIPER_TEXT!>divideExact<!>(x: Int, y: Int): Int {
    preconditions { y == 3 || y == -1 && x > -2147483648 }
    postconditions<Int> { (x >= 0 && y == 3) implies (it >= 0 && it <= x) }
    return x / y
}
fun <!VIPER_TEXT!>divideMinimum<!>(x: Int): Int = x / -1
fun <!VIPER_TEXT!>divideByZero<!>(x: Int): Int = <!DIVISION_BY_ZERO, DIVISION_BY_ZERO!>x / 0<!>
fun <!VIPER_TEXT!>floorDivideMinimum<!>(x: Int): Int = x.floorDiv(-1)
fun <!VIPER_TEXT!>floorDivideByZero<!>(x: Int): Int = <!DIVISION_BY_ZERO, DIVISION_BY_ZERO!>x.floorDiv(0)<!>

fun <!VIPER_TEXT!>steps<!>(x: Int, b: Byte, u: UInt): Int {
    var i = x
    i++
    i += 2
    --i
    var c = b
    c++
    var v = u
    v--
    return i
}
fun <!VIPER_TEXT!>stepExact<!>(b: Byte): Byte {
    preconditions { b == 5.toByte() }
    var c = b
    c++
    verify(c == 6.toByte())
    refute(false)
    return c
}
fun <!VIPER_TEXT!>charAdd<!>(c: Char): Char = c + 1
fun <!VIPER_TEXT!>charAddExact<!>(c: Char) {
    preconditions { c == 'a' }
    verify(c + 1 == 'b')
}
fun <!VIPER_TEXT!>charSubtractNotSmaller<!>(c: Char) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c - 1 < c<!>)
}
fun <!VIPER_TEXT!>unsignedSubtract<!>(x: UInt, y: UInt): UInt = x - y
fun <!VIPER_TEXT!>unsignedSubtractExact<!>(x: ULong, y: ULong): ULong {
    preconditions { y <= x }
    postconditions<ULong> { it <= x }
    return x - y
}
fun <!VIPER_TEXT!>unsignedSubtractNotSmaller<!>(x: UInt, y: UInt): UInt {
    postconditions<UInt> { it <= x }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return x - y<!>
}
fun <!VIPER_TEXT!>narrow<!>(x: Long, i: Int): Int {
    val b = i.toByte()
    val u = i.toUInt()
    val c = u.toInt()
    return x.toInt()
}
fun <!VIPER_TEXT!>narrowExact<!>(x: Long): Int {
    preconditions { 0L <= x; x <= 100L }
    postconditions<Int> { it.toLong() == x }
    return x.toInt()
}
fun <!VIPER_TEXT!>narrowNotExact<!>(x: Long): Int {
    postconditions<Int> { it.toLong() == x }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return x.toInt()<!>
}

@Pure fun <!VIPER_TEXT!>pureSuccessor<!>(x: Int): Int = x + 1
fun <!VIPER_TEXT!>pureInSpecification<!>(x: Int): Int {
    postconditions<Int> { it == pureSuccessor(x) }
    return x + 1
}
fun <!VIPER_TEXT!>lambdas<!>(x: Int): Int = listOf(x).map { it + 1 }.size
inline fun <!VIPER_TEXT!>applied<!>(x: Int, f: (Int) -> Int): Int = f(x) + 1
fun <!VIPER_TEXT!>inlined<!>(x: Int): Int = applied(x) { it * it }
<!VIPER_TEXT!>class Counter<!>(var count: Int) {
    val next = count + 1
    fun <!VIPER_TEXT!>increment<!>() {
        count++
    }
}
fun <!VIPER_TEXT!>defaulted<!>(x: Int, y: Int = x + 1): Int = y
fun <!VIPER_TEXT!>callDefaulted<!>(x: Int): Int = defaulted(x)

fun <!VIPER_TEXT!>checkedPrecondition<!>(x: Int) {
    preconditions { <!INTEGER_OVERFLOW!>x + 1<!> > 0 }
}
fun <!VIPER_TEXT!>checkedPostcondition<!>(x: Int): Int {
    postconditions<Int> { it == <!INTEGER_OVERFLOW!>x + 1<!> }
    return x + 1
}
fun <!VIPER_TEXT!>checkedInvariant<!>(n: Int) {
    var i = 0
    while (i < 10) {
        loopInvariants { <!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!><!INTEGER_OVERFLOW!>n + 1<!> > i<!> }
        i++
    }
}
fun <!VIPER_TEXT!>checkedQuantifier<!>() {
    verify(forAll<Int> { <!INTEGER_OVERFLOW!>it + 1<!> > it })
}
<!INTEGER_OVERFLOW!>@Pure fun <!VIPER_TEXT!>checkedMeasure<!>(n: Int): Int {
    preconditions { decreases(n + 1) }
    return if (n <= 0) 0 else checkedMeasure(n - 1)
}<!>
<!VIPER_TEXT!>class CheckedLaw<!>(val x: Int) {
    @Law @Pure fun grows(): Boolean = <!INTEGER_OVERFLOW!>x + 1<!> > x
}
