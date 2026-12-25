// OVERFLOW_CHECKS_ALL
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>enum class Width<!>(val bits: Int) { NARROW(32), WIDE(64) }

fun Width.<!VIPER_TEXT!>top<!>(): Int = bits - 1

fun Width.<!VIPER_TEXT!>atLeastThirtyTwo<!>(): Boolean {
    postconditions<Boolean> { it }
    return bits >= 32
}

fun Width.<!VIPER_TEXT!>alwaysNarrow<!>(): Boolean {
    postconditions<Boolean> { it }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return bits == 32<!>
}

<!VIPER_TEXT!>enum class Library<!>(val bits: Int, val label: String) {
    INT(Int.SIZE_BITS, "int") {
        override fun <!VIPER_TEXT!>describe<!>(): String = "int"
    },
    LONG(Long.SIZE_BITS, label = "long");

    open fun <!VIPER_TEXT!>describe<!>(): String = label
}

fun Library.<!VIPER_TEXT!>libraryTop<!>(): Int = bits - 1

fun <!VIPER_TEXT!>libraryEntryBits<!>(): Boolean {
    postconditions<Boolean> { it }
    return Library.INT.bits == 32 || Library.INT.bits == 64
}

fun <!VIPER_TEXT!>seed<!>(): Int = 7

<!VIPER_TEXT!>enum class Computed<!>(val bits: Int) { FIXED(32), RUNTIME(seed()) }

fun Computed.<!VIPER_TEXT!>computedTop<!>(): Int = <!INTEGER_OVERFLOW!>bits - 1<!>

<!VIPER_TEXT!>enum class Defaulted<!>(val bits: Int = 32) { DEFAULT, EXPLICIT(64) }

fun Defaulted.<!VIPER_TEXT!>defaultedTop<!>(): Int = <!INTEGER_OVERFLOW!>bits - 1<!>

<!VIPER_TEXT!>enum class Secondary<!>(val bits: Int) {
    PRIMARY(32), FROM_SECONDARY("wide");

    constructor(name: String) : this(name.length)
}

fun Secondary.<!VIPER_TEXT!>secondaryTop<!>(): Int = <!INTEGER_OVERFLOW!>bits - 1<!>

private const val HALF = 32
private const val DOUBLED = HALF * 2

<!VIPER_TEXT!>enum class Derived<!>(val bits: Int) { SMALL(HALF), LARGE(DOUBLED) }

fun Derived.<!VIPER_TEXT!>derivedTop<!>(): Int = bits - 1
