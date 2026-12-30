// DIAGNOSTIC_KINDS
// WITH_STDLIB
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>quotientOfNonNegative<!>(a: Int, b: Int) {
    preconditions { a >= 0; b > 1 }
    verify(a / b >= 0, a / b <= a)
}

fun <!VIPER_TEXT!>quotientOfNegative<!>(a: Int, b: Int) {
    preconditions { a < 0; b > 0 }
    verify(a / b >= a)
}

fun <!VIPER_TEXT!>longQuotient<!>(a: Long, b: Long) {
    preconditions { a >= 0L; b > 1L }
    verify(a / b >= 0L, a / b <= a)
}

fun <!VIPER_TEXT!>narrowedShare<!>(parts: Int, total: Long) {
    preconditions { parts > 0; parts <= total; total <= 1000000L }
    verify((1800000000L * parts / total).toInt() > 0)
}

fun <!VIPER_TEXT!>checkedInt<!>(a: Int, b: Int) {
    preconditions { a >= 0; b > 0 }
    postconditions<Unit> { a / b >= 0; a / b <= a; a % b <= a }
}

fun <!VIPER_TEXT!>checkedLong<!>(a: Long, b: Long) {
    preconditions { a >= 0L; b > 0L }
    postconditions<Unit> { a / b >= 0L; a / b <= a; a % b <= a }
}

fun <!VIPER_TEXT!>floorQuotient<!>(a: Int, b: Int) {
    preconditions { a >= 0; b > 0 }
    postconditions<Unit> { a.floorDiv(b) >= 0; a.floorDiv(b) <= a }
    verify(a.floorDiv(b) >= 0, a.floorDiv(b) <= a)
}

fun <!VIPER_TEXT!>floorQuotientOfNegative<!>(a: Int, b: Int) {
    preconditions { a < 0; b > 0 }
    verify(a.floorDiv(b) >= a)
}

fun <!VIPER_TEXT!>unsignedQuotient<!>(a: UInt, b: UInt) {
    preconditions { b > 0u }
    verify(a / b <= a)
}

fun <!VIPER_TEXT!>smallDividend<!>(a: Int, b: Int) {
    preconditions { a >= 0; a < b }
    verify(a % b == a, a.mod(b) == a)
}

fun <!VIPER_TEXT!>smallUnsignedDividend<!>(a: UInt, b: UInt) {
    preconditions { a < b }
    verify(a % b == a)
}

fun <!VIPER_TEXT!>rejectsSmallerQuotient<!>(a: Int, b: Int) {
    preconditions { a >= 0; b > 1 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a / b < a<!>)
}

fun <!VIPER_TEXT!>rejectsNegativeQuotient<!>(a: Long, b: Long) {
    preconditions { a >= 0L; b > 1L }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a / b < 0L<!>)
}

fun <!VIPER_TEXT!>rejectsPositiveQuotient<!>(a: Int, b: Int) {
    preconditions { a > 0; b > 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a / b >= 1<!>)
}

fun <!VIPER_TEXT!>rejectsUnknownDivisorSign<!>(a: Int, b: Int) {
    preconditions { a >= 0; b != 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a / b >= 0<!>)
}

fun <!VIPER_TEXT!>rejectsFloorAsTruncation<!>(a: Int, b: Int) {
    preconditions { a < 0; b > 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.floorDiv(b) == a / b<!>)
}

fun <!VIPER_TEXT!>rejectsUnsignedSmallerQuotient<!>(a: UInt, b: UInt) {
    preconditions { b > 0u }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a / b < a<!>)
}

fun <!VIPER_TEXT!>rejectsRemainderOfLargerDividend<!>(a: Int, b: Int) {
    preconditions { a >= 0; b > 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a % b == a<!>)
}

fun <!VIPER_TEXT!>rejectsModulusOfNegative<!>(a: Int, b: Int) {
    preconditions { a < b; b > 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.mod(b) == a<!>)
}
