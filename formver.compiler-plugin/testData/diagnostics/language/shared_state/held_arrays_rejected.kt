// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(val buffer: @Unique Array<Any?>) {
    init { require(buffer.size == 1 && buffer[0] != null) }
    @Law @Pure fun filled(): Boolean = buffer.size == 1 && buffer[0] != null
}

fun <!VIPER_TEXT!>plain<!>(items: Array<Any?>) {}

fun <!VIPER_TEXT!>held<!>(items: @Held Array<Any?>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>changeThroughAlias<!>(node: Node) {
    plain(<!INVALID_HELD_ARRAY_USE!>node.buffer<!>)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keepAlias<!>(node: Node) {
    val items = <!INVALID_HELD_ARRAY_USE!>node.buffer<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>leak<!>(node: Node): Array<Any?> = <!INVALID_HELD_ARRAY_USE!>node.buffer<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>fillHeld<!>(node: Node) {
    <!INVALID_HELD_ARRAY_USE!>node.buffer<!>.fill(null)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>copyIntoHeld<!>(node: Node, source: Array<Any?>) {
    source.copyInto(<!INVALID_HELD_ARRAY_USE!>node.buffer<!>)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>passUnheld<!>(items: Array<Any?>) {
    held(<!INVALID_HELD_ARGUMENT!>items<!>)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>defaultUnheld<!>(items: Array<Any?>, other: @Held Array<Any?> = <!INVALID_HELD_ARGUMENT!>items<!>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>writeThroughParameter<!>(items: @Held Array<Any?>) {
    preconditions { items.size == 1 }
    <!INVALID_HELD_ARRAY_USE!>items<!>[0] = null
}

@Pure
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>pureHeld<!>(<!INVALID_HELD_ANNOTATION!>items: @Held Array<Any?><!>): Int = items.size

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>heldNonArray<!>(<!INVALID_HELD_ANNOTATION!>x: @Held Any<!>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>reuseStored<!>() {
    val items: @Unique Array<Any?> = arrayOfNulls<Any?>(1)
    items[0] = 1
    Node(items)
    <!INVALID_MOVED_ACCESS!>items<!>[0] = null
}

<!VIPER_TEXT!>class Cell<!>(var slots: @Unique Array<Any?>) {
    init { require(slots.size == 1 && slots[0] != null) }
    @Law @Pure fun present(): Boolean = slots.size == 1 && slots[0] != null
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>storeShared<!>(cell: Cell, items: Array<Any?>) {
    preconditions { items.size == 1 && items[0] != null }
    cell.slots = <!UNIQUENESS_MISMATCH!>items<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>storeTwice<!>(first: Cell, second: Cell) {
    val items = arrayOfNulls<Any?>(1)
    items[0] = 1
    first.slots = items
    second.slots = <!INVALID_MOVED_ACCESS!>items<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>changeStored<!>(cell: Cell) {
    val items = arrayOfNulls<Any?>(1)
    items[0] = 1
    cell.slots = items
    <!INVALID_MOVED_ACCESS!>items<!>[0] = null
}

sealed <!VIPER_TEXT!>class GenericBase<!><T>(val data: @Unique IntArray) {
    init { require(data.size == 1 && data[0] >= 0) }
    @Law @Pure fun natural(): Boolean = data.size == 1 && data[0] >= 0
    @Pure fun <!VERIFICATION_SKIPPED!>zero<!>(): Boolean = data.size == 1 && <!UNSUPPORTED_OWNERSHIP!>data[0]<!> == 0
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class ZeroSubclass<!>(items: @Unique IntArray) : GenericBase<Int>(items) {
    @Law @Pure fun zeroed(): Boolean = <!INVALID_LAW!>zero()<!>
}<!>

fun <!VERIFICATION_SKIPPED!>writeUnderSubclassLaw<!>(b: GenericBase<Int>) {
    <!UNSUPPORTED_FEATURE!>b.data[0] = 5<!>
}
