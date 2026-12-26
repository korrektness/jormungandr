// DIAGNOSTIC_KINDS
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*
import java.util.concurrent.atomic.AtomicReference

<!VIPER_TEXT!>class Cell<!>(val value: Int)

<!VIPER_TEXT!>class Counter<!>(var n: Int)

fun <!VIPER_TEXT!>valueOf<!>(cell: Cell, other: Int, extra: Int = 0): Int {
    postconditions<Int> { it == cell.value }
    return cell.value
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>inlineValueOf<!>(cell: Cell, other: Int): Int = cell.value

inline fun Cell.<!VIPER_TEXT!>valueAfter<!>(block: () -> Unit): Int {
    block()
    return value
}

inline fun <!VIPER_TEXT!>borrowedAfter<!>(counter: @Unique @Borrowed Counter, block: () -> Unit): Int {
    block()
    return counter.n
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>borrowedValueOf<!>(counter: @Unique @Borrowed Counter, other: Int): Int = counter.n

fun <!VIPER_TEXT!>passesEarlierValue<!>(ref: AtomicReference<Cell>, a: Cell, b: Cell) {
    var x = a
    val withDefault = valueOf(x, run { x = b; 1 })
    verify(withDefault == a.value, x === b)
    x = a
    val inlined = inlineValueOf(x, run { x = b; 1 })
    verify(inlined == a.value, x === b)
    x = a
    val afterBlock = x.valueAfter { x = b }
    verify(afterBlock == a.value, x === b)
    val first = <!OPAQUE_CALL!>ref.get()<!>
    var y = first
    val platform = valueOf(y, run { y = b; 1 }, 2)
    verify(platform == first.value, y === b)
}

fun <!VIPER_TEXT!>platformArgument<!>(ref: AtomicReference<Cell>, b: Cell) {
    var x = <!OPAQUE_CALL!>ref.get()<!>
    val n = valueOf(x, run { x = b; 1 }, 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == b.value<!>)
}

fun <!VIPER_TEXT!>platformSearch<!>(ref: AtomicReference<IntArray>, b: IntArray) {
    var x = <!OPAQUE_CALL!>ref.get()<!>
    val n = x.indexOf(run { x = b; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n < b.size<!>)
}

fun <!VIPER_TEXT!>argumentBeforeDefault<!>(a: Cell, b: Cell) {
    var x = a
    val n = valueOf(x, run { x = b; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == b.value<!>)
}

fun <!VIPER_TEXT!>inlinedArgument<!>(a: Cell, b: Cell) {
    var x = a
    val n = inlineValueOf(x, run { x = b; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == b.value<!>)
}

fun <!VIPER_TEXT!>assignedInBlock<!>(a: Cell, b: Cell) {
    var x = a
    val n = x.valueAfter { x = b }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == b.value<!>)
}

fun <!VERIFICATION_SKIPPED!>borrowedAssignedInBlock<!>() {
    var x: @Unique Counter = Counter(1)
    val n = <!UNSUPPORTED_OWNERSHIP!>borrowedAfter(x) { x = Counter(2) }<!>
    verify(n == 2)
}

fun <!VERIFICATION_SKIPPED!>borrowedAssignedInArgument<!>() {
    var x: @Unique Counter = Counter(1)
    val n = <!UNSUPPORTED_OWNERSHIP!>borrowedValueOf(x, run { x = Counter(2); 1 })<!>
    verify(n == 2)
}

inline fun <!VIPER_TEXT!>setAfterDefault<!>(counter: @Borrowed Counter, spare: Int = 0, ignored: () -> Unit) {
    counter.n = 2
}

fun <!VERIFICATION_SKIPPED!>borrowedWithDefaultAssignedInBlock<!>() {
    var x: @Unique Counter = Counter(1)
    <!UNSUPPORTED_OWNERSHIP!>setAfterDefault(x) { x = Counter(3) }<!>
    verify(x.n == 1)
}

fun <!VIPER_TEXT!>setWithDefault<!>(counter: @Unique @Borrowed Counter, other: Int, spare: Int = 0) {
    postconditions<Unit> { counter.n == 2 }
    counter.n = 2
}

fun <!VERIFICATION_SKIPPED!>borrowedMaybeAssigned<!>(assign: Boolean) {
    var x: @Unique Counter = Counter(1)
    setWithDefault(<!UNSUPPORTED_OWNERSHIP!>x<!>, if (assign) { x = Counter(3); 0 } else 0)
    verify(x.n == 1)
}

fun <!VIPER_TEXT!>setWithCell<!>(counter: @Unique @Borrowed Counter, cell: Cell, other: Int) {
    postconditions<Unit> { counter.n == 2 }
    counter.n = 2
}

fun <!VIPER_TEXT!>borrowedMaybeAssignedWithCheck<!>(ref: AtomicReference<Cell>, assign: Boolean) {
    var x: @Unique Counter = Counter(1)
    setWithCell(x, <!OPAQUE_CALL!>ref.get()<!>, if (assign) { x = Counter(3); 0 } else 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x.n == 1<!>)
}

fun <!VIPER_TEXT!>borrowedWithDefault<!>() {
    var x: @Unique Counter = Counter(1)
    setAfterDefault(x) { }
    verify(x.n == 2)
}
