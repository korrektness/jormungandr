// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>readLittleEndian<!>(bytes: @Unique @Borrowed ByteArray, offset: Int): Int {
    preconditions { 0 <= offset && offset <= bytes.size - 4 }
    postconditions<Int> { result ->
        result.toLong() == (bytes[offset].toInt() and 255).toLong() +
            (bytes[offset + 1].toInt() and 255).toLong() * 256L +
            (bytes[offset + 2].toInt() and 255).toLong() * 65536L +
            bytes[offset + 3].toLong() * 16777216L
    }
    return (bytes[offset].toInt() and 255) or
        ((bytes[offset + 1].toInt() and 255) shl 8) or
        ((bytes[offset + 2].toInt() and 255) shl 16) or
        (bytes[offset + 3].toInt() shl 24)
}

fun <!VIPER_TEXT!>missingMask<!>(bytes: @Unique @Borrowed ByteArray): Int {
    preconditions { bytes.size > 0 }
    postconditions<Int> { result -> 0 <= result && result <= 255 }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return bytes[0].toInt()<!>
}
