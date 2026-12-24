// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(var n: Int, var next: Node?, @Volatile var seen: Int)

@Pure fun <!VIPER_TEXT!>value<!>(c: Node): Int = c.n

@Pure fun <!VERIFICATION_SKIPPED!>throughChild<!>(c: Node): Int = <!UNSUPPORTED_OWNERSHIP!>c.next!!.n<!>

@Pure fun <!VERIFICATION_SKIPPED!>passesChild<!>(c: Node): Int = value(<!UNSUPPORTED_OWNERSHIP!>c.next!!<!>)

<!UNSUPPORTED_FEATURE!>@Pure fun <!VERIFICATION_SKIPPED!>returnsNode<!>(c: Node): Node? = c.next<!>

<!PURITY_VIOLATION!>@Pure fun <!VERIFICATION_SKIPPED!>readsVolatile<!>(c: Node): Int = <!UNSUPPORTED_OWNERSHIP!>c.seen<!><!>

@Pure fun <!VERIFICATION_SKIPPED!>measured<!>(c: Node, k: Int): Int {
    preconditions { decreases(value(<!UNSUPPORTED_OWNERSHIP!>c<!>)) }
    return if (value(c) <= 0) 0 else measured(c, k)
}

@Pure fun <!VERIFICATION_SKIPPED!>choice<!>(c: Node, d: Node, first: Boolean): Int = value(<!UNSUPPORTED_OWNERSHIP!>if (first) c else d<!>)

interface Sized {
    @Pure fun <!VIPER_TEXT!>size<!>(): Int
}

<!VIPER_TEXT!>class Bag<!>(var n: Int) : Sized {
    <!VIPER_VERIFICATION_ERROR!>@Pure override fun <!VERIFICATION_SKIPPED!>size<!>(): Int = <!UNSUPPORTED_OWNERSHIP!>n<!><!>
}

fun <!VERIFICATION_SKIPPED!>chosen<!>(c: Node, d: Node, first: Boolean) {
    verify(value(<!UNSUPPORTED_OWNERSHIP!>if (first) c else d<!>) == 0)
}

fun <!VERIFICATION_SKIPPED!>quantifiedNodes<!>(c: Node) {
    verify(forAll<Node> { value(<!UNSUPPORTED_OWNERSHIP!>it<!>) == value(<!UNSUPPORTED_OWNERSHIP!>it<!>) })
}

fun <!VERIFICATION_SKIPPED!>consumed<!>(c: @Unique Node) {
    postconditions<Unit> { value(<!UNSUPPORTED_OWNERSHIP!>c<!>) == 0 }
    c.n = 0
}

<!VIPER_TEXT!>class Leaf<!>(n: Int, var extra: Int) : Tree(n)

open <!VIPER_TEXT!>class Tree<!>(var n: Int)

@Pure fun <!VIPER_TEXT!>extra<!>(t: @Borrowed Tree): Int = if (t is Leaf) t.extra else 0

@Pure fun <!VIPER_TEXT!>uncheckedCast<!>(t: Tree): Int = (<!CAST_NOT_ESTABLISHED!>t as Leaf<!>).extra

fun <!VERIFICATION_SKIPPED!>ownedSubclass<!>(t: @Unique @Borrowed Tree): Int = <!UNSUPPORTED_FEATURE!>extra(t)<!>

@Synchronized
fun <!VERIFICATION_SKIPPED!>synchronizedContract<!>(c: Node) {
    postconditions<Unit> { value(<!UNSUPPORTED_OWNERSHIP!>c<!>) == 0 }
    c.n = 0
}

fun <!VIPER_TEXT!>throughVolatile<!>(c: Node, d: Node) {
    val before = value(c)
    d.seen
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value(c) == before<!>)
}

fun <!VERIFICATION_SKIPPED!>measuredLoop<!>(c: Node) {
    while (value(c) > 0) {
        loopInvariants { decreases(value(<!UNSUPPORTED_OWNERSHIP!>c<!>)) }
        c.n = c.n - 1
    }
}

@Pure fun Node.<!VIPER_TEXT!>other<!>(d: Node = this): Int = d.n

fun <!VERIFICATION_SKIPPED!>computedDefault<!>(c: Node) {
    postconditions<Unit> { <!UNSUPPORTED_FEATURE!>c.other()<!> == 0 }
}
