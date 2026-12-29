// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>positive<!>(x: Int): Int {
    preconditions { x > 0 }
    return x
}

<!VIPER_TEXT!>enum class PlainEntry<!> {
    A;

    val y = 1
    init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>y == 2<!>) }
}

<!VIPER_TEXT!>enum class NoEntry<!> {
    ;

    val y = 1
    init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>y == 2<!>) }
}

<!VIPER_TEXT!>enum class Argument<!>(val n: Int) { A(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>) }

<!VIPER_TEXT!>enum class DefaultArgument<!>(val n: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>) { A }

<!VIPER_TEXT!>enum class SecondaryArgument<!>(val n: Int) {
    A("a");

    constructor(s: String) : this(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>)
}

<!VIPER_TEXT!>enum class ConstructorForEntries<!>(val n: Int) {
    A(1), B(2);

    val next = n + 1
    init {
        verify(next > 1)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 1<!>)
    }
}

<!VIPER_TEXT!>enum class UnusedConstructor<!>(val n: Int) {
    A(1), B(3);

    constructor(s: String) : this(5) { verify(n == 5) }
    constructor(b: Boolean) : this(5) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }
}

<!VIPER_TEXT!>enum class EntryInitializer<!>(val n: Int) {
    A(1) {
        init {
            verify(n == 1)
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 2<!>)
        }
    },
    B(2) { val z = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!> },
    C(3) { override fun <!VIPER_TEXT!>f<!>(): Int = n };

    open fun <!VIPER_TEXT!>f<!>(): Int = 1
}

enum class EntryReadsOwnProperty(val n: Int) {
    <!VERIFICATION_SKIPPED!>A<!>(1) {
        <!UNSUPPORTED_FEATURE!>val z = 2<!>
        init { verify(z == 2) }
    }
}

<!VERIFICATION_SKIPPED, VIPER_TEXT!>enum class EntryDelegate<!>(val n: Int) {
    A(1) { <!UNSUPPORTED_FEATURE!>val <!VERIFICATION_SKIPPED!>z<!> by lazy { 1 }<!> }
}

<!VERIFICATION_SKIPPED!>enum class EntryDiscipline<!>(val n: Int) {
    A(1) {
        val z: Int
        init { show(); z = 2 }
    };

    fun <!VIPER_TEXT!>show<!>() {}
}

<!VIPER_TEXT!>enum class EarlierEntry<!>(val n: Int) { A(1), B(A.n) }

enum class SameEntry(val previous: Any?) {
    <!VERIFICATION_SKIPPED!>A<!>(null), <!VERIFICATION_SKIPPED!>B<!>(A);

    init {
        val a: SameEntry? = <!UNINITIALIZED_ENUM_ENTRY, UNSUPPORTED_FEATURE!>A<!>
        verify(a != null)
    }
}

<!VIPER_TEXT!>enum class OptedOutConstructor<!> {
    A("a", <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>),
    B("b", 1) { init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 1<!>) } };

    val n: Int

    @NeverVerify constructor(s: String, m: Int) {
        n = m
        verify(false)
    }
}

<!VIPER_TEXT!>enum class OnlyOptedOutCalls<!>(val n: Int) {
    A("a");

    init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n > 0<!>) }

    @NeverVerify constructor(s: String) : this(1)
}

<!VIPER_TEXT!>object Shared<!> { var kept: Escaping? = null }

fun <!VIPER_TEXT!>writeShared<!>() {
    val kept = Shared.kept
    if (kept != null) kept.n = 5
}

<!VERIFICATION_SKIPPED, VIPER_TEXT!>enum class Escaping<!> {
    A;

    var n = 0
    init {
        Shared.kept = this
        writeShared()
        verify(<!UNSUPPORTED_OWNERSHIP!>n<!> == 0)
    }
}

<!VIPER_TEXT!>enum class Ordinary<!>(val symbol: String, val weight: Double, val sizes: IntArray, val apply: (Int, Int) -> Int) {
    PLUS("+", 1.5, intArrayOf(1, 2), { a, b -> a + b }),
    MINUS("-", 2.5, intArrayOf(), { a, b -> a - b }),
}
