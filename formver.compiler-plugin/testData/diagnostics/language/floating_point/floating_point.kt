// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Reading<!>(val value: Double, val id: Int)

@Pure
fun <!VIPER_TEXT!>half<!>(x: Double): Double = x / 2.0

fun <!VIPER_TEXT!>renumber<!>(r: Reading): Reading {
    postconditions<Reading> { res -> res.id == <!INTEGER_OVERFLOW!>r.id + 1<!> && res.value.equals(r.value) }
    return Reading(r.value, r.id + 1)
}

fun <!VIPER_TEXT!>halved<!>(x: Double): Double {
    postconditions<Double> { r -> r.equals(half(x)) }
    return x / 2.0
}

fun <!VIPER_TEXT!>reflexive<!>(x: Double, f: Float, r: Reading, a: Any) {
    verify(x.equals(x), f.equals(f), r == r)
    verify((x + 1.0).equals(x + 1.0))
    val same = a == a
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>same<!>)
}

fun <!VIPER_TEXT!>operandsInOrder<!>(a: Double, b: Double) {
    var x = a
    val sum = x + run { x = b; 1.0 }
    verify(sum.equals(a + 1.0))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>sum.equals(b + 1.0)<!>)
}

fun <!VIPER_TEXT!>boxedOperandsInOrder<!>(a: Double, b: Double) {
    var x = a
    val same = x.equals(run { x = b; a })
    verify(same)
}

fun <!VIPER_TEXT!>sameComparison<!>(a: Double, b: Double) {
    preconditions { a == b && a < 1.0 }
    val same = a == b
    val below = a < 1.0
    verify(same, below)
}

fun <!VIPER_TEXT!>nullableEquality<!>(a: Double?, b: Double?) {
    preconditions { a == null }
    verify((a == b) == (b == null))
}

fun <!VIPER_TEXT!>nullableSmartCast<!>(a: Double?, b: Double?) {
    preconditions { a == b }
    if (a != null && b != null) {
        val same = a == b
        verify(same)
    }
}

fun <!VIPER_TEXT!>arithmetic<!>(a: Double, b: Float, n: Int): Int {
    preconditions { n >= 0 }
    postconditions<Int> { r -> r == n }
    val c = (a + b) * 2.0 - n
    var d = c
    d++
    d += 1
    val e = -d
    val f = e.toInt() + 1.5f.toLong().toInt() + n.toDouble().toInt()
    if (a < c && b >= 0f && !e.isNaN()) <!OPAQUE_CALL!>println((e / a % c).compareTo(f))<!>
    var i = 0
    while (i < n) {
        loopInvariants { 0 <= i && i <= n }
        d += a
        i++
        refute(false)
    }
    return i
}

fun <!VIPER_TEXT!>identity<!>(x: Double) {
    <!DEPRECATED_IDENTITY_EQUALS, UNSUPPORTED_FEATURE!>x === x<!>
}

fun <!VIPER_TEXT!>selfEquals<!>(x: Double) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x == x<!>)
}

fun <!VIPER_TEXT!>selfEqualsNullable<!>(x: Double?) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x == x<!>)
}

fun <!VIPER_TEXT!>nanEqualsItself<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Double.NaN == Double.NaN<!>)
}

fun <!VIPER_TEXT!>signedZerosBoxed<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>0.0.equals(-0.0)<!>)
}

fun <!VIPER_TEXT!>boxedFromPrimitive<!>(a: Double, b: Double) {
    preconditions { a == b }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.equals(b)<!>)
}

fun <!VIPER_TEXT!>primitiveFromBoxed<!>(a: Double, b: Double) {
    preconditions { a.equals(b) }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
}

fun <!VIPER_TEXT!>dataFromBoxed<!>(r: Reading, s: Reading) {
    preconditions { r.value.equals(s.value) && r.id == s.id }
    val same = r == s
    verify(same)
    refute(false)
}

fun <!VIPER_TEXT!>dataFromPrimitive<!>(r: Reading, s: Reading) {
    preconditions { r.value == s.value && r.id == s.id }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == s<!>)
}

fun <!VIPER_TEXT!>signedZerosPrimitive<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>0.0 == -0.0<!>)
}

fun <!VIPER_TEXT!>smartCastFromBoxed<!>(a: Any, b: Double) {
    if (a is Double && a.equals(b)) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
    }
}

fun <!VIPER_TEXT!>commutativity<!>(a: Double, b: Double) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(a + b).equals(b + a)<!>)
}

fun <!VIPER_TEXT!>totality<!>(a: Double, b: Double) {
    preconditions { !(a < b) }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a >= b<!>)
}

fun <!VIPER_TEXT!>floatIsNotDouble<!>(a: Float) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.toDouble().equals(a)<!>)
}

fun <!VIPER_TEXT!>nullIsNoDouble<!>(a: Double?, b: Double?) {
    preconditions { a == null && b != null }
    verify(!(a == b))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
}

fun <!VIPER_TEXT!>nullableOperandsInOrder<!>(a: Double?) {
    preconditions { a != null }
    var x = a
    var count = 0
    val same = x == run { x = null; count++; null as Double? }
    verify(count == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>same<!>)
}

fun <!VIPER_TEXT!>conditionalOperand<!>(a: Double?, c: Boolean, x: Double) {
    preconditions { a == null }
    val same = a == (if (c) x else x)
    verify(!same)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>same<!>)
}

fun <T : Double?> <!VIPER_TEXT!>boundedNullable<!>(a: T, b: T) {
    preconditions { a == null && b == null }
    verify(a == b)
}

fun <T : <!FINAL_UPPER_BOUND!>Double<!>> <!VIPER_TEXT!>boundedReflexive<!>(a: T, b: Any) {
    preconditions { a.equals(b) }
    val same = a == b
    verify(same)
}

<!VIPER_TEXT!>class Threshold<!> : Comparable<Double> {
    override fun <!VIPER_TEXT!>compareTo<!>(other: Double): Int {
        preconditions { other.equals(0.0) }
        return 0
    }
}

fun <!VIPER_TEXT!>userComparisonIsACall<!>(t: Threshold) {
    val below = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>t < 1.0<!>
}
