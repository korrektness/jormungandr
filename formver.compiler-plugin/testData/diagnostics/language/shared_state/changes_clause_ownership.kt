// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)
<!VIPER_TEXT!>class Parent<!>(var child: @Unique Counter)
<!VIPER_TEXT!>class Reads<!>(val c: Counter) { val k = c.n }
<!VIPER_TEXT!>class Writes<!>(c: Counter) { init { c.n = 1 } }
<!VIPER_TEXT!>class Calls<!>(c: Counter) { init { unknown() } }
open <!VIPER_TEXT!>class Base<!>(c: Counter) { init { c.n = 1 } }
<!VIPER_TEXT!>class Derived<!>(c: Counter) : Base(c)

fun <!VIPER_TEXT!>unknown<!>() {}

fun <!VIPER_TEXT!>keep<!>(c: Counter) {
    postconditions<Unit> { changes() }
}

fun <!VIPER_TEXT!>writesNew<!>(): Counter {
    postconditions<Counter> { r -> changes(); r.n == 3 }
    val c = Counter(0)
    keep(c)
    c.n = 3
    return c
}

fun <!VIPER_TEXT!>writesNewArrays<!>(n: Int): Array<Any?> {
    preconditions { n >= 1 }
    postconditions<Array<Any?>> { changes() }
    val r = arrayOfNulls<Any?>(n)
    r[0] = "a"
    val pair = arrayOf<Any?>(r, null)
    pair[1] = r
    return r
}

fun <!VIPER_TEXT!>writesNewInLoop<!>(k: Int) {
    postconditions<Unit> { changes() }
    val c = Counter(0)
    keep(c)
    var i = 0
    while (i < k) {
        loopInvariants { i >= 0 }
        c.n = i
        verify(c.n == i)
        i = i + 1
    }
}

fun <!VIPER_TEXT!>constructs<!>(c: Counter) {
    postconditions<Unit> { changes() }
    Reads(c)
}

fun <!VIPER_TEXT!>constructsWriting<!>(c: Counter) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Writes(c)<!>
}

fun <!VIPER_TEXT!>constructsCalling<!>(c: Counter) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Calls(c)<!>
}

fun <!VIPER_TEXT!>constructsDerived<!>(c: Counter) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Derived(c)<!>
}

fun <!VIPER_TEXT!>reset<!>(c: @Borrowed Counter) {
    postconditions<Unit> { changes(c); c.n == 0 }
    c.n = 0
}

fun <!VIPER_TEXT!>share<!>(c: @Unique Counter): Counter {
    postconditions<Counter> { r -> changes(); r === c }
    return c
}

fun <!VIPER_TEXT!>shareChild<!>(p: @Unique @Borrowed Parent): Counter {
    postconditions<Counter> { changes() }
    val old = p.child
    p.child = Counter(9)
    return old
}

fun <!VIPER_TEXT!>lendsOwned<!>(c: @Unique @Borrowed Counter) {
    postconditions<Unit> { changes() }
    reset(c)
}

fun <!VIPER_TEXT!>givesOwned<!>(c: @Unique Counter, other: Counter) {
    preconditions { other.n == 1 }
    share(c)
    verify(other.n == 1)
}

fun <!VIPER_TEXT!>givesAfterLoan<!>(c: @Unique Counter) {
    reset(c)
    c.n = 5
    val r = share(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r.n == 0<!>)
}

fun <!VIPER_TEXT!>sum<!>(a: @Borrowed IntArray): Int {
    preconditions { a.size == 1 }
    postconditions<Int> { r -> changes(); r == a[0] }
    return a[0]
}

fun <!VIPER_TEXT!>lendsArray<!>(a: @Unique @Borrowed IntArray) {
    preconditions { a.size == 1 && a[0] == 4 }
    sum(a)
    verify(a[0] == 4)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>resetInline<!>(c: @Borrowed Counter) {
    c.n = 0
}

fun <!VIPER_TEXT!>lendsInline<!>(c: @Unique @Borrowed Counter) {
    postconditions<Unit> { changes() }
    resetInline(c)
}

class AppliesFunction(f: (Int) -> Int) { val a = IntArray(3, <!UNSUPPORTED_FEATURE!>f<!>) }
class ComparesUnknown(a: Any) { val same = <!UNSUPPORTED_FEATURE!>a == 1<!> }
<!VIPER_TEXT!>class Allocates<!>(n: Int) {
    init { require(n >= 0) }
    val cells = arrayOfNulls<Any?>(n)
    val counter = Counter(n)
}

fun <!VIPER_TEXT!>constructsApplying<!>(f: (Int) -> Int) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>AppliesFunction(f)<!>
}

