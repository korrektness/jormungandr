// DIAGNOSTIC_KINDS
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalCounterSpecs.kt
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/externalLibrary.kt
import external.library.identity
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int, var next: Cell?)
<!VIPER_TEXT!>class Holder<!>(val cell: Cell)
<!VIPER_TEXT!>class OwnCount<!>(var n: Int) { @Pure @NeverVerify @Unique fun <!VIPER_TEXT!>count<!>(): Int = n }
<!VIPER_TEXT!>class Point<!>(val x: Int, val name: String)
sealed interface Expr
<!VIPER_TEXT!>class Num<!>(val value: Int) : Expr
<!VIPER_TEXT!>class Add<!>(val left: Expr, val right: Expr) : Expr
open <!VIPER_TEXT!>class Slot<!><T>(val value: T)
<!VIPER_TEXT!>class CellSlot<!>(cell: Cell) : Slot<Cell>(cell)
sealed interface Tree<T>
<!VIPER_TEXT!>class Leaf<!><T>(val value: T) : Tree<T>
<!VIPER_TEXT!>class Fork<!><T>(val left: Tree<T>, val right: Tree<T>) : Tree<T>
sealed interface Shape
<!VIPER_TEXT!>class Tagged<!><T>(val tag: T) : Shape
<!VIPER_TEXT!>class Outer<!>(var n: Int) { inner <!VIPER_TEXT!>class Part<!> }
<!VIPER_TEXT!>class Gauge<!>(var n: Int) { @Pure @get:NeverVerify val level: Int <!VIPER_TEXT!>get<!>() = n }
interface Keyed {
    @Pure @Unique fun <!VIPER_TEXT!>key<!>(c: Cell): Int
    @Pure @Unique fun <!VIPER_TEXT!>plain<!>(i: Int): Int
}

@Pure @NeverVerify fun <!VIPER_TEXT!>trusted<!>(c: Cell): Int = c.n
@Pure @NeverConvert fun unconverted(c: Cell): Int = c.n
@Pure fun <!VIPER_TEXT!>successor<!>(c: Cell): Long = trusted(c).toLong() + 1L
@Pure @NeverVerify fun <!VIPER_TEXT!>boxed<!>(h: @Unique @Borrowed Holder): Int = h.cell.n
@Pure @NeverVerify fun <!VIPER_TEXT!>measured<!>(value: Any): Int = value.hashCode()
@Pure @NeverVerify fun <!VIPER_TEXT!>evaluated<!>(p: Point, e: Expr, i: Int): Int = p.x + i

@Pure @NeverVerify fun <!VIPER_TEXT!>slotted<!>(s: CellSlot): Int = s.value.n
@Pure @NeverVerify fun <!VIPER_TEXT!>shaped<!>(s: Shape): Int = s.hashCode()
@Pure @NeverVerify fun <!VIPER_TEXT!>partOf<!>(p: Outer.Part): Int = p.hashCode()
@Pure @NeverVerify fun <!VIPER_TEXT!>leaves<!>(t: Tree<Int>): Int = 1

fun <!VIPER_TEXT!>staleUnverified<!>(c: Cell) {
    val before = trusted(c)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>trusted(c) == before<!>)
}

fun <!VIPER_TEXT!>staleUnconverted<!>(c: Cell) {
    val before = unconverted(c)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>unconverted(c) == before<!>)
}

fun <!VIPER_TEXT!>staleTrackedWrite<!>(c: Cell) {
    val before = trusted(c)
    c.n = 5
    verify(c.n == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>trusted(c) == before<!>)
}

fun <!VIPER_TEXT!>staleThroughCaller<!>(c: Cell) {
    val before = successor(c)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>successor(c) == before<!>)
}

fun <!VIPER_TEXT!>staleGetter<!>(g: Gauge) {
    val before = g.level
    g.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>g.level == before<!>)
}

fun <!VIPER_TEXT!>staleOwned<!>(c: @Unique Cell) {
    val before = trusted(c)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>trusted(c) == before<!>)
}

fun <!VIPER_TEXT!>staleBehindOwned<!>(h: @Unique @Borrowed Holder, c: Cell) {
    val before = boxed(h)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>boxed(h) == before<!>)
}

fun <!VIPER_TEXT!>staleArray<!>(a: IntArray) {
    preconditions { a.size > 0 }
    val before = measured(a)
    a[0] = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>measured(a) == before<!>)
}

fun <!VIPER_TEXT!>staleFill<!>(a: IntArray) {
    val before = measured(a)
    a.fill(5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>measured(a) == before<!>)
}

fun <!VIPER_TEXT!>staleObserver<!>(k: @Unique @Borrowed Keyed, c: Cell) {
    val before = k.key(c)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>k.key(c) == before<!>)
}

