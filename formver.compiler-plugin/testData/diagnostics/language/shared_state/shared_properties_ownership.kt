// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)

<!VIPER_TEXT!>class Pair2<!>(var counter: @Unique Counter)

fun <!VIPER_TEXT!>setTo5<!>(c: @Borrowed Counter) {
    postconditions<Unit> { c.n == 5 }
    c.n = 5
}

fun <!VIPER_TEXT!>need5<!>(c: @Borrowed Counter) {
    preconditions { c.n == 5 }
}

fun <!VIPER_TEXT!>keep<!>(c: Counter) {
    preconditions { c.n == c.n }
    postconditions<Unit> { c.n == old(c.n) }
}

fun <!VIPER_TEXT!>sharedLoan<!>(c: Counter) {
    setTo5(c)
    need5(c)
}

fun <!VIPER_TEXT!>staleLoan<!>() {
    val c: @Unique Counter = Counter(0)
    setTo5(c)
    c.n = 1
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>need5(c)<!>
}

fun <!VIPER_TEXT!>staleNestedLoan<!>(pair: @Unique @Borrowed Pair2) {
    setTo5(pair.counter)
    pair.counter.n = 1
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>need5(pair.counter)<!>
}

fun <!VIPER_TEXT!>staleAtBranch<!>(b: Boolean) {
    val c = Counter(0)
    setTo5(c)
    c.n = 1
    if (b) keep(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}

fun <!VIPER_TEXT!>staleAtJump<!>(b: Boolean) {
    val c = Counter(0)
    run {
        setTo5(c)
        c.n = 1
        if (b) return@run
        keep(c)
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}

fun <!VIPER_TEXT!>staleAtLoop<!>(k: Int) {
    val c = Counter(0)
    setTo5(c)
    c.n = 1
    var i = 0
    while (i < k) {
        keep(c)
        i = i + 1
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}

fun <!VIPER_TEXT!>staleConditional<!>(b: Boolean) {
    val c = Counter(0)
    val d = Counter(0)
    setTo5(c)
    setTo5(d)
    c.n = 1
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>need5(if (b) c else d)<!>
}

fun <!VIPER_TEXT!>staleResult<!>(): Counter {
    postconditions<Counter> { result -> result.n == 5 }
    val c = Counter(0)
    setTo5(c)
    c.n = 1
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return c<!>
}

fun <!VIPER_TEXT!>staleStore<!>() {
    val c = Counter(0)
    setTo5(c)
    c.n = 1
    val shared: Counter = c
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shared.n == 5<!>)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>inlineNeed5<!>(c: @Borrowed Counter) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}

fun <!VIPER_TEXT!>staleInlineLoan<!>() {
    val c = Counter(0)
    setTo5(c)
    c.n = 1
    inlineNeed5(c)
}

fun <!VIPER_TEXT!>inLambda<!>(c: Counter) {
    c.n = 1
    if (c.n == 1) {
        val check: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>) }
        c.n = 2
        check()
    }
}
