// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Holder<!>(var x: Int)
interface Part
interface Other
<!VIPER_TEXT!>class PartImpl<!> : Part
<!VIPER_TEXT!>class OtherImpl<!> : Other

fun <!VIPER_TEXT!>write<!>(h: Holder): Part { h.x = 5; return PartImpl() }
fun <!VIPER_TEXT!>positive<!>(n: Int): Part { preconditions { n > 0 }; return PartImpl() }
fun <!VIPER_TEXT!>large<!>(n: Int): Other { preconditions { n > 1 }; return OtherImpl() }

open <!VIPER_TEXT!>class Resets<!>(h: Holder) { init { h.x = 0 } }

<!VIPER_TEXT!>class RunsAfterSuperclass<!>(h: Holder) : Resets(h), Part by write(h) {
    init { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.x == 0<!>) }
}

<!VIPER_TEXT!>class Writes<!>(h: Holder) : Part by write(h)
<!VIPER_TEXT!>class Keeps<!>(p: Part) : Part by p

fun <!VIPER_TEXT!>writingDelegate<!>() {
    val h = Holder(0)
    h.x = 0
    Writes(h)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.x == 0<!>)
}

fun <!VIPER_TEXT!>quietDelegate<!>(p: Part) {
    val h = Holder(0)
    h.x = 0
    Keeps(p)
    verify(h.x == 0)
}

<!VIPER_TEXT!>class Unmet<!>(n: Int) : Part by <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(n)<!>
<!VIPER_TEXT!>class Met<!>(n: Int) : Part by positive(n) {
    init { preconditions { n > 0 } }
}
<!VIPER_TEXT!>class SecondUnmet<!>(n: Int) : Part by positive(n), Other by <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>large(n)<!> {
    init { preconditions { n > 0 } }
}
<!VIPER_TEXT!>object Singleton<!> : Part by <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(-1)<!>

<!VIPER_TEXT!>enum class Level<!>(n: Int) : Part by <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positive(n)<!> { ABOVE(1), BELOW(-1) }

<!VIPER_TEXT!>class Cell<!> : Part { var n: Int = 0 }
<!VIPER_TEXT!>object Sink<!> { var kept: Cell? = null }
fun <!VIPER_TEXT!>consume<!>(c: @Unique Cell): Part { Sink.kept = c; return PartImpl() }
fun <!VIPER_TEXT!>mutate<!>() { val k = Sink.kept; if (k != null) k.n = 7 }

<!VIPER_TEXT!>class ReadsMoved<!><!VERIFICATION_SKIPPED!>(c: @Unique Cell)<!> : Part by consume(c) {
    init { <!INVALID_MOVED_ACCESS!>c<!>.n = 0; mutate(); verify(c.n == 0) }
}
<!VIPER_TEXT!>class MovesTwice<!><!VERIFICATION_SKIPPED!>(c: @Unique Cell)<!> : Part by consume(c) {
    init { <!UNSUPPORTED_OWNERSHIP!>consume(<!INVALID_MOVED_ACCESS!>c<!>)<!> }
}
