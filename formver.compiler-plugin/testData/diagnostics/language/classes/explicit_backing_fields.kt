// DIAGNOSTIC_KINDS
// LANGUAGE: +ExplicitBackingFields
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var x: Int)

fun <!VIPER_TEXT!>positive<!>(n: Int): Int {
    preconditions { n > 0 }
    return n
}

<!VERIFICATION_SKIPPED!>class BreaksPrecondition<!> {
    val y: Any field = positive(-1)
}

<!VERIFICATION_SKIPPED!>class ChangesParameter<!>(c: Cell) {
    val y: Any field = run { c.x = 2; 5 }
}

fun <!VIPER_TEXT!>changedByConstruction<!>(c: Cell) {
    c.x = 1
    ChangesParameter(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.x == 1<!>)
}

<!VERIFICATION_SKIPPED, VIPER_TEXT!>class CreatesCallback<!> {
    val y: Any field = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>1 == 2<!>) }
}

val <!VIPER_TEXT!>topLevelCallback<!>: Any field = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>1 == 2<!>) }

<!VERIFICATION_SKIPPED!>class StoresShared<!>(c: Cell) {
    val y: @Unique Any field = <!UNIQUENESS_MISMATCH!>c<!>
}
