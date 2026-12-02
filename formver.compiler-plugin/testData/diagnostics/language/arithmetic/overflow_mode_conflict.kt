// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@OverflowSensitive
@WrappingIntArithmetic
fun <!VIPER_TEXT!>intConflict<!>(x: Int, y: Long): Long {
    val wrapped = <!OVERFLOW_MODE_CONFLICT!>x * 2<!>
    return <!INTEGER_OVERFLOW!>wrapped.toLong() + y<!>
}

@OverflowSensitive
@WrappingLongArithmetic
fun <!VIPER_TEXT!>longConflict<!>(x: Long): Long = <!OVERFLOW_MODE_CONFLICT!>-x<!>

@OverflowSensitive
@WrappingNarrowing
fun <!VIPER_TEXT!>narrowingConflict<!>(x: Int): Byte = <!OVERFLOW_MODE_CONFLICT!>x.toByte()<!>

@WrappingIntArithmetic
@OverflowSensitive
fun <!VIPER_TEXT!>lambdaDoesNotWrap<!>(x: Int): Int = run { <!INTEGER_OVERFLOW!>x + 1<!> }

@OverflowSensitive
<!VIPER_TEXT!>class Outer<!> {
    @WrappingIntArithmetic
    fun <!VIPER_TEXT!>innermostWraps<!>(x: Int): Int = x + 1
}

@OverflowSensitive
@WrappingIntArithmetic
fun <!VIPER_TEXT!>verifyConflict<!>(x: Int) {
    preconditions { x + 1 > 0 }
    verify(<!OVERFLOW_MODE_CONFLICT!>x - 1<!> < x, forAll<Int> { it * 2 == it + it })
}
