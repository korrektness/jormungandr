// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Element<!>

fun <!VIPER_TEXT!>grow<!>(src: @Unique @Borrowed Array<Element>, n: Int): @Unique Array<Element?> {
    preconditions { n >= src.size }
    postconditions<Array<Element?>> { result ->
        result.size == n
        forAll<Int> { i -> (0 <= i && i < src.size) implies (result[i] === old(src[i])) }
        forAll<Int> { i -> (src.size <= i && i < n) implies (result[i] == null) }
        forAll<Int> { i -> (0 <= i && i < src.size) implies (src[i] === old(src[i])) }
    }
    return src.copyOf(n)
}

fun <!VIPER_TEXT!>growNullsOneMore<!>(src: @Unique @Borrowed Array<Element>, n: Int): @Unique Array<Element?> {
    preconditions { 0 < src.size && src.size <= n }
    postconditions<Array<Element?>> { result -> result[src.size - 1] == null }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return src.copyOf(n)<!>
}

fun <!VIPER_TEXT!>shrink<!>(src: @Unique @Borrowed Array<Any?>) {
    preconditions { src.size > 2 }
    val head: @Unique Array<Any?> = src.copyOf(2)
    verify(head.size == 2, head[0] === src[0], head[1] === src[1])
}

fun <!VIPER_TEXT!>independent<!>(src: @Unique @Borrowed Array<Any?>) {
    preconditions { src.size > 0 }
    val before = src[0]
    val whole: @Unique Array<Any?> = src.copyOf()
    verify(whole.size == src.size, whole[0] === before)
    whole[0] = null
    verify(src[0] === before)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>whole[0] === before<!>)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>negativeSize<!>(src: Array<Any?>) {
    src.copyOf(-1)
}<!>

fun <!VIPER_TEXT!>copyOfShared<!>(src: Array<Any?>, n: Int) {
    preconditions { 0 < src.size && src.size < n }
    val copy: @Unique Array<Any?> = src.copyOf(n)
    verify(copy.size == n, copy[0] === src[0], copy[src.size] == null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy[0] == null<!>)
}

fun <T> <!VIPER_TEXT!>copyOfTypeParameter<!>(src: Array<T>): Array<T> {
    postconditions<Array<T>> { it.size == src.size }
    return src.copyOf()
}

fun <!VIPER_TEXT!>growShared<!>(src: Array<Element>): @Unique Array<Element?> {
    preconditions { src.size == 1 }
    postconditions<Array<Element?>> { it.size == 2 && it[0] === src[0] && it[1] == null }
    return src.copyOf(2)
}

fun <!VIPER_TEXT!>copyIsAnotherArray<!>(src: Array<Any?>) {
    val copy = src.copyOf()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy === src<!>)
}

<!VIPER_TEXT!>class Counter<!>(var count: Int)

fun <!VIPER_TEXT!>keepsSharedVar<!>(counter: Counter, src: Array<Any?>) {
    val before = counter.count
    val copy = src.copyOf()
    val grown = src.copyOf(4)
    verify(counter.count == before, copy.size == src.size, grown.size == 4)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>counter.count == 0<!>)
}

<!VIPER_TEXT!>class TrieNode<!> {
    var bitmap: Int
    var buffer: Array<Any?>

    constructor(bitmap: Int, buffer: Array<Any?>) {
        preconditions { buffer.size == bitmap.countOneBits() }
        this.bitmap = bitmap
        this.buffer = buffer
    }

    @Law @Pure
    fun sized(): Boolean = buffer.size == bitmap.countOneBits()

    fun <!VIPER_TEXT!>copied<!>(): TrieNode = TrieNode(bitmap, buffer.copyOf())

    fun <!VIPER_TEXT!>copiedLonger<!>(): TrieNode {
        preconditions { buffer.size < Int.MAX_VALUE }
        return <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>TrieNode(bitmap, buffer.copyOf(buffer.size + 1))<!>
    }
}
