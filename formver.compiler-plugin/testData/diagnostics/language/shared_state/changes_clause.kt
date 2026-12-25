// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)
<!VIPER_TEXT!>class Node<!>(var bitmap: Int, var next: Node?, val cells: Array<Any?>)
<!VIPER_TEXT!>class Volatile<!>(@kotlin.concurrent.Volatile var v: Int)

fun <!VIPER_TEXT!>unknown<!>() {}

fun <!VIPER_TEXT!>bump<!>(c: Counter) {
    preconditions { c.n < 100 }
    postconditions<Unit> { changes(c); c.n == old(c.n) + 1 }
    c.n = c.n + 1
}

fun <!VIPER_TEXT!>keepsOther<!>(a: Counter, b: Counter) {
    preconditions { a !== b && a.n == 1 && b.n == 5 }
    bump(a)
    verify(b.n == 5 && a.n == 2)
    refute(false)
}

fun <!VIPER_TEXT!>possibleAlias<!>(a: Counter, b: Counter) {
    preconditions { a.n == 1 && b.n == 1 }
    bump(a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.n == 1<!>)
}

fun <!VIPER_TEXT!>read<!>(a: Counter): Int {
    postconditions<Int> { changes() }
    return a.n
}

fun <!VIPER_TEXT!>keepsAll<!>(a: Counter) {
    preconditions { a.n == 1 }
    read(a)
    verify(a.n == 1)
}

fun <!VIPER_TEXT!>writesOther<!>(a: Counter, b: Counter) {
    postconditions<Unit> { changes(a) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.n = 1<!>
}

fun <!VIPER_TEXT!>writesAlias<!>(a: Counter, b: Counter) {
    preconditions { a === b }
    postconditions<Unit> { changes(a) }
    b.n = 1
}

fun <!VIPER_TEXT!>callsUnknown<!>(a: Counter) {
    postconditions<Unit> { changes(a) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>unknown()<!>
}

fun <!VIPER_TEXT!>callsFunctionObject<!>(a: Counter, f: () -> Unit) {
    postconditions<Unit> { changes(a) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>f()<!>
}

fun <!VIPER_TEXT!>callsEquals<!>(a: Any, b: Any): Boolean {
    postconditions<Boolean> { changes() }
    return <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>
}

fun <!VIPER_TEXT!>readsVolatile<!>(v: Volatile): Int {
    postconditions<Int> { changes() }
    return <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>v.v<!>
}

fun <!VIPER_TEXT!>appends<!>(b: StringBuilder) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.append("x")<!>
}

fun <!VIPER_TEXT!>callsBump<!>(a: Counter, b: Counter) {
    preconditions { a !== b && a.n < 100 && b.n < 100 }
    postconditions<Unit> { changes(a) }
    bump(a)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>bump(b)<!>
}

fun <!VIPER_TEXT!>recursive<!>(node: Node, k: Int) {
    postconditions<Unit> { changes(node); node.next === old(node.next) }
    val next = node.next
    node.bitmap = k
    if (k > 0) recursive(node, k - 1)
    verify(node.next === next)
}

fun <!VIPER_TEXT!>loops<!>(a: Counter, b: Counter, k: Int) {
    postconditions<Unit> { changes(a) }
    var x = a
    var i = 0
    while (i < k) {
        loopInvariants { i >= 0 }
        a.n = i
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.n = i<!>
        x = b
        i = i + 1
    }
}

fun <!VIPER_TEXT!>clearNext<!>(node: Node) {
    postconditions<Unit> { changes(node.next) }
    val next = node.next
    if (next != null) next.bitmap = 0
}

fun <!VIPER_TEXT!>callsClearNext<!>(node: Node, other: Node) {
    preconditions { other !== node.next && node !== node.next && other.bitmap == 4 && node.bitmap == 1 }
    clearNext(node)
    verify(other.bitmap == 4)
    verify(node.bitmap == 1)
}

fun <!VIPER_TEXT!>replacesNext<!>(node: Node) {
    postconditions<Unit> { changes(node, node.next) }
    val next = node.next
    node.next = null
    if (next != null) next.bitmap = 2
}

fun <!VIPER_TEXT!>throwsAfterWrite<!>(a: Counter, fail: Boolean) {
    postconditions<Unit> { changes(a) }
    a.n = 7
    if (fail) throw IllegalStateException("no")
}

fun <!VIPER_TEXT!>catches<!>(a: Counter, b: Counter, fail: Boolean) {
    preconditions { a !== b && a.n == 1 && b.n == 1 }
    try {
        throwsAfterWrite(a, fail)
    } catch (e: Exception) {
        verify(b.n == 1)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 1<!>)
    }
}

fun <!VIPER_TEXT!>writesInFinally<!>(a: Counter, b: Counter, fail: Boolean) {
    postconditions<Unit> { changes(a) }
    try { throwsAfterWrite(a, fail) } finally { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.n = 3<!> }
}

fun <!VIPER_TEXT!>writesInLambda<!>(a: Counter, b: Counter) {
    postconditions<Unit> { changes(a) }
    a.apply { n = 1 }
    b.let { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>it.n = 2<!> }
}

<!VIPER_TEXT!>class Bits<!>(n0: Int) {
    var n: Int = n0
        <!VIPER_TEXT!>set<!>(value) {
            postconditions<Unit> { changes(this@Bits); n == value }
            field = value
        }
}

fun <!VIPER_TEXT!>callsSetter<!>(b: Bits, c: Counter) {
    preconditions { c.n == 2 }
    postconditions<Unit> { changes(b) }
    b.n = 4
    verify(b.n == 4 && c.n == 2)
}
