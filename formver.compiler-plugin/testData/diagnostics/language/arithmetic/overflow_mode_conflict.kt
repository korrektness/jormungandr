// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@OverflowSensitive
@WrappingIntArithmetic
fun <!VIPER_TEXT!>intConflict<!>(x: Int, y: Long): Long {
    val wrapped = <!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>x * 2<!>
    return <!INTEGER_OVERFLOW!>wrapped.toLong() + y<!>
}

@OverflowSensitive
@WrappingLongArithmetic
fun <!VIPER_TEXT!>longConflict<!>(x: Long): Long = <!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>-x<!>

@OverflowSensitive
@WrappingNarrowing
fun <!VIPER_TEXT!>narrowingConflict<!>(x: Int): Byte = <!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>x.toByte()<!>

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

@WrappingIntArithmetic
fun <!VIPER_TEXT!>storedConflict<!>(x: Int): Int {
    @OverflowSensitive val s = <!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>opaque(x + 1) + x<!>
    @OverflowSensitive val widened = (<!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>x * 2<!>).toLong()
    return s - 1
}

@Pure
fun <!VIPER_TEXT!>opaque<!>(x: Int): Int = x

fun <!VIPER_TEXT!>takesSensitive<!>(@OverflowSensitive x: Int) {}

@WrappingIntArithmetic
fun <!VIPER_TEXT!>argumentConflict<!>(x: Int) {
    takesSensitive(<!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>x + 1<!>)
}

<!VIPER_TEXT!>class HashStore<!>(val base: Int) {
    override fun <!VIPER_TEXT!>hashCode<!>(): Int {
        @OverflowSensitive val h = <!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>base * 31<!>
        return h
    }
}

@Pure
fun <!VIPER_TEXT!>accepts<!>(@OverflowSensitive x: Int): Boolean = x == x

@WrappingIntArithmetic
fun <!VIPER_TEXT!>specificationArgumentConflict<!>(x: Int) {
    preconditions { accepts(<!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>x + 1<!>) }
    verify(forAll<Int> { accepts(<!INTEGER_OVERFLOW, OVERFLOW_MODE_CONFLICT!>it - 1<!>) })
}

@OverflowSensitive
@WrappingIntArithmetic
fun <!VIPER_TEXT!>specificationScopeDoesNotConflict<!>(x: Int) {
    preconditions { x + 1 > 0 && accepts(x) }
}
