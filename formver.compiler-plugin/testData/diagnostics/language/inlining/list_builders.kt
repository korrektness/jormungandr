// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>rejected<!>(values: @Unique @Borrowed List<Int>, k: Int) {
    val result: @Unique List<Int> = values.filterNot { it > 0 }
    verify(result.size <= values.size)
    if (0 <= k && k < result.size) verify(result[k] <= 0)
    if (0 <= k && k < result.size) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result[k] > 0<!>)
}

fun <!VIPER_TEXT!>constantPredicates<!>(values: @Immutable List<Int>) {
    val all: @Unique List<Int> = values.filterNot { false }
    val none: @Unique List<Int> = values.filterNot { true }
    verify(all.size == values.size, none.size == 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>none.size == values.size<!>)
}

fun <!VIPER_TEXT!>present<!>(values: @Immutable List<Int?>, k: Int) {
    val result: @Unique List<Int> = values.mapNotNull { it }
    verify(result.size <= values.size)
    val nullable: @Unique List<Int?> = result.map { it }
    if (0 <= k && k < nullable.size) verify(nullable[k] != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result.size == values.size<!>)
}

sealed <!VIPER_TEXT!>class Shape<!> { abstract val side: Int }
<!VIPER_TEXT!>class Square<!>(override val side: Int) : Shape()
<!VIPER_TEXT!>class Circle<!>(override val side: Int) : Shape()

fun <!VIPER_TEXT!>squares<!>(shapes: @Immutable Set<Shape>): List<Int> = shapes.mapNotNull { (it as? Square)?.side }

fun <!VIPER_TEXT!>doubled<!>(values: @Immutable List<Int>, k: Int) {
    preconditions { 0 <= k && k < values.size; values[k] == 4 }
    val result: @Unique List<Int> = values.map { if (it < 100) it + 1 else it }
    verify(result.size == values.size, result[k] == 5)
    val large: @Immutable List<Int> = values.filter { it > 10 }
    if (large.size > 0) verify(large[0] > 10)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result[k] == 4<!>)
}
