// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(@LawBound var v: Int, val next: @Unique Node?) {
    init { require(next == null || next.v < v) }
    @Law @Pure @Unique fun ordered() = next == null || <!INVALID_LAW!>next.v<!> < v
}

@Pure fun <!VIPER_TEXT!>nextValue<!>(n: Node): Int = n.next?.v ?: 0

fun <!VIPER_TEXT!>nodeUser<!>(n: Node) { val x = nextValue(n) }

fun <!VIPER_TEXT!>nodeUserWithFalseClaim<!>(n: Node) {
    val x = nextValue(n)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n.next == null<!>)
}

fun <!VIPER_TEXT!>ownedNodeDoesNotKnowRejectedLaw<!>(n: @Unique Node) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n.next == null || n.next.v < n.v<!>)
}

<!VIPER_TEXT!>class NonBoolean<!>(val v: Int) {
    init { require(v > 0) }
    <!INVALID_LAW!>@Law @Pure fun positive() = v<!>
}

fun <!VIPER_TEXT!>nonBooleanUser<!>(p: NonBoolean) { }

fun <!VIPER_TEXT!>nonBooleanUserWithFalseClaim<!>(p: NonBoolean) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.v > 0<!>) }

<!VIPER_TEXT!>class Box<!>(val w: Int)

interface Sized {
    @Pure fun <!VIPER_TEXT!>size<!>(): Int
    val other: Box
    @Law @Pure fun nonNegative() = size() >= 0 && <!INVALID_LAW!><!INVALID_LAW!>other<!>.w<!> == <!INVALID_LAW!><!INVALID_LAW!>other<!>.w<!>
}

fun <!VIPER_TEXT!>sizedUser<!>(p: Sized) { }

fun <!VIPER_TEXT!>sizedUserWithFalseClaim<!>(p: @Unique Sized) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.size() >= 0<!>) }
