import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)
<!VIPER_TEXT!>class Outer<!>(val cell: @Unique Cell)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>setField<!>(a: @Unique @Borrowed Cell, b: @Unique @Borrowed Cell, c: Boolean) {
    preconditions { a.n == 5 }
    <!UNSUPPORTED_OWNERSHIP!>(if (c) a else b).n = 0<!>
    verify(a.n == 5)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>setElvis<!>(a: @Unique @Borrowed Cell?, b: @Unique @Borrowed Cell) {
    preconditions { b.n == 5 }
    <!UNSUPPORTED_OWNERSHIP!>(a ?: b).n = 0<!>
    verify(b.n == 5)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>setWhen<!>(a: @Unique @Borrowed Outer, b: @Unique @Borrowed Cell, k: Int) {
    preconditions { a.cell.n == 5 }
    <!UNSUPPORTED_OWNERSHIP!>when (k) { 0 -> a.cell; else -> b }.n = 0<!>
    verify(a.cell.n == 5)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>append<!>(a: @Unique @Borrowed StringBuilder, b: @Unique @Borrowed StringBuilder, c: Boolean) {
    preconditions { a.length == 0 }
    <!UNSUPPORTED_OWNERSHIP!>(if (c) a else b).append("x")<!>
    verify(a.length == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>setIf<!>(a: @Unique @Borrowed IntArray, b: @Unique @Borrowed IntArray, c: Boolean) {
    preconditions { a.size == 1 && b.size == 1 && a[0] == 5 }
    <!UNSUPPORTED_OWNERSHIP!>(if (c) a else b)[0] = 0<!>
    verify(a[0] == 5)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>fillIf<!>(a: @Unique @Borrowed IntArray, b: @Unique @Borrowed IntArray, c: Boolean) {
    preconditions { a.size == 1 && b.size == 1 && a[0] == 5 }
    <!UNSUPPORTED_OWNERSHIP!>(if (c) a else b).fill(0)<!>
    verify(a[0] == 5)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>copyIf<!>(src: IntArray, a: @Unique @Borrowed IntArray, b: @Unique @Borrowed IntArray, c: Boolean) {
    preconditions { src.size == 1 && a.size == 1 && b.size == 1 && a[0] == 5 }
    <!UNSUPPORTED_OWNERSHIP!>src.copyInto(if (c) a else b)<!>
    verify(a[0] == 5)
}

@Pure
fun <!VIPER_TEXT!>pick<!>(c: Boolean, a: Cell, b: Cell): Cell = if (c) a else b

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>setPicked<!>(a: @Unique Cell, b: @Unique Cell, c: Boolean) {
    preconditions { a.n == 5 }
    <!UNSUPPORTED_OWNERSHIP!>pick(c, a, b).n = 0<!>
    verify(a.n == 5)
}

fun <!VIPER_TEXT!>setSafe<!>(a: @Unique @Borrowed Cell?) {
    postconditions<Unit> { (a != null) implies (a!!.n == 0) }
    a?.n = 0
}

fun <!VIPER_TEXT!>zeroShared<!>(x: @Borrowed Cell) { x.n = 0 }

fun <!VIPER_TEXT!>passShared<!>(a: @Unique @Borrowed Cell, b: @Unique @Borrowed Cell, c: Boolean) {
    preconditions { a.n == 5 }
    zeroShared(if (c) a else b)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 5<!>)
}

fun <!VIPER_TEXT!>passSharedBelow<!>(a: @Unique @Borrowed Outer, b: @Unique @Borrowed Outer, c: Boolean) {
    preconditions { a.cell.n == 5 }
    zeroShared((if (c) a else b).cell)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.cell.n == 5<!>)
}

fun <!VIPER_TEXT!>passSharedKeepsOther<!>(a: @Unique @Borrowed Cell, b: @Unique @Borrowed Cell, other: @Unique @Borrowed Cell, c: Boolean) {
    preconditions { other.n == 5 }
    zeroShared(if (c) a else b)
    verify(other.n == 5)
    a.n = 1
    verify(a.n == 1)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>zeroInline<!>(x: @Borrowed Cell) { x.n = 0 }

fun <!VIPER_TEXT!>passInline<!>(a: @Unique @Borrowed Cell, b: @Unique @Borrowed Cell, c: Boolean) {
    preconditions { a.n == 5 }
    zeroInline(if (c) a else b)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 5<!>)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>leaveEarly<!>(x: @Borrowed Cell, stop: Boolean): Int {
    x.n = 0
    if (stop) return 1
    return 2
}

fun <!VIPER_TEXT!>passInlineEarlyReturn<!>(a: @Unique @Borrowed Cell, b: @Unique @Borrowed Cell, c: Boolean, stop: Boolean) {
    preconditions { a.n == 5 }
    leaveEarly(if (c) a else b, stop)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 5<!>)
}

fun <!VIPER_TEXT!>passLambda<!>(a: @Unique @Borrowed Cell, b: @Unique @Borrowed Cell, c: Boolean, f: (@Borrowed Cell) -> Unit) {
    preconditions { a.n == 5 }
    f(if (c) a else b)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 5<!>)
}

fun <!VIPER_TEXT!>setSharedArm<!>(a: Cell, b: Cell, c: Boolean) {
    (if (c) a else b).n = 0
}
