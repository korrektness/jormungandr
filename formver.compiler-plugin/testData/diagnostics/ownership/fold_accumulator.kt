// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Tally<!> { var n: Int = 0 }

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>readsAfterFold<!>(values: List<Int>, start: @Unique Tally) {
    val end = <!OPAQUE_CALL!>values.fold(start) <!UNSUPPORTED_FEATURE, VERIFICATION_SKIPPED!>{ tally, _ -> tally }<!><!>
    val before = <!INVALID_MOVED_ACCESS!>start<!>.n
    end.n = before + 1
    verify(<!INVALID_MOVED_ACCESS!>start.n<!> == before)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>readsAfterArrayFold<!>(values: IntArray, start: @Unique Tally) {
    val end = values.fold(start) { tally, _ -> tally }
    val before = <!INVALID_MOVED_ACCESS!>start<!>.n
    end.n = before + 1
    verify(<!INVALID_MOVED_ACCESS!>start.n<!> == before)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>foldsBorrowed<!>(values: List<Int>, start: @Borrowed Tally): Tally =
    <!EXIT_UNIQUENESS_INCONSISTENCY, OPAQUE_CALL!>values.fold(<!LOCALITY_MISMATCH!>start<!>) { _, _ -> Tally() }<!>

fun <!VIPER_TEXT!>sharesLocal<!>(values: List<Int>) {
    val start = Tally()
    val end = <!OPAQUE_CALL!>values.fold(start) { tally, _ -> tally }<!>
    val before = start.n
    end.n = before + 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>start.n == before<!>)
}

fun <!VIPER_TEXT!>givesUpStart<!>(values: List<Int>, start: @Unique Tally): Tally =
    <!OPAQUE_CALL!>values.fold(start) <!UNSUPPORTED_FEATURE, VERIFICATION_SKIPPED!>{ tally, _ -> tally }<!><!>
