// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB

import org.jetbrains.kotlin.formver.plugin.*

sealed <!VIPER_TEXT!>class Term<!>
open <!VIPER_TEXT!>class Atom<!> : Term()
<!VIPER_TEXT!>class MarkedAtom<!> : Atom()
<!VIPER_TEXT!>class Negation<!>(val term: Term) : Term()

fun <!VIPER_TEXT!>differentDepths<!>(x: Any) {
    if (x is MarkedAtom) verify(<!IMPOSSIBLE_IS_CHECK_WARNING!>x !is Negation<!>)
}

@Pure fun <!VIPER_TEXT!>classify<!>(term: Term): Int = when (term) {
    is Atom -> 0
    is Negation -> 1
}

fun <!VIPER_TEXT!>constructed<!>(term: Term) {
    val n: Term = Negation(term)
    verify(classify(n) == 1)
    val a: Term = Atom()
    verify(a !is MarkedAtom)
}

fun <!VIPER_TEXT!>delegatedConstruction<!>() {
    val value: Term = MarkedAtom()
    verify(value is Atom)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value !is Atom<!>)
}

fun <!VIPER_TEXT!>closedOutsideWhen<!>(term: Term) {
    verify(term is Atom || term is Negation)
}

fun <!VIPER_TEXT!>nullableClosed<!>(term: Term?) {
    verify(term == null || term is Atom || term is Negation)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>term is Atom || term is Negation<!>)
}

fun <!VIPER_TEXT!>openClass<!>(atom: Atom) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>atom !is MarkedAtom<!>)
}

interface Label
interface Left : Label
interface Right : Label
<!VIPER_TEXT!>class Both<!> : Left, Right

fun <!VIPER_TEXT!>interfaceOverlap<!>(label: Label) {
    if (label is Left) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>label !is Right<!>)
}

fun <!VIPER_TEXT!>nothingIsNotARuntimeClass<!>(value: Nothing?, a: Atom, n: Negation) {
    verify(<!SENSELESS_COMPARISON!>value == null<!>)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}