fun <!VIPER_TEXT!>staleModel<!>(c: Cell) {
    val before = identity(c)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>identity(c) === before<!>)
}

fun <!VIPER_TEXT!>staleSuperclass<!>(s: CellSlot, c: Cell) {
    val before = slotted(s)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slotted(s) == before<!>)
}

fun <!VIPER_TEXT!>staleSubclassArgument<!>(s: Shape, c: Cell) {
    val before = shaped(s)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shaped(s) == before<!>)
}

fun <!VIPER_TEXT!>staleOuter<!>(p: Outer.Part, o: Outer) {
    val before = partOf(p)
    o.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>partOf(p) == before<!>)
}

fun <!VIPER_TEXT!>staleOperand<!>(c: Cell) {
    val sum = trusted(c).toLong() + run { c.n = 5; 0L }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>sum == trusted(c).toLong()<!>)
}

fun <!VIPER_TEXT!>staleAfterCall<!>(c: Cell, f: () -> Unit) {
    val before = trusted(c)
    f()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>trusted(c) == before<!>)
}

fun <!VIPER_TEXT!>change<!>(c: Cell) {
    postconditions<Unit> { changes(c) }
    c.n = 5
}

fun <!VIPER_TEXT!>staleAfterChange<!>(c: Cell, other: Cell) {
    val before = trusted(c)
    change(other)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>trusted(c) == before<!>)
}

fun <!VIPER_TEXT!>staleAfterLoop<!>(c: Cell, count: Int) {
    val before = trusted(c)
    var i = 0
    while (i < count) {
        c.n = i
        i = i + 1
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>trusted(c) == before<!>)
}

fun <!VIPER_TEXT!>unchangedState<!>(c: Cell): Int {
    postconditions<Int> { it == trusted(c) }
    val before = trusted(c)
    verify(trusted(c) == before, successor(c) == before.toLong() + 1L)
    return before
}

fun <!VIPER_TEXT!>knownFromContract<!>(c: Cell) {
    val value = unchangedState(c)
    verify(value == trusted(c))
    refute(false)
}

fun <!VIPER_TEXT!>immutableArguments<!>(p: Point, e: Expr, t: Tree<Int>, c: Cell) {
    val before = evaluated(p, e, 1)
    val count = leaves(t)
    c.n = 5
    verify(evaluated(p, e, 1) == before, leaves(t) == count)
}

fun <!VIPER_TEXT!>genericValue<!>(i: Int, c: Cell) {
    val before = identity(i)
    c.n = 5
    verify(identity(i) == before)
}

fun <!VIPER_TEXT!>ownedArguments<!>(o: @Unique @Borrowed OwnCount, k: @Unique @Borrowed Keyed, c: Cell) {
    val count = o.count()
    val plain = k.plain(1)
    c.n = 5
    verify(o.count() == count, k.plain(1) == plain)
}

@Pure @NeverVerify fun <!VIPER_TEXT!>positive<!>(c: Cell): Boolean = c.n > 0

@Pure fun <!VIPER_TEXT!>negative<!>(c: Cell): Boolean = !positive(c)

fun interface Check {
    @Unique @Borrowed fun <!VIPER_TEXT!>invoke<!>(): Int
    @GhostObserver @Pure fun <!VIPER_TEXT!>state<!>(): Int = ghostObserver()
}

fun <!VIPER_TEXT!>staleGuardInLambda<!>(c: Cell, flag: Boolean): @Unique Check {
    var n = 0
    return if (flag && !negative(c)) Check {
        exposes(Check::class) { state() == n }
        verify(flag)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(c)<!>)
        n
    } else Check {
        exposes(Check::class) { state() == n }
        n
    }
}

<!VIPER_TEXT!>enum class Tally<!> {
    COUNTED {
        private var count = 0
        @NeverConvert override fun bump() { count = count + 1 }
    };
    abstract fun <!VIPER_TEXT!>bump<!>()
}

@Pure @NeverVerify fun <!VIPER_TEXT!>tallied<!>(t: Tally): Int = t.hashCode()

fun <!VIPER_TEXT!>staleEnumEntry<!>(t: Tally) {
    val before = tallied(t)
    t.bump()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>tallied(t) == before<!>)
}

@Pure @NeverVerify fun <T> <!VIPER_TEXT!>tagged<!>(value: T): Int = 1

fun <!VIPER_TEXT!>nullableTypeArgument<!>(k: Int?, c: Cell) {
    val before = tagged(k)
    c.n = 5
    verify(tagged(k) == before)
}

fun <!VIPER_TEXT!>staleNullableReferenceTypeArgument<!>(k: Cell?, c: Cell) {
    val before = tagged(k)
    c.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>tagged(k) == before<!>)
}
