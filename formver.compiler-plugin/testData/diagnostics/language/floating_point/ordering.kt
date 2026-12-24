// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
import org.jetbrains.kotlin.formver.plugin.*

typealias Dose = Double

fun <!VIPER_TEXT!>cappedDose<!>(x: Dose, cap: Dose): Dose {
    preconditions { !x.isNaN() && !cap.isNaN() }
    postconditions<Dose> { r -> r <= cap && r <= x }
    return x.coerceAtMost(cap)
}

fun <!VIPER_TEXT!>cappedAtLiteral<!>(x: Double) {
    preconditions { x == x }
    verify(x.coerceAtMost(10.0) <= 10.0)
}

fun <!VIPER_TEXT!>cappedNaN<!>(x: Double, cap: Double) {
    preconditions { !cap.isNaN() }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.coerceAtMost(cap) <= cap<!>)
}

fun <!VIPER_TEXT!>cappedAtNaN<!>(x: Double, cap: Double) {
    preconditions { !x.isNaN() }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.coerceAtMost(cap) <= cap<!>)
}

fun <!VIPER_TEXT!>raisedFloat<!>(x: Float, min: Float) {
    preconditions { !x.isNaN() && !min.isNaN() }
    val r = x.coerceAtLeast(min)
    verify(r >= min, r >= x, r.equals(x) || r.equals(min))
}

fun <!VIPER_TEXT!>raisedNaN<!>(x: Float, min: Float) {
    preconditions { !min.isNaN() }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.coerceAtLeast(min) >= min<!>)
}

fun <!VIPER_TEXT!>clampedByLiterals<!>(x: Double): Double {
    preconditions { !x.isNaN() }
    postconditions<Double> { r -> r.equals(x.coerceIn(-2.5, 5.0)) && -2.5 <= r && r <= 5.0 }
    return x.coerceIn(maximumValue = 5.0, minimumValue = -2.5)
}

fun <!VIPER_TEXT!>clampedNaN<!>(x: Double) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.coerceIn(-2.5, 5.0) <= 5.0<!>)
}

fun <!VIPER_TEXT!>clampThrows<!>(x: Double, min: Double, max: Double) {
    preconditions { min > max }
    val completed = try { x.coerceIn(min, max); true } catch (_: IllegalArgumentException) { false }
    verify(!completed)
}

fun <!VIPER_TEXT!>clampToNaNCompletes<!>(x: Double, min: Double, max: Double) {
    preconditions { min.isNaN() }
    val completed = try { x.coerceIn(min, max); true } catch (_: IllegalArgumentException) { false }
    verify(completed)
}

fun <!VIPER_TEXT!>clampOrdersBounds<!>(x: Double, min: Double, max: Double) {
    preconditions { !min.isNaN() && !max.isNaN() }
    try { x.coerceIn(min, max) } catch (_: IllegalArgumentException) { return }
    verify(min <= max)
}

fun <!VIPER_TEXT!>nanComparesFalse<!>(x: Double, y: Double) {
    preconditions { x.isNaN() }
    verify(!(x < y), !(x <= y), !(x > y), !(x >= y), !(x == y), !(y < x), !(y <= x), !(y == x), x != x)
}

fun <!VIPER_TEXT!>orderLaws<!>(x: Double, y: Double, z: Double) {
    preconditions { x <= y && y <= z }
    verify(x <= z, z >= x, !(z < x), (x < z) || x == z)
}

fun <!VIPER_TEXT!>totalWithoutNaN<!>(x: Double, y: Double) {
    preconditions { !x.isNaN() && !y.isNaN() }
    verify((x < y) || (x == y) || (x > y))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(x < y) || (x > y)<!>)
}

fun <!VIPER_TEXT!>totalWithNaN<!>(x: Double, y: Double) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(x <= y) || (y <= x)<!>)
}

