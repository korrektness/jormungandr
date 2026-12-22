// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>consume<!>(a: @Unique ByteArray) {}

fun <!VIPER_TEXT!>grow<!>(src: @Unique @Borrowed ByteArray, n: Int): @Unique ByteArray {
    preconditions { n >= src.size }
    postconditions<ByteArray> { result ->
        result.size == n
        forAll<Int> { i -> (0 <= i && i < src.size) implies (result[i] == old(src[i])) }
        forAll<Int> { i -> (src.size <= i && i < n) implies (result[i] == 0.toByte()) }
        forAll<Int> { i -> (0 <= i && i < src.size) implies (src[i] == old(src[i])) }
    }
    return src.copyOf(n)
}

fun <!VIPER_TEXT!>growZeroesOneMore<!>(src: @Unique @Borrowed ByteArray, n: Int): @Unique ByteArray {
    preconditions { 0 < src.size && src.size <= n }
    postconditions<ByteArray> { result ->
        result.size == n
        forAll<Int> { i -> (src.size - 1 <= i && i < n) implies (result[i] == 0.toByte()) }
    }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return src.copyOf(n)<!>
}

fun <!VIPER_TEXT!>shrink<!>(src: @Unique @Borrowed IntArray) {
    preconditions { src.size > 2 }
    val head: @Unique IntArray = src.copyOf(2)
    verify(head.size == 2, head[0] == src[0], head[1] == src[1])
    val none: @Unique IntArray = src.copyOf(0)
    verify(none.size == 0)
}

fun <!VIPER_TEXT!>independent<!>(src: @Unique ByteArray) {
    preconditions { src.size > 0 }
    val before = src[0]
    val whole: @Unique ByteArray = src.copyOf()
    verify(whole.size == src.size, whole[0] == before)
    whole[0] = 1
    verify(src[0] == before)
    consume(whole)
    consume(src)
}

fun <!VIPER_TEXT!>range<!>(src: @Unique @Borrowed IntArray) {
    preconditions { src.size == 4 }
    val middle: @Unique IntArray = src.copyOfRange(1, 3)
    verify(middle.size == 2, middle[0] == src[1], middle[1] == src[2])
    val end: @Unique IntArray = src.copyOfRange(4, 4)
    verify(end.size == 0)
}

fun <!VIPER_TEXT!>rangeOneShort<!>(src: @Unique @Borrowed ByteArray): @Unique ByteArray {
    preconditions { src.size > 0 }
    postconditions<ByteArray> { result -> result.size == src.size }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return src.copyOfRange(0, src.size - 1)<!>
}

fun <!VIPER_TEXT!>fillWindow<!>(a: @Unique @Borrowed ByteArray) {
    preconditions { a.size == 4 }
    postconditions<Unit> {
        a[0] == old(a[0])
        a[1] == 7.toByte()
        a[2] == 7.toByte()
        a[3] == old(a[3])
    }
    a.fill(7, 1, 3)
    a.fill(9, 4, 4)
}

fun <!VIPER_TEXT!>fillPastWindow<!>(a: @Unique @Borrowed ByteArray) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { a.size == 4 }
    postconditions<Unit> { a[3] == 7.toByte() }
    a.fill(7, 1, 3)
}<!>

<!VIPER_TEXT!>class Buffer<!>(var bytes: @Unique ByteArray)

fun <!VIPER_TEXT!>fillBuffer<!>(buffer: @Unique @Borrowed Buffer) {
    preconditions { buffer.bytes.size > 0 }
    postconditions<Unit> {
        buffer.bytes.size == old(buffer.bytes.size)
        forAll<Int> { i -> (0 <= i && i < buffer.bytes.size) implies (buffer.bytes[i] == old(buffer.bytes[0])) }
    }
    buffer.bytes.fill(buffer.bytes[0])
}

fun <!VIPER_TEXT!>growBuffer<!>(buffer: @Unique @Borrowed Buffer, n: Int) {
    preconditions { n > buffer.bytes.size && buffer.bytes.size > 0 }
    postconditions<Unit> { buffer.bytes.size == n && buffer.bytes[0] == old(buffer.bytes[0]) }
    buffer.bytes = buffer.bytes.copyOf(n)
}

fun <!VIPER_TEXT!>otherElementTypes<!>(
    shorts: @Unique @Borrowed ShortArray,
    chars: @Unique @Borrowed CharArray,
    longs: @Unique @Borrowed LongArray,
    ints: @Unique @Borrowed IntArray,
) {
    preconditions { shorts.size > 0 && chars.size > 0 && longs.size > 0 && ints.size > 0 }
    shorts.fill(3)
    val s: @Unique ShortArray = shorts.copyOfRange(0, 1)
    verify(s[0] == 3.toShort())
    chars.fill('x')
    val c: @Unique CharArray = chars.copyOf(chars.size)
    verify(c[0] == 'x')
    longs.fill(5L)
    val l: @Unique LongArray = longs.copyOf()
    verify(l[0] == 5L)
    ints.fill(6)
    val grown: @Unique CharArray = chars.copyOf(Int.MAX_VALUE)
    verify(ints[0] == 6, grown.size == Int.MAX_VALUE)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>negativeSize<!>(src: @Unique @Borrowed ByteArray) {
    src.copyOf(-1)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>sizeOverflow<!>(src: @Unique @Borrowed ByteArray) {
    src.copyOf(src.size + 1)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>negativeFrom<!>(src: @Unique @Borrowed ByteArray) {
    src.copyOfRange(-1, 0)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>reversedRange<!>(src: @Unique @Borrowed ByteArray) {
    preconditions { src.size > 1 }
    src.copyOfRange(1, 0)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>rangePastEnd<!>(src: @Unique @Borrowed ByteArray) {
    src.copyOfRange(0, src.size + 1)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>fillNegative<!>(a: @Unique @Borrowed ByteArray) {
    a.fill(0, -1, 0)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>fillReversed<!>(a: @Unique @Borrowed ByteArray) {
    preconditions { a.size > 1 }
    a.fill(0, 1, 0)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>fillPastEnd<!>(a: @Unique @Borrowed ByteArray) {
    a.fill(0, 0, a.size + 1)
}<!>

fun <!VERIFICATION_SKIPPED!>sharedCopySource<!>(src: ByteArray) {
    <!UNSUPPORTED_FEATURE!>src.copyOf()<!>
}

fun <!VERIFICATION_SKIPPED!>sharedRangeSource<!>(src: ByteArray) {
    <!UNSUPPORTED_FEATURE!>src.copyOfRange(0, 0)<!>
}

fun <!VERIFICATION_SKIPPED!>sharedFill<!>(a: ByteArray) {
    <!UNSUPPORTED_FEATURE!>a.fill(0)<!>
}
