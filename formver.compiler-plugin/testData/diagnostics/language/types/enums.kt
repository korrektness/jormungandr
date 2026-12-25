// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>enum class Direction<!> { NORTH, SOUTH }

fun <!VIPER_TEXT!>isControl<!>(c: Char): Boolean = <!OPAQUE_CALL!>c in CharCategory.CONTROL<!>

fun <!VIPER_TEXT!>callsIsControl<!>(c: Char): Boolean = isControl(c)

fun <!VIPER_TEXT!>north<!>(): Direction = Direction.NORTH

fun <!VIPER_TEXT!>isNorth<!>(d: Direction): Boolean = d == Direction.NORTH

@NeverConvert
inline fun applyTo(x: Int, f: (Int) -> Int): Int = f(x)

@Pure
fun <!VERIFICATION_SKIPPED!>crashes<!>(x: Int): Int = applyTo(x, fun(y: Int): Int { <!INTERNAL_ERROR!>return y<!> })

<!INTERNAL_ERROR!>fun <!VERIFICATION_SKIPPED!>callsCrashing<!>(x: Int): Int = crashes(x)<!>

fun <!VIPER_TEXT!>southDiffers<!>(d: Direction) {
    if (d == Direction.NORTH) {
        verify(d != Direction.SOUTH, d !== Direction.SOUTH)
    }
}

fun <!VIPER_TEXT!>differsFromItself<!>(d: Direction) {
    if (d == Direction.NORTH) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d != Direction.NORTH<!>)
    }
}

fun <!VIPER_TEXT!>libraryEntriesDiffer<!>(mode: LazyThreadSafetyMode) {
    if (mode == LazyThreadSafetyMode.NONE) {
        verify(mode != LazyThreadSafetyMode.PUBLICATION, mode !== LazyThreadSafetyMode.SYNCHRONIZED)
    }
}
