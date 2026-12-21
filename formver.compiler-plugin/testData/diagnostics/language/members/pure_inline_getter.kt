// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@Pure internal inline val Long.low: Int <!VIPER_TEXT!>get<!>() = (this and Int.MAX_VALUE.toLong()).toInt()

fun <!VIPER_TEXT!>useLow<!>(d: Long): Int {
    postconditions<Int> { r -> r == d.low }
    return d.low
}

fun <!VIPER_TEXT!>wrongLow<!>(d: Long): Int {
    postconditions<Int> { r -> r != d.low }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return d.low<!>
}

<!VIPER_TEXT!>class Counter<!> {
    var n: Int = 0
    @Pure @get:Unique inline val doubled: Long <!VIPER_TEXT!>get<!>() = n.toLong() * 2
}

fun <!VIPER_TEXT!>useDoubled<!>(c: @Unique @Borrowed Counter): Long {
    postconditions<Long> { r -> r == c.n.toLong() * 2 }
    return c.doubled
}

@Pure <!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>twice<!>(x: Int): Long = x.toLong() * 2

fun <!VIPER_TEXT!>useTwice<!>(x: Int): Long {
    postconditions<Long> { r -> r == x.toLong() + x.toLong() }
    return twice(x)
}

<!UNSUPPORTED_FEATURE!>@Pure inline fun <reified T> <!VERIFICATION_SKIPPED!>isA<!>(x: Any): Boolean = x is T<!>

fun <!VERIFICATION_SKIPPED!>wrongIsA<!>(x: String) {
    <!UNSUPPORTED_FEATURE!>verify(isA<Int>(x))<!>
}

open <!VIPER_TEXT!>class Shape<!>(var sides: Int)
<!VIPER_TEXT!>class Square<!> : Shape(4)

@Pure <!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>sidesOrZero<!>(s: @Unique Shape?): Int = s?.sides ?: 0

@Pure
fun <!VIPER_TEXT!>squareSides<!>(s: @Unique Shape?): Int {
    postconditions<Int> { r -> r == if (s is Square) s.sides else 0 }
    val square = s as? Square
    return sidesOrZero(square)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>@Pure
fun <!VIPER_TEXT!>wrongSquareSides<!>(s: @Unique Shape?): Int {
    postconditions<Int> { r -> r == 0 }
    val square = s as? Square
    return sidesOrZero(square)
}<!>