fun <!VIPER_TEXT!>constructsComparing<!>(a: Any) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ComparesUnknown(a)<!>
}

fun <!VIPER_TEXT!>constructsAllocating<!>(): Allocates {
    postconditions<Allocates> { changes() }
    return Allocates(3)
}

<!VIPER_TEXT!>class Outer<!>(var n: Int) {
    inner <!VIPER_TEXT!>class Inner<!> {
        init { this@Outer.n = 1 }
    }

    fun <!VIPER_TEXT!>constructsInner<!>() {
        postconditions<Unit> { changes() }
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Inner()<!>
    }
}

<!VIPER_TEXT!>class OtherInstance<!>(var n: Int, other: OtherInstance?) {
    @Pure fun <!VIPER_TEXT!>written<!>(x: Int = if (true) { n = 1; 0 } else 0): Int = x
    val copied = if (other != null) other.written() else 0
}

<!VIPER_TEXT!>class OtherReceiver<!>(c: Counter) {
    var n = 0
    init { c.apply { n = 1 } }
}

<!VIPER_TEXT!>class OwnReceiver<!>(start: Int) {
    var n = start
    init { this.n = n + 0; n = 2 }
}

fun <!VIPER_TEXT!>constructsWithOther<!>(o: OtherInstance) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>OtherInstance(1, o)<!>
}

fun <!VIPER_TEXT!>constructsWithLambda<!>(c: Counter) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>OtherReceiver(c)<!>
}

fun <!VIPER_TEXT!>constructsOwn<!>() {
    postconditions<Unit> { changes() }
    OwnReceiver(1)
}

<!VIPER_TEXT!>class Sized<!>(var n: Int, var a: Array<Any?>) {
    init { preconditions { a.size == n } }

    constructor(a: Array<Any?>) : this(a.size, a) {
        preconditions { a.size > 0 }
    }
}

fun <!VIPER_TEXT!>constructsWithPreconditions<!>(a: Array<Any?>) {
    preconditions { a.size == 2 }
    postconditions<Unit> { changes() }
    Sized(2, a)
    Sized(a)
}

fun <!VIPER_TEXT!>shareArray<!>(a: @Unique IntArray): IntArray {
    postconditions<IntArray> { r -> changes(); r === a }
    return a
}

fun <!VIPER_TEXT!>givesArrayAfterLoan<!>(a: @Unique IntArray) {
    preconditions { a.size == 1 && a[0] == 4 }
    sum(a)
    a[0] = 5
    val r = shareArray(a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r[0] == 4<!>)
}

fun <!VIPER_TEXT!>lendsArrayKeepsOthers<!>(a: @Unique @Borrowed IntArray, c: Counter) {
    preconditions { a.size == 1 && c.n == 3 }
    sum(a)
    verify(c.n == 3)
}

fun <!VIPER_TEXT!>resetWith<!>(c: Counter, k: Int) {
    postconditions<Unit> { changes(c) }
    c.n = k
}

fun <!VIPER_TEXT!>reassignsArgument<!>(c: Counter) {
    postconditions<Unit> { changes() }
    var local = c
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>resetWith(local, run { local = Counter(0); 1 })<!>
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>resetWithInline<!>(c: Counter, k: Int) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n = k<!>
}

fun <!VIPER_TEXT!>reassignsInlineArgument<!>(c: Counter) {
    postconditions<Unit> { changes() }
    var local = c
    resetWithInline(local, run { local = Counter(0); 1 })
}

<!VIPER_TEXT!>class Holder<!>(var data: @Unique IntArray)

fun <!VIPER_TEXT!>refill<!>(h: @Unique @Borrowed Holder): Int {
    postconditions<Int> { changes() }
    h.data = IntArray(1)
    return 0
}

fun <!VIPER_TEXT!>needsFour<!>(a: @Borrowed IntArray, k: Int) {
    preconditions { a.size == 1 && a[0] == 4 }
    postconditions<Unit> { changes() }
}

fun <!VIPER_TEXT!>refillsWhilePassing<!>(h: @Unique @Borrowed Holder) {
    preconditions { h.data.size == 1 && h.data[0] == 4 }
    needsFour(h.data, 0)
    h.data[0] = 5
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>needsFour(h.data, refill(h))<!>
}
