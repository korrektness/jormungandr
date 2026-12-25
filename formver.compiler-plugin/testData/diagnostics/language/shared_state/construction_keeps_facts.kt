// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)
<!VIPER_TEXT!>class Holder<!>(val cell: @Unique Cell) { var size = 0 }
<!VIPER_TEXT!>class Link<!>(val target: Cell, var next: Link?)
<!VIPER_TEXT!>class Registry<!>(var last: Any?)

fun <!VIPER_TEXT!>keepsWithUnique<!>(c: Cell) {
    val before = c.n
    val fresh: @Unique Cell = Cell(before)
    verify(c.n == before)
    verify(fresh.n == before)
}

fun <!VIPER_TEXT!>keepsWithShared<!>(c: Cell, l: Link) {
    preconditions { l.next == null }
    val before = c.n
    val fresh = Link(c, l)
    verify(c.n == before)
    verify(l.next == null)
}

fun <!VIPER_TEXT!>keepsElements<!>(a: Array<Any?>) {
    preconditions { a.size == 1 && a[0] == null }
    Cell(1)
    verify(a[0] == null)
}

fun <!VIPER_TEXT!>keepsInLoop<!>(c: Cell, k: Int) {
    preconditions { c.n == 7 }
    var last: Link? = null
    var i = 0
    while (i < k) {
        loopInvariants { c.n == 7 }
        last = Link(c, last)
        i = i + 1
    }
    verify(c.n == 7)
}

<!VIPER_TEXT!>class Writes<!>(c: Cell) { init { c.n = 1 } }
open <!VIPER_TEXT!>class Base<!>(c: Cell) { init { c.n = 1 } }
<!VIPER_TEXT!>class Derived<!>(c: Cell) : Base(c)
<!VIPER_TEXT!>class Leaks<!>(r: Registry) { var n = 1; init { r.last = this } }
fun <!VIPER_TEXT!>unknown<!>() {}
<!VIPER_TEXT!>class Calls<!> { init { unknown() } }

fun <!VIPER_TEXT!>writes<!>(c: Cell) {
    preconditions { c.n == 0 }
    Writes(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 0<!>)
}

fun <!VIPER_TEXT!>writesInSuperclass<!>(c: Cell) {
    preconditions { c.n == 0 }
    Derived(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 0<!>)
}

fun <!VIPER_TEXT!>leaks<!>(r: Registry) {
    preconditions { r.last == null }
    Leaks(r)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r.last == null<!>)
}

fun <!VIPER_TEXT!>calls<!>(c: Cell) {
    preconditions { c.n == 0 }
    Calls()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 0<!>)
}

fun <!VIPER_TEXT!>reset<!>(c: @Borrowed Cell) {
    postconditions<Unit> { c.n == 0 }
    c.n = 0
}

fun <!VIPER_TEXT!>givesAfterLoan<!>(c: @Unique Cell) {
    reset(c)
    c.n = 5
    val h = Holder(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.cell.n == 0<!>)
}

<!VIPER_TEXT!>class Watches<!>(val c: Cell) {
    @Law @Pure fun positive(): Boolean = <!INVALID_LAW!>c.n<!> > 0
}

fun <!VIPER_TEXT!>watches<!>(c: Cell) {
    preconditions { c.n == 0 }
    Watches(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

open <!VIPER_TEXT!>class Named<!>(var id: Int)
<!VIPER_TEXT!>class Entry<!>(id: Int, var link: Cell?) : Named(id) { var hits = 0 }

fun <!VIPER_TEXT!>sharesLocal<!>(c: Cell) {
    preconditions { c.n == 5 }
    val m: Cell = Cell(3)
    verify(m.n == 3)
    verify(c.n == 5)
    m.n = 4
    verify(m.n == 4)
    verify(c.n == 5)
}

fun <!VIPER_TEXT!>sharesInherited<!>(c: Cell) {
    val e: Entry = Entry(7, c)
    verify(e.id == 7)
    verify(e.link === c)
}

fun <!VIPER_TEXT!>sharesInProperty<!>(l: Link) {
    l.next = Link(l.target, null)
    verify(l.next!!.next == null)
}

fun <!VIPER_TEXT!>sharesInArray<!>(a: Array<Any?>) {
    preconditions { a.size == 1 }
    a[0] = Cell(3)
    val c = a[0] as Cell
    verify(c.n == 3)
}

fun <!VIPER_TEXT!>returnsNew<!>(c: Cell): Cell {
    preconditions { c.n == 5 }
    postconditions<Cell> { r -> r.n == 3 && c.n == 5 }
    return Cell(3)
}

fun <!VIPER_TEXT!>needsThree<!>(c: Cell) { preconditions { c.n == 3 } }

fun <!VIPER_TEXT!>passesNew<!>() {
    needsThree(Cell(3))
}

fun <!VIPER_TEXT!>sharesWrongValue<!>() {
    val m: Cell = Cell(3)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>m.n == 4<!>)
}

fun <!VIPER_TEXT!>returnsWrongValue<!>(): Cell {
    postconditions<Cell> { r -> r.n == 4 }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return Cell(3)<!>
}

fun <!VIPER_TEXT!>passesWrongValue<!>() {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>needsThree(Cell(4))<!>
}

fun <!VIPER_TEXT!>writesAlias<!>() {
    val m: Cell = Cell(3)
    val alias = m
    alias.n = 4
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>m.n == 3<!>)
}

