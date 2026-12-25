// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@OverflowSensitive
fun <!VIPER_TEXT!>sensitiveAdd<!>(x: Int, y: Int): Int = <!INTEGER_OVERFLOW!>x + y<!>

@OverflowSensitive
fun <!VIPER_TEXT!>sensitiveExact<!>(x: Int): Int {
    preconditions { x < Int.MAX_VALUE }
    postconditions<Int> { r -> r == x + 1 }
    return x + 1
}

@OverflowSensitive
fun <!VIPER_TEXT!>sensitiveOperations<!>(x: Int, c: Char): Byte {
    var i = x
    i<!INTEGER_OVERFLOW!>++<!>
    val negated = -i
    val next = <!INTEGER_OVERFLOW!>c + 1<!>
    return <!INTEGER_OVERFLOW!>negated.toByte()<!>
}

@OverflowSensitive
@Pure
fun <!VIPER_TEXT!>sensitivePure<!>(x: Int): Int = <!INTEGER_OVERFLOW!>x * 2<!>

@OverflowSensitive
fun <!VIPER_TEXT!>sensitiveLambda<!>(x: Int): Int = run { <!INTEGER_OVERFLOW!>x + 1<!> }

@OverflowSensitive
fun <!VIPER_TEXT!>sensitiveLocalFunction<!>(x: Int): Int {
    fun <!VIPER_TEXT!>step<!>(y: Int): Int = <!INTEGER_OVERFLOW!>y - 1<!>
    return step(x)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>boundedInline<!>(x: Int): Int = x + 1

@OverflowSensitive
fun <!VIPER_TEXT!>inlineCalleeKeepsMode<!>(x: Int): Int = boundedInline(x)

@OverflowSensitive
<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>sensitiveInline<!>(x: Int): Int = <!INTEGER_OVERFLOW, INTEGER_OVERFLOW!>x + 1<!>

fun <!VIPER_TEXT!>callsSensitiveInline<!>(x: Int): Int = sensitiveInline(x)

@OverflowSensitive
<!VIPER_TEXT!>class Sensitive<!>(val base: Int) {
    val doubled: Int = <!INTEGER_OVERFLOW!>base * 2<!>

    fun <!VIPER_TEXT!>member<!>(x: Int): Int = <!INTEGER_OVERFLOW!>base + x<!>

    @WrappingIntArithmetic
    fun <!VIPER_TEXT!>wrappingMember<!>(x: Int): Long {
        val wrapped = x + 1
        return <!INTEGER_OVERFLOW!>wrapped.toLong() + Long.MAX_VALUE<!>
    }

    override fun <!VIPER_TEXT!>hashCode<!>(): Int = base * 31
}

<!VIPER_TEXT!>class HashChecked<!>(val base: Int) {
    @OverflowSensitive
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = <!INTEGER_OVERFLOW!>base * 31<!>
}

fun <!VIPER_TEXT!>unannotated<!>(x: Int): Int = x + 1

@OverflowSensitive
fun <!VIPER_TEXT!>sensitiveVerify<!>(x: Int) {
    verify(<!INTEGER_OVERFLOW!>x + 1<!> <= Int.MAX_VALUE)
}

@OverflowSensitive
fun <!VIPER_TEXT!>sensitiveRefute<!>(x: Int) {
    refute(<!INTEGER_OVERFLOW!>x * 2<!> == 7)
}

@OverflowSensitive
fun <!VIPER_TEXT!>sensitiveLiterals<!>(): Int = <!INTEGER_OVERFLOW!>2147483647 + 1<!>
