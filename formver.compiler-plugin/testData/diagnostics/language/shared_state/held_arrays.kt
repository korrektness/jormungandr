// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Box<!>(var n: Int, val buffer: @Unique Array<Any?>) {
    init { require(n == 1 && buffer.size == 1 && buffer[0] != null) }
    @Law @Pure fun filled(): Boolean = n == 1 && buffer.size == 1 && buffer[0] != null
}

<!VIPER_TEXT!>class Bytes<!>(val data: @Unique ByteArray) {
    init { require(data.size == 1 && data[0] == 0.toByte()) }
    @Law @Pure fun zeroed(): Boolean = data.size == 1 && data[0] == 0.toByte()
}

<!VIPER_TEXT!>class Cell<!>(var slots: @Unique Array<Any?>) {
    init { require(slots.size == 1 && slots[0] != null) }
    @Law @Pure fun present(): Boolean = slots.size == 1 && slots[0] != null
}

fun <!VIPER_TEXT!>readLaw<!>(b: Box, bytes: Bytes) {
    verify(b.buffer[0] != null, bytes.data[0] == 0.toByte())
    refute(false)
}

fun <!VIPER_TEXT!>keepWrite<!>(b: Box, x: Any) {
    b.buffer[0] = x
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>breakWrite<!>(b: Box) {
    b.buffer[0] = null
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>breakElementWrite<!>(b: Bytes) {
    b.data[0] = 1
}<!>

fun <!VIPER_TEXT!>aliasWrite<!>(b: Box, c: Box, x: Any) {
    b.buffer[0] = null
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.buffer[0] = x<!>
}

fun <!VIPER_TEXT!>knownAliasWrite<!>(b: Box, c: Box, x: Any) {
    preconditions { b === c }
    b.buffer[0] = null
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.buffer[0] = x<!>
}

fun <!VIPER_TEXT!>knownAliasByteWrite<!>(b: Bytes, c: Bytes) {
    preconditions { b === c }
    b.data[0] = 1
    c.data[0] = 0
}

fun <!VIPER_TEXT!>inspect<!>(items: @Held Array<Any?>) {
    preconditions { items.size == 1 }
    verify(items.size == 1)
}

fun <!VIPER_TEXT!>lendShared<!>(b: Box) {
    verify(b.buffer[0] != null)
    inspect(b.buffer)
    verify(b.buffer[0] != null)
}

fun <!VIPER_TEXT!>replace<!>(c: Cell, x: Any) {
    val fresh: @Unique Array<Any?> = arrayOfNulls<Any?>(1)
    fresh[0] = x
    c.slots = fresh
    verify(c.slots[0] != null)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>replaceBroken<!>(c: Cell) {
    val fresh: @Unique Array<Any?> = arrayOfNulls<Any?>(1)
    c.slots = fresh
}<!>

fun <!VIPER_TEXT!>lendOwned<!>(x: Any) {
    val items: @Unique Array<Any?> = arrayOfNulls<Any?>(1)
    items[0] = x
    val b: @Unique Box = Box(1, items)
    inspect(b.buffer)
    verify(b.buffer[0] != null)
    b.buffer[0] = x
    verify(b.buffer[0] != null)
}

fun <!VIPER_TEXT!>copyOut<!>(b: Bytes) {
    val copy: @Unique ByteArray = ByteArray(1)
    b.data.copyInto(copy)
    verify(copy[0] == 0.toByte())
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy[0] == 1.toByte()<!>)
}

sealed <!VIPER_TEXT!>class GenericBase<!><T>(val data: @Unique IntArray) {
    init { require(data.size == 1 && data[0] == 0) }
    @Law @Pure fun zeroed(): Boolean = data.size == 1 && data[0] == 0
}

<!VIPER_TEXT!>class SizedSubclass<!>(items: @Unique IntArray, var n: Int) : GenericBase<Int>(items) {
    init { require(n == items.size) }
    @Law @Pure fun sized(): Boolean = n == data.size
}