fun <!VIPER_TEXT!>sharesAfterWrite<!>() {
    val m: @Unique Cell = Cell(3)
    m.n = 4
    val s: Cell = m
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>s.n == 3<!>)
}

fun <!VIPER_TEXT!>sharesLeaked<!>(r: Registry) {
    val m: Leaks = Leaks(r)
    unknown()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>m.n == 1<!>)
}

fun <!VIPER_TEXT!>linksToItself<!>(l: Link) {
    l.next = Link(l.target, l)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>l.next!!.next !== l<!>)
}

fun <!VIPER_TEXT!>linksExisting<!>(l: Link, other: Link) {
    preconditions { other.next == null }
    l.next = other
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>l.next!!.next == null<!>)
}

<!VIPER_TEXT!>class Range<!>(var low: Int, var high: Int) {
    init { require(low <= high) }
    @Law @Pure fun ordered(): Boolean = low <= high
}

fun <!VIPER_TEXT!>returnsLawful<!>(): Range {
    postconditions<Range> { r -> r.low == 1 && r.high == 2 }
    return Range(1, 2)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>breaksLaw<!>() {
    val r: Range = Range(1, 2)
    verify(r.low == 1)
    r.low = 3
}<!>

@Pure @NeverVerify fun <!VIPER_TEXT!>weight<!>(c: Cell): Int = c.n * 2
@Pure @NeverVerify fun <!VIPER_TEXT!>contentLength<!>(b: StringBuilder): Int = b.length
<!VIPER_TEXT!>class Appends<!>(b: StringBuilder) { init { b.append("x") } }

fun <!VIPER_TEXT!>keepsUnseenReads<!>(c: Cell, b: StringBuilder) {
    val before = weight(c)
    val length = contentLength(b)
    Link(c, null)
    verify(weight(c) == before, contentLength(b) == length)
}

fun <!VIPER_TEXT!>appendsUnseen<!>(b: StringBuilder) {
    val before = contentLength(b)
    Appends(b)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>contentLength(b) == before<!>)
}

fun <!VIPER_TEXT!>writesInArgument<!>(c: Cell) {
    val before = weight(c)
    Cell(run { c.n = 5; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>weight(c) == before<!>)
}

<!VIPER_TEXT!>enum class Color<!>(val id: Int) { RED(0), GREEN(1) }
<!VIPER_TEXT!>class StoresEntry<!>(val cell: Cell) { var color = Color.RED }

fun <!VIPER_TEXT!>keepsWithEntry<!>(c: Cell) {
    preconditions { c.n == 5 }
    StoresEntry(c)
    verify(c.n == 5)
}

val Color.computed: Int
    <!VIPER_TEXT!>get<!>() {
        unknown()
        return id
    }
<!VIPER_TEXT!>class ReadsThroughEntry<!> { val id = Color.GREEN.computed }

fun <!VIPER_TEXT!>readsThroughEntry<!>(c: Cell) {
    preconditions { c.n == 5 }
    ReadsThroughEntry()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}

<!VIPER_TEXT!>class Defaulted<!>(val cell: Cell, val size: Int = 0)
<!VIPER_TEXT!>class OmitsArgument<!>(val cell: Cell) { val inner = Defaulted(cell) }
<!VIPER_TEXT!>class WritesInDefault<!>(val cell: Cell, val size: Int = if (true) { cell.n = 1; 0 } else 0)
<!VIPER_TEXT!>class OmitsWriting<!>(val cell: Cell) { val inner = WritesInDefault(cell) }

fun <!VIPER_TEXT!>keepsWithDefault<!>(c: Cell) {
    preconditions { c.n == 5 }
    OmitsArgument(c)
    verify(c.n == 5)
}

fun <!VIPER_TEXT!>writesInDefault<!>(c: Cell) {
    preconditions { c.n == 5 }
    OmitsWriting(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 5<!>)
}
