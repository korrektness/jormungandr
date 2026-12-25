// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!> { var n = 4 }

<!VIPER_TEXT!>class Holder<!>(var cell: @Unique Cell)

<!VIPER_TEXT!>class Same<!> {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = true
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

<!VIPER_TEXT!>class Registry<!> {
    var last: Cell? = null
    fun <!VIPER_TEXT!>keep<!>(cell: Cell): Boolean { last = cell; return true }
}

fun <!VIPER_TEXT!>own<!>(cell: @Unique Cell, flag: Boolean): @Unique Cell = cell

fun <!VIPER_TEXT!>ownHolder<!>(holder: @Unique Holder, flag: Boolean): @Unique Holder = holder

fun <!VIPER_TEXT!>ownSame<!>(same: @Unique Same, flag: Boolean) {}

@Pure
fun <!VIPER_TEXT!>read<!>(cell: @Unique @Borrowed Cell, flag: Boolean): Int = cell.n

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>keepInline<!>(registry: Registry, cell: Cell): Boolean { registry.last = cell; return true }

fun Registry.<!VIPER_TEXT!>write<!>() { val cell = last; if (cell != null) cell.n = 5 }

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>call<!>(r: Registry) {
    val a: @Unique Cell = Cell()
    val b: @Unique Cell = <!UNSUPPORTED_OWNERSHIP!>own(a, r.keep(a))<!>
    b.n = 3
    r.write()
    verify(b.n == 3)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditional<!>(r: Registry, c: Boolean) {
    val a: @Unique Cell = Cell()
    val d: @Unique Cell = Cell()
    val b: @Unique Cell = <!UNSUPPORTED_OWNERSHIP!>own(a, r.keep(if (c) a else d))<!>
    b.n = 3
    r.write()
    verify(b.n == 3)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>reassigned<!>(r: Registry) {
    var a: @Unique Cell = Cell()
    val b: @Unique Cell = <!UNSUPPORTED_OWNERSHIP!>own(a, run { r.keep(a); a = Cell(); true })<!>
    b.n = 3
    r.write()
    verify(b.n == 3)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>part<!>(r: Registry, h: @Unique Holder) {
    val b: @Unique Holder = <!UNSUPPORTED_OWNERSHIP!>ownHolder(h, run { r.keep(h.cell); h.cell = Cell(); true })<!>
    verify(r.last !== b.cell)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>local<!>() {
    val a: @Unique Cell = Cell()
    var s: Cell? = null
    val b: @Unique Cell = <!UNSUPPORTED_OWNERSHIP!>own(a, run { s = a; true })<!>
    b.n = 3
    val k = s
    if (k != null) k.n = 5
    verify(b.n == 3)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inlined<!>(r: Registry) {
    val a: @Unique Cell = Cell()
    val b: @Unique Cell = <!UNSUPPORTED_OWNERSHIP!>own(a, keepInline(r, a))<!>
    b.n = 3
    r.write()
    verify(b.n == 3)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>pure<!>(r: Registry) {
    val a: @Unique Cell = Cell()
    a.n = 4
    val x = <!UNSUPPORTED_OWNERSHIP!>read(a, run { r.keep(a); r.write(); true })<!>
    verify(x == 4)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>search<!>(cells: Array<Same>) {
    val a: @Unique Same = Same()
    <!UNSUPPORTED_OWNERSHIP!>ownSame(a, <!OPAQUE_CALL!>cells.contains(a)<!>)<!>
}

fun <!VIPER_TEXT!>unrelated<!>(r: Registry) {
    val a: @Unique Cell = Cell()
    val d: @Unique Cell = Cell()
    val b: @Unique Cell = own(a, r.keep(d))
    b.n = 3
    r.write()
    verify(b.n == 3)
}

fun <!VIPER_TEXT!>sharedBefore<!>(r: Registry) {
    var a: @Unique Cell = Cell()
    r.keep(a)
    a = Cell()
    val b: @Unique Cell = own(a, true)
    b.n = 3
    r.write()
    verify(b.n == 3)
}
