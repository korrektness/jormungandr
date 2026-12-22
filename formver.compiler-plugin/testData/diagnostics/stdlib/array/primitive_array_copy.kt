// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>grow<!>(src: @Unique @Borrowed ByteArray, n: Int): @Unique ByteArray {
    preconditions { n >= src.size }
    postconditions<ByteArray> { result ->
        result.size == n
        forAll<Int> { i -> (0 <= i && i < src.size) implies (result[i] == old(src[i])) }
        forAll<Int> { i -> (src.size <= i && i < n) implies (result[i] == 0.toByte()) }
        forAll<Int> { i -> (0 <= i && i < src.size) implies (src[i] == old(src[i])) }
    }
    val dst: @Unique ByteArray = ByteArray(n)
    src.copyInto(dst)
    return dst
}

fun <!VIPER_TEXT!>growOneShort<!>(src: @Unique @Borrowed ByteArray, n: Int): @Unique ByteArray {
    preconditions { 0 < src.size && src.size <= n }
    postconditions<ByteArray> { result ->
        result.size == n
        forAll<Int> { i -> (0 <= i && i < src.size) implies (result[i] == old(src[i])) }
    }
    val dst: @Unique ByteArray = ByteArray(n)
    src.copyInto(dst, 0, 0, src.size - 1)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return dst<!>
}

<!VIPER_TEXT!>class Buffer<!>(var bytes: @Unique ByteArray)

fun <!VIPER_TEXT!>growBuffer<!>(buffer: @Unique @Borrowed Buffer, n: Int) {
    preconditions { n > buffer.bytes.size && buffer.bytes.size > 0 }
    postconditions<Unit> {
        buffer.bytes.size == n
        buffer.bytes[0] == old(buffer.bytes[0])
    }
    val bigger: @Unique ByteArray = ByteArray(n)
    buffer.bytes.copyInto(bigger)
    buffer.bytes = bigger
}

fun <!VIPER_TEXT!>shiftWindow<!>(src: @Unique @Borrowed IntArray, dst: @Unique @Borrowed IntArray) {
    preconditions { src.size == 4 && dst.size == 4 }
    postconditions<Unit> {
        dst[0] == old(dst[0])
        dst[1] == old(src[2])
        dst[2] == old(src[3])
        dst[3] == old(dst[3])
    }
    src.copyInto(dst, 1, 2)
    verify(dst[1] == src[2])
}

fun <!VIPER_TEXT!>otherElementTypes<!>(
    shorts: @Unique @Borrowed ShortArray,
    chars: @Unique @Borrowed CharArray,
    longs: @Unique @Borrowed LongArray,
) {
    preconditions { shorts.size > 0 && chars.size > 0 && longs.size > 0 }
    val target: @Unique ShortArray = ShortArray(shorts.size)
    val s: @Unique ShortArray = shorts.copyInto(target)
    verify(s[0] == shorts[0])
    val c: @Unique CharArray = CharArray(chars.size)
    chars.copyInto(c)
    verify(c[0] == chars[0])
    val l: @Unique LongArray = LongArray(longs.size)
    longs.copyInto(l)
    verify(l[0] == longs[0])
}

fun <!VIPER_TEXT!>emptyAtEnd<!>(src: @Unique @Borrowed ByteArray, dst: @Unique @Borrowed ByteArray) {
    src.copyInto(dst, dst.size, src.size, src.size)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>negativeStart<!>(src: @Unique @Borrowed ByteArray, dst: @Unique @Borrowed ByteArray) {
    preconditions { dst.size > 0 }
    src.copyInto(dst, 0, -1, 0)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>reversedRange<!>(src: @Unique @Borrowed ByteArray, dst: @Unique @Borrowed ByteArray) {
    preconditions { src.size > 1 }
    src.copyInto(dst, 0, 1, 0)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>endPastSource<!>(src: @Unique @Borrowed ByteArray, dst: @Unique @Borrowed ByteArray) {
    preconditions { dst.size > src.size }
    src.copyInto(dst, 0, 0, src.size + 1)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>negativeOffset<!>(src: @Unique @Borrowed ByteArray, dst: @Unique @Borrowed ByteArray) {
    src.copyInto(dst, -1, 0, 0)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>pastDestination<!>(src: @Unique @Borrowed ByteArray, dst: @Unique @Borrowed ByteArray) {
    preconditions { src.size == 2 && dst.size == 2 }
    src.copyInto(dst, 1)
}<!>

fun <!VERIFICATION_SKIPPED!>selfCopy<!>(arr: @Unique @Borrowed ByteArray) {
    <!UNSUPPORTED_FEATURE!>arr.copyInto(arr, 1, 0, 0)<!>
}

fun <!VERIFICATION_SKIPPED!>sharedDestination<!>(src: @Unique @Borrowed ByteArray, dst: ByteArray) {
    <!UNSUPPORTED_FEATURE!>src.copyInto(dst)<!>
}

fun <!VERIFICATION_SKIPPED!>sharedSource<!>(src: ByteArray, dst: @Unique @Borrowed ByteArray) {
    <!UNSUPPORTED_FEATURE!>src.copyInto(dst)<!>
}

fun <!VERIFICATION_SKIPPED!>elvisSource<!>(src: @Unique @Borrowed ByteArray?, dst: @Unique @Borrowed ByteArray) {
    <!UNSUPPORTED_FEATURE!>(src ?: return).copyInto(dst)<!>
}
