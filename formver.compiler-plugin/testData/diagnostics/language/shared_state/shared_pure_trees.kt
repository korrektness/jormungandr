// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(var n: Int, var next: Node?, val left: Node?)

@Pure fun <!VIPER_TEXT!>value<!>(c: Node): Int = c.n

@Pure fun <!VIPER_TEXT!>second<!>(c: Node): Int = if (c.next == null) 0 else value(c.next!!)

@Pure fun <!VIPER_TEXT!>leftValue<!>(c: Node): Int = c.left?.n ?: 0

@Pure fun Node.<!VIPER_TEXT!>bounded<!>(k: Int, depth: Int): Boolean {
    preconditions { 0 <= depth; decreases(depth) }
    if (n > k) return false
    val rest = next
    return depth == 0 || rest == null || rest.bounded(k, depth - 1)
}

@Pure fun <!VIPER_TEXT!>uncheckedNext<!>(c: Node): Int = <!NULL_ASSERTION_NOT_ESTABLISHED!>c.next!!<!>.n

@Pure fun <!VIPER_TEXT!>notDecreasing<!>(c: Node): Boolean {
    preconditions { decreases(c) }
    val rest = c.next
    return rest == null || <!TERMINATION_NOT_ESTABLISHED!>notDecreasing(rest)<!>
}

@Pure fun <!VIPER_TEXT!>leftAbove<!>(c: Node, k: Int): Boolean {
    preconditions { decreases(c) }
    val left = c.left
    return c.n > k && (left == null || leftAbove(left, k))
}

@Pure fun <!VIPER_TEXT!>length<!>(c: Node?, fuel: Int): Int {
    preconditions { 0 <= fuel && fuel <= 100; decreases(fuel) }
    postconditions<Int> { it <= fuel }
    return if (c == null || fuel == 0) 0 else 1 + length(c.next, fuel - 1)
}

fun <!VIPER_TEXT!>unknown<!>() {}

fun <!VIPER_TEXT!>reads<!>(c: Node, d: Node) {
    preconditions { c.next === d; d.n == 4 }
    verify(second(c) == 4)
    verify(second(c) == value(d))
    refute(false)
}

fun <!VIPER_TEXT!>readsLeft<!>(c: Node, d: Node) {
    preconditions { c.left === d }
    d.n = 5
    verify(leftValue(c) == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>leftValue(c) == 6<!>)
}

fun <!VIPER_TEXT!>unfolds<!>(c: Node, k: Int) {
    preconditions { c.bounded(k, 2) }
    verify(c.n <= k)
    val next = c.next
    if (next != null) verify(next.bounded(k, 1), next.n <= k)
    if (next != null) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>next.bounded(k, 2)<!>)
}

fun <!VIPER_TEXT!>cyclic<!>(c: Node) {
    c.next = c
    c.n = 1
    verify(second(c) == 1)
    verify(c.bounded(1, 0), c.bounded(1, 1))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.bounded(0, 0)<!>)
}

fun <!VIPER_TEXT!>writeChild<!>(c: Node, d: Node) {
    preconditions { c.next === d; c.bounded(3, 1) }
    val before = second(c)
    d.n = 7
    verify(second(c) == 7)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.bounded(3, 1)<!>)
}

fun <!VIPER_TEXT!>oldPicture<!>(c: Node, d: Node) {
    val before = c.bounded(3, 1)
    d.n = 7
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.bounded(3, 1) == before<!>)
}

fun <!VIPER_TEXT!>unknownCall<!>(c: Node) {
    val before = second(c)
    unknown()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>second(c) == before<!>)
}

fun <!VIPER_TEXT!>change<!>(c: Node) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { second(c) == old(second(c)) }
    c.next = null
}<!>

fun <!VIPER_TEXT!>lengths<!>(c: Node) {
    verify(length(null, 3) == 0)
    val before = length(c.next, 3)
    verify(length(c, 4) == before + 1)
    c.next = null
    verify(length(null, 3) == 0)
    verify(length(c, 4) == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>length(c, 4) == before + 1<!>)
}

fun <!VIPER_TEXT!>reference<!>(c: Node, d: Node) {
    c.next = d
    val read = ::second
    val before = read(c)
    d.n = before + 1
    verify(read(c) == d.n)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>read(c) == before<!>)
}

fun <!VIPER_TEXT!>loop<!>(c: Node, d: Node) {
    preconditions { c.next === d && c !== d }
    d.n = 0
    while (d.n < 3) {
        loopInvariants { second(c) == d.n && second(c) <= 3; c.next === d }
        d.n = d.n + 1
    }
    verify(second(c) == 3)
}
