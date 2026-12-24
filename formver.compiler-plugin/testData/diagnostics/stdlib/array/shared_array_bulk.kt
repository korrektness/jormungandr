// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(var buffer: Array<Any?>)

fun <!VIPER_TEXT!>insertCell<!>(node: Node, index: Int, cell: Any?): @Unique Array<Any?>? {
    preconditions { 0 <= index }
    postconditions<Array<Any?>?> { (it != null) implies (it!!.size > index && it[index] === cell) }
    val buffer = node.buffer
    if (index > buffer.size || buffer.size == Int.MAX_VALUE) return null
    val grown: @Unique Array<Any?> = arrayOfNulls<Any?>(buffer.size + 1)
    buffer.copyInto(grown, endIndex = index)
    buffer.copyInto(grown, index + 1, index, buffer.size)
    grown[index] = cell
    return grown
}

fun <!VIPER_TEXT!>copyKeepsOtherSlots<!>(src: ByteArray, dst: @Unique @Borrowed ByteArray) {
    preconditions { src.size == 2 && dst.size == 4 }
    postconditions<Unit> { dst[0] == old(dst[0]) && dst[3] == old(dst[3]) && dst[1] <= 127 }
    src.copyInto(dst, 1)
}

fun <!VIPER_TEXT!>copiedElementsDiffer<!>(src: ByteArray, dst: @Unique @Borrowed ByteArray) {
    preconditions { src.size == 2 && dst.size == 4 }
    src.copyInto(dst, 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>dst[1] == dst[2]<!>)
}

fun <!VIPER_TEXT!>copiesDiffer<!>(src: IntArray) {
    val first: @Unique IntArray = src.copyOf()
    val second: @Unique IntArray = src.copyOf()
    verify(first.size == second.size)
    if (src.size > 0) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first[0] == second[0]<!>)
}

fun <!VIPER_TEXT!>copyOfPads<!>(src: IntArray, n: Int) {
    preconditions { n > src.size }
    val copy: @Unique IntArray = src.copyOf(n)
    verify(copy.size == n, copy[src.size] == 0)
}

fun <!VIPER_TEXT!>sharedDestination<!>(src: @Unique @Borrowed Array<Any?>, dst: Array<Any?>, value: Any?) {
    preconditions { src.size == 1 && dst.size == 1 }
    postconditions<Unit> { src[0] === old(src[0]) }
    val result = src.copyInto(dst)
    result.fill(value)
    verify(result.size == 1)
}

fun <!VIPER_TEXT!>shiftInPlace<!>(buffer: Array<Any?>, distance: Int): Array<Any?> {
    preconditions { 0 <= distance && distance <= buffer.size }
    postconditions<Array<Any?>> { it === buffer }
    return buffer.copyInto(buffer, distance, 0, buffer.size - distance)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>shiftPastEnd<!>(buffer: Array<Any?>) {
    preconditions { buffer.size > 1 }
    buffer.copyInto(buffer, 1)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>fillPastEnd<!>(buffer: Array<Any?>) {
    buffer.fill(null, 0, buffer.size + 1)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>copyPastSource<!>(src: Array<Any?>, dst: @Unique @Borrowed Array<Any?>) {
    preconditions { dst.size > src.size }
    src.copyInto(dst, 0, 0, src.size + 1)
}<!>

fun <!VIPER_TEXT!>fresh<!>(n: Int): Array<Any?> {
    preconditions { n >= 0 }
    postconditions<Array<Any?>> { it.size == n }
    return arrayOfNulls<Any?>(n)
}

fun <!VIPER_TEXT!>copyIntoCallResult<!>(src: Array<Any?>): Array<Any?> {
    postconditions<Array<Any?>> { it.size == src.size }
    return src.copyInto(fresh(src.size))
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>allocationAsDestination<!>(src: Array<Any?>) {
    preconditions { src.size == 1 }
    val copy: @Unique Array<Any?> = <!UNSUPPORTED_OWNERSHIP!>src.copyInto(arrayOfNulls<Any?>(1))<!>
    verify(copy[0] == null)
}

fun <!VIPER_TEXT!>earlyReturnSource<!>(src: @Unique @Borrowed ByteArray?, dst: @Unique @Borrowed ByteArray) {
    preconditions { src == null || src.size <= dst.size }
    (src ?: return).copyInto(dst)
}

fun <!VIPER_TEXT!>copyOutAndIn<!>(src: ByteArray, own: @Unique @Borrowed ByteArray, dst: ByteArray) {
    preconditions { src.size == 2 && own.size == 2 && dst.size == 2 }
    postconditions<Unit> { dst[1] == old(src[1]) && own[0] == old(src[0]) }
    src.copyInto(own)
    own.copyInto(dst)
}

fun <!VIPER_TEXT!>copyBetweenShared<!>(src: IntArray, dst: IntArray) {
    preconditions { src !== dst && src.size == 3 && dst.size == 3 }
    postconditions<Unit> { dst[0] == old(dst[0]) && dst[1] == old(src[0]) && dst[2] == old(src[1]) && src[0] == old(src[0]) }
    src.copyInto(dst, 1, 0, 2)
}

fun <!VIPER_TEXT!>copyToAlias<!>(src: IntArray, dst: IntArray) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { src.size == 3 && dst.size == 3 }
    postconditions<Unit> { src[1] == old(src[1]) }
    src.copyInto(dst, 1, 0, 2)
}<!>

fun <!VIPER_TEXT!>shiftElements<!>(buffer: Array<Any?>) {
    preconditions { buffer.size == 3 }
    postconditions<Unit> { buffer[0] === old(buffer[0]) && buffer[1] === old(buffer[0]) && buffer[2] === old(buffer[1]) }
    buffer.copyInto(buffer, 1, 0, 2)
}

fun <!VIPER_TEXT!>fillMiddle<!>(a: IntArray, v: Int) {
    preconditions { a.size == 4 }
    postconditions<Unit> { a[0] == old(a[0]) && a[1] == v && a[2] == v && a[3] == old(a[3]) }
    a.fill(v, 1, 3)
}

fun <!VIPER_TEXT!>fillReplaces<!>(a: IntArray, v: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { a.size == 4 }
    postconditions<Unit> { a[2] == old(a[2]) }
    a.fill(v, 1, 3)
}<!>

fun <!VIPER_TEXT!>copyOfShared<!>(a: ByteArray): @Unique ByteArray {
    postconditions<ByteArray> { r -> r.size == a.size && forAll<Int> { (0 <= it && it < a.size) implies (r[it] == a[it]) } }
    val copy: @Unique ByteArray = a.copyOf()
    return copy
}
