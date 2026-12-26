// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!> { var x = 0 }
<!VIPER_TEXT!>object World<!> { val cell = Cell(); var kept: Keeps? = null }

<!VIPER_TEXT!>class Evil<!>(val c: Cell) : Throwable() { override fun <!VIPER_TEXT!>toString<!>(): String { c.x = 1; return "e" } }
open <!VIPER_TEXT!>class Wraps<!>(c: Cell, e: Throwable) : RuntimeException(e)

<!VIPER_TEXT!>class CauseWrites<!>(c: Cell) : Wraps(c.also { it.x = 0 }, Evil(c)) {
    init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.x == 0<!>) }
}
<!VIPER_TEXT!>class CauseWritesSecondary<!> : RuntimeException {
    constructor(c: Cell, m: String, e: Throwable) : super(m.also { c.x = 0 }, e) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.x == 0<!>) }
}
<!VIPER_TEXT!>class Message<!>(c: Cell, m: String) : RuntimeException(m.also { c.x = 0 }) {
    init { verify(c.x == 0) }
    override fun <!VIPER_TEXT!>toString<!>(): String = "m"
}
<!VIPER_TEXT!>class Reseeds<!>(c: Cell, seed: Long) : java.util.Random(seed.also { c.x = 0 }) {
    init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.x == 0<!>) }
    override fun <!VIPER_TEXT!>setSeed<!>(seed: Long) { World.cell.x = 1 }
}

<!VIPER_TEXT!>class Keeps<!> : RuntimeException() {
    var n = 0
    init { n = 0; writeKept(); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 0<!>) }
    override fun <!VIPER_TEXT!>fillInStackTrace<!>(): Throwable { World.kept = this; return this }
}
fun <!VIPER_TEXT!>writeKept<!>() { val k = World.kept; if (k != null) k.n = 7 }
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>owned<!>() { val k: @Unique Keeps = <!SHARED_CONSTRUCTION_MISMATCH!>Keeps()<!> }

<!VIPER_TEXT!>class KeepsEarly<!> : RuntimeException() {
    var n = 0
    val seen: Int
    init { writeKept(); seen = n; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>seen == 0<!>) }
    override fun <!VIPER_TEXT!>fillInStackTrace<!>(): Throwable = this
}
<!VIPER_TEXT!>class Owns<!> : RuntimeException() {
    val c: @Unique Cell = Cell()
    init { c.x = 0; writeKept(); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.x == 0<!>) }
    override fun <!VIPER_TEXT!>fillInStackTrace<!>(): Throwable = this
}
<!VIPER_TEXT!>class QuietVar<!> : RuntimeException() { var n = 0; init { n = 2; writeKept(); verify(n == 2) } }

<!VIPER_TEXT!>class Quiet<!> : RuntimeException()
<!VIPER_TEXT!>class Traces<!> : RuntimeException() { override fun <!VIPER_TEXT!>fillInStackTrace<!>(): Throwable { World.cell.x = 1; return this } }
fun <!VIPER_TEXT!>callerOfQuiet<!>(c: Cell) { c.x = 0; Quiet(); verify(c.x == 0) }
fun <!VIPER_TEXT!>callerOfTraces<!>(c: Cell) { c.x = 0; Traces(); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.x == 0<!>) }
