// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Owner<!>

<!VIPER_TEXT!>class Node<!>(var n: Int, var next: Node?) {
    fun <!VIPER_TEXT!>put<!>(owner: Owner?, value: Int) {
        postconditions<Unit> { changes(if (owner == null) null else this@Node) }
        if (owner != null) n = value
    }

    fun <!VIPER_TEXT!>putAlways<!>(owner: Owner?, value: Int) {
        postconditions<Unit> { changes(if (owner == null) null else this@Node) }
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n = value<!>
    }

    fun <!VIPER_TEXT!>putWrongBranch<!>(owner: Owner?, value: Int) {
        postconditions<Unit> { changes(if (owner == null) null else this@Node) }
        if (owner == null) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n = value<!>
    }
}

fun <!VIPER_TEXT!>keepsWithoutOwner<!>(node: Node) {
    preconditions { node.n == 1 }
    node.put(null, 2)
    verify(node.n == 1)
}

fun <!VIPER_TEXT!>losesWithOwner<!>(node: Node, owner: Owner) {
    preconditions { node.n == 1 }
    node.put(owner, 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.n == 1<!>)
}

fun <!VIPER_TEXT!>keepsOther<!>(node: Node, other: Node, owner: Owner?) {
    preconditions { node !== other && other.n == 1 }
    node.put(owner, 2)
    verify(other.n == 1)
}

fun <!VIPER_TEXT!>either<!>(a: Node, b: Node) {
    postconditions<Unit> { changes(if (a.n == 0) a else b) }
    if (a.n == 0) a.n = 1 else b.n = 1
}

fun <!VIPER_TEXT!>conditionBeforeCall<!>(a: Node, b: Node) {
    preconditions { a !== b && a.n == 0 && b.n == 5 }
    either(a, b)
    verify(b.n == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 0<!>)
}

fun <!VIPER_TEXT!>callsConditional<!>(a: Node, b: Node) {
    preconditions { a.n != 0 }
    postconditions<Unit> { changes(b) }
    either(a, b)
}

fun <!VIPER_TEXT!>callsConditionalUnlisted<!>(a: Node, b: Node) {
    postconditions<Unit> { changes(b) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>either(a, b)<!>
}

fun <!VIPER_TEXT!>nested<!>(a: Node, owner: Owner?) {
    postconditions<Unit> { changes(if (owner == null) null else if (a.next == null) a else a.next) }
    if (owner != null) {
        val next = a.next
        if (next == null) a.n = 1 else next.n = 1
    }
}
