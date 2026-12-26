// DIAGNOSTIC_KINDS
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalIteratorArraySpecs.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Slot<!>(var value: Int)

fun <!VIPER_TEXT!>iterates<!>() {
    for (i in <!OPAQUE_CALL, OPAQUE_CALL, UNCHECKED_LIBRARY_CALL!>0..3<!>) {
        verify(i > 5)
    }
}

fun <!VIPER_TEXT!>reads<!>(a: Array<Int>): Int = a[1]

fun <!VIPER_TEXT!>readsFirst<!>(a: Array<Int>): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0]<!>

fun <!VIPER_TEXT!>stores<!>(a: Array<Slot>, slot: @Unique @Borrowed Slot) {
    a[1] = slot
}

fun <!VIPER_TEXT!>storesFirst<!>(a: Array<Slot>, slot: @Unique @Borrowed Slot) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] = slot<!>
}
