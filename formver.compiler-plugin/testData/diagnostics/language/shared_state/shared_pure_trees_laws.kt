// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Trie<!>(var bits: Int, var buffer: @Unique Array<Any?>) {
    init { require(bits == 0 || buffer.size > 0 && buffer[0] != null) }
    @Law @Pure fun filled(): Boolean = bits == 0 || buffer.size > 0 && buffer[0] != null

    @Pure fun <!VIPER_TEXT!>rootFilled<!>(): Boolean {
        postconditions<Boolean> { it }
        return bits == 0 || buffer[0] != null
    }

    @Pure fun <!VIPER_TEXT!>childrenFilled<!>(): Boolean {
        postconditions<Boolean> { it }
        return forAll<Int> {
            (0 <= it && it < buffer.size && buffer[it] is Trie) implies (buffer[it] as Trie).rootFilled()
        }
    }

    @Pure fun <!VIPER_TEXT!>leftmost<!>(depth: Int): Int {
        preconditions { 0 <= depth; decreases(depth) }
        if (depth == 0 || bits == 0) return bits
        val cell = buffer[0]
        return if (cell is Trie) cell.leftmost(depth - 1) else bits
    }

    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>@Pure fun <!VIPER_TEXT!>nonZero<!>(): Boolean {
        postconditions<Boolean> { it }
        return bits != 0
    }<!>
}

<!VIPER_TEXT!>class Range<!>(var low: Int, var high: Int) {
    init { require(low < high) }
    @Law @Pure fun ordered(): Boolean = low < high
}

<!VIPER_TEXT!>class Chain<!>(val range: Range, var next: Chain?)

@Pure fun <!VIPER_TEXT!>width<!>(r: Range): Int {
    postconditions<Int> { it > 0 }
    return if (r.high > r.low) 1 else 0
}

@Pure fun <!VIPER_TEXT!>widthOf<!>(c: Chain?): Int {
    postconditions<Int> { it >= 0 }
    if (c == null) return 0
    val next = c.next
    return if (next == null) 0 else width(next.range)
}

fun <!VIPER_TEXT!>unknown<!>() {}

fun <!VIPER_TEXT!>reads<!>(t: Trie, u: Trie) {
    preconditions { t.buffer.size == 1 && t.buffer[0] === u; t.leftmost(1) >= 0 }
    verify(t.childrenFilled() && u.rootFilled())
    unknown()
    verify(t.childrenFilled())
    refute(false)
}

fun <!VIPER_TEXT!>between<!>(t: Trie, u: Trie, x: Any) {
    preconditions { u.bits == 0 && u.buffer.size == 1 }
    u.buffer[0] = null
    u.bits = 1
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>t.rootFilled()<!>
    u.buffer[0] = x
}

fun <!VIPER_TEXT!>verifyBetween<!>(c: Chain, r: Range) {
    preconditions { r.low < 100 }
    r.high = r.low
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>widthOf(c)<!> >= 0)
    r.high = r.low + 1
}

fun <!VIPER_TEXT!>quantifiedBetween<!>(c: Chain, r: Range) {
    preconditions { r.low < 100 }
    r.high = r.low
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>verify(forAll<Int> { (it > 0) implies (widthOf(c) >= 0) })<!>
    r.high = r.low + 1
}

fun <!VIPER_TEXT!>after<!>(c: Chain, r: Range) {
    preconditions { r.low < 100 }
    r.high = r.low
    r.high = r.low + 1
    verify(widthOf(c) >= 0 && widthOf(null) == 0)
    verify(forAll<Int> { (it > 0) implies (widthOf(c) >= 0) })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>widthOf(c) == 0<!>)
}

fun <!VIPER_TEXT!>loop<!>(c: Chain, n: Int) {
    var i = 0
    while (i < n) {
        loopInvariants { widthOf(c) >= 0 }
        c.range.high = 7
        c.range.low = 6
        i = i + 1
    }
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class Leaking<!>(first: Int, last: Int, holder: Holder) {
    var low = first
    var high = last
    init {
        holder.held = this
        verify(lawOfHeld(holder))
        require(first < last)
    }
    @Law @Pure fun ordered(): Boolean = low < high
}<!>

<!VIPER_TEXT!>class Holder<!>(var held: Leaking?)

@Pure fun <!VIPER_TEXT!>lawOfHeld<!>(h: Holder): Boolean {
    postconditions<Boolean> { it }
    val held = h.held
    return held == null || held.low < held.high
}

// VACUOUS: Impossible con EXIT
<!VIPER_TEXT!>class Impossible<!>(var x: Int) {
    init { require(x != x) }
    @Law @Pure fun never(): Boolean = x != x
}

open <!VIPER_TEXT!>class Shape<!>
<!VIPER_TEXT!>class Parent<!>(var child: Impossible) : Shape()
<!VIPER_TEXT!>class Plain<!>(var x: Int) : Shape()

@Pure fun <!VIPER_TEXT!>childOf<!>(s: Shape): Int = if (s is Parent) s.child.x else 0

fun <!VIPER_TEXT!>unrelatedRoot<!>(p: Plain) {
    childOf(p)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}

<!VIPER_TEXT!>class Cell<!><T>(var items: @Unique Array<T>) {
    init { require(items.size == 1 && items[0] != null) }
    @Law @Pure fun filled(): Boolean = items.size == 1 && items[0] != null
}

@Pure fun <!VIPER_TEXT!>firstOf<!>(c: Cell<Impossible>): Int = c.items[0].x

@Suppress("UNCHECKED_CAST")
@Pure fun <!VIPER_TEXT!>castFirst<!>(c: Any): Int = if (c is Cell<*>) firstOf(c as Cell<Impossible>) else 0

fun <!VIPER_TEXT!>otherElements<!>(c: Cell<String>) {
    castFirst(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}

<!VIPER_TEXT!>class Ranges<!>(var all: @Unique Array<Range>) {
    init { require(all.size == 1 && (all[0] as Any?) != null) }
    @Law @Pure fun one(): Boolean = all.size == 1 && (all[0] as Any?) != null
}

@Pure fun <!VIPER_TEXT!>firstWidth<!>(r: Ranges): Int {
    postconditions<Int> { it > 0 }
    return width(r.all[0])
}
