// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(var bitmap: Int, val cells: Array<Any?>)
<!VIPER_TEXT!>class Counter<!>(var n: Int)

fun <!VIPER_TEXT!>setFirst<!>(a: IntArray) {
    preconditions { a.size > 0 }
    postconditions<Unit> { changes(a); a[0] == 1 }
    a[0] = 1
}

fun <!VIPER_TEXT!>keepsOtherArray<!>(a: IntArray, b: IntArray, node: Node) {
    preconditions { a !== b && a.size > 0 && b.size > 0 && b[0] == 3 && node.bitmap == 8 }
    setFirst(a)
    verify(b[0] == 3)
    verify(node.bitmap == 8)
}

fun <!VIPER_TEXT!>possibleAlias<!>(a: IntArray, b: IntArray) {
    preconditions { a.size > 0 && b.size > 0 && b[0] == 3 }
    setFirst(a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b[0] == 3<!>)
}

fun <!VIPER_TEXT!>fills<!>(a: IntArray, b: IntArray) {
    postconditions<Unit> { changes(a) }
    a.fill(1)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.fill(1)<!>
}

fun <!VIPER_TEXT!>copies<!>(a: IntArray, b: IntArray) {
    preconditions { a !== b && a.size == b.size }
    postconditions<Unit> { changes(a) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.copyInto(b)<!>
}

fun <!VIPER_TEXT!>clearCell<!>(node: Node) {
    preconditions { node.cells.size > 0 }
    postconditions<Unit> { changes(node.cells) }
    node.cells[0] = null
}

fun <!VIPER_TEXT!>callsClearCell<!>(node: Node, other: Array<Any?>, x: Any) {
    preconditions { node.cells.size > 0 && other !== node.cells && other.size > 0 && other[0] === x && node.bitmap == 3 }
    clearCell(node)
    verify(other[0] === x)
    verify(node.bitmap == 3)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.cells[0] === null<!>)
}

fun <!VIPER_TEXT!>ownerDoesNotCoverArray<!>(node: Node) {
    preconditions { node.cells.size > 0 }
    postconditions<Unit> { changes(node) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.cells[0] = null<!>
}

fun <!VIPER_TEXT!>arrayDoesNotCoverElements<!>(a: Array<Counter>) {
    preconditions { a.size > 0 }
    postconditions<Unit> { changes(a) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0].n = 1<!>
}

<!VIPER_TEXT!>class Held<!>(var items: @Unique Array<Any?>) {
    init { require(items.size == 1 && items[0] != null) }
    @Law @Pure fun filled() = items.size == 1 && items[0] != null

    fun <!VIPER_TEXT!>put<!>(x: Any) {
        postconditions<Unit> { changes(this@Held); items[0] === x }
        items[0] = x
    }
}

fun <!VIPER_TEXT!>keepsOtherHeld<!>(a: Held, b: Held, x: Any, y: Any) {
    preconditions { a !== b && b.items[0] === y }
    a.put(x)
    verify(b.items[0] === y)
    refute(false)
}

fun <!VIPER_TEXT!>possibleHeldAlias<!>(a: Held, b: Held, x: Any, y: Any) {
    preconditions { b.items[0] === y }
    a.put(x)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.items[0] === y<!>)
}

fun <!VIPER_TEXT!>writesOtherHeld<!>(a: Held, b: Held, x: Any) {
    postconditions<Unit> { changes(a) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.items[0] = x<!>
}
