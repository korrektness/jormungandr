// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)

<!VIPER_TEXT!>class AnyHolder<!>(var a: @Unique Any)

<!VIPER_TEXT!>class Nested<!>(var n: Int, var inner: @Unique Counter)

fun <!VIPER_TEXT!>setTo5<!>(c: @Borrowed Counter) {
    postconditions<Unit> { c.n == 5 }
    c.n = 5
}

fun <!VIPER_TEXT!>need5<!>(a: @Borrowed Any) {
    preconditions { a is Counter && (a <!USELESS_CAST!>as Counter<!>).n == 5 }
}

fun <!VIPER_TEXT!>staleAnyLocal<!>() {
    val c: @Unique Counter = Counter(0)
    setTo5(c)
    c.n = 1
    val a: @Unique Any = c
    val s: Any = a
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(s as Counter).n == 5<!>)
}

fun <!VIPER_TEXT!>staleAnyProperty<!>() {
    val c: @Unique Counter = Counter(0)
    val o: @Unique AnyHolder = AnyHolder(Counter(0))
    setTo5(c)
    c.n = 1
    o.a = c
    val s: Any = o.a
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(s as Counter).n == 5<!>)
}

fun <!VIPER_TEXT!>staleAnyArgument<!>() {
    val c: @Unique Counter = Counter(0)
    setTo5(c)
    c.n = 1
    val a: @Unique Any = c
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>need5(a)<!>
}

fun <!VIPER_TEXT!>writesThroughAny<!>(a: @Unique @Borrowed Any) {
    if (a is Counter) setTo5(a)
}

fun <!VIPER_TEXT!>staleAfterLoan<!>() {
    val c: @Unique Counter = Counter(0)
    writesThroughAny(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 0<!>)
}

fun <!VIPER_TEXT!>staleAfterFieldLoan<!>(c: @Unique @Borrowed Nested) {
    c.inner.n = 0
    writesThroughAny(c.inner)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.inner.n == 0<!>)
}
