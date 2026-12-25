// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(var bits: Int, var next: Node?) {
    init { require(bits >= 0) }
    @Law @Pure fun nonNegative(): Boolean = bits >= 0
}

<!VIPER_TEXT!>class Box<!>(var root: Node)

<!VIPER_TEXT!>class Outer<!>(val box: Box)

<!VIPER_TEXT!>class Counted<!>(var root: Node, var count: Int) {
    init { require(count >= 0) }
    @Law @Pure fun counts(): Boolean = count >= 0
}

<!VIPER_TEXT!>class Nodes<!>(var all: @Unique Array<Node>) {
    init { require(all.size == 1 && (all[0] as Any?) != null) }
    @Law @Pure fun one(): Boolean = all.size == 1 && (all[0] as Any?) != null
}

<!VIPER_TEXT!>class Slots<!>(var all: @Unique Array<Any?>) {
    init { require(all.size == 1 && all[0] != null) }
    @Law @Pure fun one(): Boolean = all.size == 1 && all[0] != null
}

@Pure fun <!VIPER_TEXT!>last<!>(n: Node?, depth: Int): Int {
    preconditions { 0 <= depth; decreases(depth) }
    postconditions<Int> { it >= 0 }
    if (n == null) return 0
    return if (depth == 0) n.bits else last(n.next, depth - 1)
}

@Pure fun <!VIPER_TEXT!>bitsOf<!>(n: Node): Int {
    postconditions<Int> { it >= 0 }
    return n.bits
}

@Pure fun <!VIPER_TEXT!>countOf<!>(c: Counted): Int {
    postconditions<Int> { it >= 0 }
    return if (c.root.bits == 0) 0 else c.count
}

fun <!VIPER_TEXT!>unknown<!>() {}

fun <!VIPER_TEXT!>property<!>(b: Box) {
    preconditions { last(b.root, 2) == 3 }
    postconditions<Unit> { last(b.root, 2) == old(last(b.root, 2)) }
    refute(false)
}

fun <!VIPER_TEXT!>path<!>(o: Outer) {
    preconditions { last(o.box.root.next, 2) == 3 }
    postconditions<Unit> { last(o.box.root.next, 2) >= 0 }
    unknown()
}

fun <!VIPER_TEXT!>ofAny<!>(x: Any) {
    preconditions { x is Box && last(x.root, 2) == 3 }
}

fun <!VIPER_TEXT!>result<!>(b: Box): Box {
    postconditions<Box> { last(it.root, 2) >= 0 }
    return b
}

fun <!VIPER_TEXT!>flat<!>(b: Box) {
    preconditions { bitsOf(b.root) == 3 }
}

fun <!VIPER_TEXT!>counted<!>(c: Counted) {
    preconditions { last(c.root, 2) == 3 && countOf(c) >= 0 }
}

fun <!VIPER_TEXT!>element<!>(n: Nodes) {
    preconditions { last(n.all[0], 2) == 3 }
}

fun <!VIPER_TEXT!>quantified<!>(n: Nodes) {
    preconditions { forAll<Int> { (0 <= it && it < n.all.size) implies (last(n.all[it], 1) >= 0) } }
}

fun <!VIPER_TEXT!>castElement<!>(s: Slots) {
    preconditions { s.all[0] is Node && last(s.all[0] as Node, 2) == 3 }
}

fun <!VIPER_TEXT!>calls<!>(b: Box) {
    preconditions { last(b.root, 2) == 3 }
    property(b)
    result(b)
}

fun <!VIPER_TEXT!>callsElement<!>(n: Nodes) {
    preconditions { last(n.all[0], 2) == 3 }
    element(n)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>element(n)<!>
}

fun <!VIPER_TEXT!>loop<!>(b: Box, n: Int) {
    var i = 0
    while (i < n) {
        loopInvariants { last(b.root, 2) >= 0 }
        b.root = Node(5, b.root)
        i = i + 1
    }
}

fun <!VIPER_TEXT!>tooStrong<!>(b: Box) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { last(b.root, 2) > 0 }
}<!>

fun <!VIPER_TEXT!>changed<!>(b: Box) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { last(b.root, 2) == 3 }
    postconditions<Unit> { last(b.root, 2) == 3 }
    unknown()
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>broken<!>(b: Box) {
    postconditions<Unit> { last(b.root, 2) >= 0 }
    b.root.bits = -1
}<!>

fun <!VIPER_TEXT!>brokenAtCall<!>(b: Box) {
    val root = b.root
    root.bits = -1
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result(b)<!>
    root.bits = 1
}

fun <!VIPER_TEXT!>brokenAtLoop<!>(b: Box) {
    val root = b.root
    root.bits = -1
    var i = 0
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>while (i < 3) {
        loopInvariants { last(b.root, 2) >= 0 }
        i = i + 1
    }<!>
    root.bits = 1
}

fun <!VIPER_TEXT!>brokenElement<!>(n: Nodes) {
    n.all[0].bits = -1
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>element(n)<!>
    n.all[0].bits = 1
}

<!VIPER_TEXT!>class Holder<!>(var held: Leaking?)

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class Leaking<!>(first: Int, holder: Holder) {
    var low = first
    init {
        holder.held = this
        heldIsLawful(holder)
        require(first >= 0)
    }
    @Law @Pure fun nonNegative(): Boolean = low >= 0
}<!>

@Pure fun <!VIPER_TEXT!>lowOf<!>(l: Leaking?): Int {
    postconditions<Int> { it >= 0 }
    return if (l == null) 0 else l.low
}

fun <!VIPER_TEXT!>heldIsLawful<!>(h: Holder) {
    postconditions<Unit> { lowOf(h.held) >= 0 }
}

<!VIPER_TEXT!>class Early<!>(first: Int, holder: Holder) {
    var low = first
    init {
        heldIsLawful(holder)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>low >= 0<!>)
        require(first >= 0)
    }
    @Law @Pure fun nonNegative(): Boolean = low >= 0
}

// VACUOUS: Impossible con EXIT
<!VIPER_TEXT!>class Impossible<!>(var x: Int, var next: Impossible?) {
    init { require(x != x) }
    @Law @Pure fun never(): Boolean = x != x
}

<!VIPER_TEXT!>class Cell<!><T>(var items: @Unique Array<T>) {
    init { require(items.size == 1 && items[0] != null) }
    @Law @Pure fun filled(): Boolean = items.size == 1 && items[0] != null
}

@Pure fun <!VIPER_TEXT!>xOf<!>(i: Impossible?, depth: Int): Int {
    preconditions { 0 <= depth; decreases(depth) }
    return if (i == null) 0 else if (depth == 0) i.x else xOf(i.next, depth - 1)
}

@Suppress("UNCHECKED_CAST")
fun <!VIPER_TEXT!>castCell<!>(c: Cell<*>) {
    preconditions { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>xOf((c as Cell<Impossible>).items[0], 1)<!> == 0 }
}
