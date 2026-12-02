// UNIQUE_CHECK_ONLY
// DIAGNOSTIC_KINDS

import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Pure
import org.jetbrains.kotlin.formver.plugin.Unique

class Node {
    var value: Int = 0
}

fun borrow(node: @Borrowed Node) {}

fun later(block: () -> Unit) {}

fun `lambda captures unique parameter`(node: @Unique Node) {
    later <!INVALID_UNIQUENESS_CAPTURE!>{ borrow(node) }<!>
}

fun `lambda captures a later owned local only once`() {
    val late: @Unique Node = Node()
    late.value = 1
    late.value = 2
    later <!INVALID_UNIQUENESS_CAPTURE!>{ borrow(late); borrow(late) }<!>
}

@Pure
fun `lambda captures an owned root through a read only view`(root: @Unique Node): Int {
    val view = root
    val read = <!INVALID_UNIQUENESS_CAPTURE!>{ <!UNSUPPORTED_OWNERSHIP!>view<!>.value }<!>
    return 0
}

fun `lambda captures borrowed parameter`(node: @Borrowed Node) {
    later <!INVALID_UNIQUENESS_CAPTURE, LOCALITY_MISMATCH!>{ borrow(node) }<!>
}

fun `anonymous object captures unique local`() {
    val node: @Unique Node = Node()
    val obj = <!INVALID_UNIQUENESS_CAPTURE!>object<!> {
        fun touch() { node.value = 1 }
    }
}

fun `local class captures unique parameter`(node: @Unique Node) {
    <!INVALID_UNIQUENESS_CAPTURE!>class Local {
        fun touch() { node.value = 1 }
    }<!>
}

fun `local function captures unique parameter`(node: @Unique Node) {
    <!INVALID_UNIQUENESS_CAPTURE!>fun touch() { node.value = 1 }<!>
}

fun `separate lambda inside in place lambda captures unique parameter`(node: @Unique Node) {
    run {
        later <!INVALID_UNIQUENESS_CAPTURE!>{ borrow(node) }<!>
    }
}

fun @Unique Node.`lambda captures unique receiver`() {
    later <!INVALID_UNIQUENESS_CAPTURE!>{ borrow(this) }<!>
}

fun makeNode(): @Unique Node = Node()

fun `lambda captures plain parameter`(n: Int) {
    later { n + 1 }
}

fun `lambda captures inferred unique local`() {
    val node = makeNode()
    later { node.value = 1 }
    node.value = 2
}

fun consume(node: @Unique Node) {}

fun `local function captures inferred unique local`() {
    val node = makeNode()
    fun touch() { node.value = 1 }
    touch()
    consume(<!UNIQUENESS_MISMATCH!>node<!>)
}

fun `anonymous object captures inferred unique local`() {
    val node = makeNode()
    val obj = <!INVALID_UNIQUENESS_CAPTURE!>object<!> {
        fun touch() { node.value = 1 }
    }
}

fun `shared set cannot satisfy an explicit owned borrow`(shared: MutableSet<Int>) {
    fun append(refs: @Unique @Borrowed MutableSet<Int>) {
        if (refs.size < Int.MAX_VALUE) refs.add(1)
    }
    append(<!UNIQUENESS_MISMATCH!>shared<!>)
}
