// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var x: Int)

fun <!VIPER_TEXT!>positive<!>(n: Int): Int {
    preconditions { n > 0 }
    return n
}

fun <!VIPER_TEXT!>falseClaim<!>(n: Int = run { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>1 == 2<!>); 3 }): Int = n

fun <!VIPER_TEXT!>brokenPrecondition<!>(n: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>): Int = n

fun <!VIPER_TEXT!>callback<!>(f: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>1 == 2<!>) }) {
    f()
}

fun <!VIPER_TEXT!>unknownArgument<!>(a: Int, b: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(a)<!>): Int = a + b

fun <!VIPER_TEXT!>impossibleValue<!>(n: Nothing = run { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>1 == 2<!>); throw IllegalStateException() }) {}

fun <!VIPER_TEXT!>readsUnique<!>(c: @Unique Cell, n: Int = run { verify(c.x == c.x); c.x }): Int = n

@Pure
fun <!VIPER_TEXT!>pureFunction<!>(n: Int = run { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>1 == 2<!>); 3 }): Int = n

@NeverVerify
fun <!VIPER_TEXT!>optedOut<!>(n: Int = positive(-1)): Int = n

<!VIPER_TEXT!>class Primary<!>(val x: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>)

<!VIPER_TEXT!>class Secondary<!>(val x: Int) {
    constructor(a: Int, b: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>) : this(a + b)

    @NeverVerify
    constructor(a: Int, b: Int, c: Int = positive(-1)) : this(a + b + c)
}

abstract <!VIPER_TEXT!>class Abstract<!>(val x: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>)

interface Shape {
    fun <!VIPER_TEXT!>scaled<!>(factor: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>): Int
    fun <!VIPER_TEXT!>self<!>(other: Shape = this): Boolean
}

fun <!VIPER_TEXT!>outer<!>(limit: Int) {
    fun <!VIPER_TEXT!>local<!>(n: Int = run { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>limit == 0<!>); limit }): Int = n
    local(1)
}

fun Cell.<!VIPER_TEXT!>extension<!>(n: Int = run { verify(this@extension === this@extension); <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!> }): Int = n

inline fun <T> <!VIPER_TEXT!>inlined<!>(f: () -> T, n: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>): T = f()

<!VIPER_TEXT!>enum class Width<!>(val bits: Int, val half: Int = positive(bits)) { W(64) }