fun <!VIPER_TEXT!>signedZeros<!>(x: Double) {
    preconditions { x == 0.0 }
    verify(x == -0.0, -0.0 >= 0.0, 0.0f == -0.0f)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>-0.0 < 0.0<!>)
}

fun <!VIPER_TEXT!>signedZerosDiffer<!>(x: Double) {
    preconditions { x == 0.0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.equals(0.0)<!>)
}

fun <!VIPER_TEXT!>literalOrder<!>() {
    verify(1.0 < 2.0, -2.0 < -1.0, -1.0 < 1e-300, 0.1f < 0.2f)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>0.1 > 0.2<!>)
}

fun <!VIPER_TEXT!>strictFromFinite<!>(x: Double) {
    preconditions { !x.isNaN() }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x < x + 1.0<!>)
}

fun <!VIPER_TEXT!>infinityMayBeReached<!>(x: Double) {
    preconditions { !x.isNaN() }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x <= 1.7976931348623157E308<!>)
}

fun <!VIPER_TEXT!>compareToIsTotalOrder<!>(x: Double, y: Double) {
    preconditions { x == y }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.compareTo(y) == 0<!>)
}

fun <!VIPER_TEXT!>orderingFromCompareTo<!>(x: Double, y: Double) {
    preconditions { x.compareTo(y) <= 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x <= y<!>)
}

fun <!VIPER_TEXT!>genericCoercion<!>(x: Double, cap: Double) {
    preconditions { !x.isNaN() && !cap.isNaN() }
    val r = <!OPAQUE_CALL!>x.coerceAtMost<Double>(cap)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r <= cap<!>)
}

fun <T : <!FINAL_UPPER_BOUND!>Double<!>> <!VIPER_TEXT!>boundedOrder<!>(x: T, y: T) {
    preconditions { !x.isNaN() && !y.isNaN() }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(x <= y) || (y <= x)<!>)
}

fun <!VIPER_TEXT!>smartCastOrder<!>(x: Any, y: Double) {
    if (x is Double && !x.isNaN() && !y.isNaN()) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(x <= y) || (y <= x)<!>)
    }
}

fun <!VIPER_TEXT!>nullableOrder<!>(x: Double?, y: Double?) {
    preconditions { x != null && y != null && x < y }
    verify(x != y, x != null && y != null && !(y <= x))
}

fun <!VIPER_TEXT!>nullableNaN<!>(x: Double?) {
    preconditions { x != null }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x == x<!>)
}

fun <!VIPER_TEXT!>mixedWidths<!>(x: Float, y: Double) {
    preconditions { !x.isNaN() && !y.isNaN() }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(x < y) || (x >= y)<!>)
}

fun <!VIPER_TEXT!>mixedInteger<!>(x: Double) {
    preconditions { x < 1.0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x < 1<!>)
}

fun <!VIPER_TEXT!>coercionInOrder<!>(x: Double) {
    preconditions { !x.isNaN() }
    var log = 0
    val r = run { log = 1; x }.coerceIn(
        maximumValue = run { log = log * 10 + 2; 5.0 },
        minimumValue = run { log = log * 10 + 3; 1.0 },
    )
    verify(log == 123, 1.0 <= r, r <= 5.0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r < 5.0<!>)
}

fun <!VIPER_TEXT!>platformOperand<!>(x: java.util.concurrent.atomic.AtomicReference<Double>, cap: Double) {
    val r = <!OPAQUE_CALL!>x.get()<!>.coerceAtMost(cap)
    verify(!(r > cap))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r <= cap<!>)
}

@Pure
fun <!VIPER_TEXT!>limit<!>(x: Double, cap: Double): Double = if (x.isNaN() || cap.isNaN()) 0.0 else x.coerceAtMost(cap)

fun <!VIPER_TEXT!>limited<!>(x: Double, cap: Double) {
    preconditions { cap >= 0.0 }
    verify(limit(x, cap) <= cap)
}
