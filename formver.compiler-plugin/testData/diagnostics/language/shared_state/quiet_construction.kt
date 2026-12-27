// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int) {
    @OwnerToken inner <!VIPER_TEXT!>class InnerToken<!> {
        init { this@Cell.n = 1 }
    }

    fun <!VIPER_TEXT!>createsInner<!>() {
        preconditions { n == 0; frozen(this@Cell) }
        InnerToken()
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 0<!>)
    }
}

@Pure fun <!VIPER_TEXT!>writing<!>(c: Cell, x: Int = if (true) { c.n = 1; 0 } else 0): Int = x

@OwnerToken <!VIPER_TEXT!>class OmittingToken<!>(c: Cell) {
    var v = 0
    init { v = writing(c) }
}

@OwnerToken <!VIPER_TEXT!>class PlainToken<!>(val cell: Cell, val size: Int) { val large = size > 3 }

fun <!VIPER_TEXT!>createsOmitting<!>(c: Cell) {
    preconditions { c.n == 0; frozen(c) }
    OmittingToken(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 0<!>)
}

interface Query {
    @Pure fun <!VIPER_TEXT!>ask<!>(c: Cell, vararg xs: Int = if (true) { c.n = 1; intArrayOf(1) } else intArrayOf()): Int
}

<!VIPER_TEXT!>class Reader<!> : Query {
    @Pure override fun <!VIPER_TEXT!>ask<!>(c: Cell, vararg xs: Int): Int = 0
}

@OwnerToken <!VIPER_TEXT!>class VarargToken<!>(c: Cell, reader: Reader) {
    var value = 0
    init { value = reader.ask(c) }
}

fun <!VIPER_TEXT!>createsWithInheritedDefault<!>(c: Cell, reader: Reader) {
    preconditions { c.n == 0; frozen(c) }
    VarargToken(c, reader)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 0<!>)
}

fun <!VIPER_TEXT!>createsPlain<!>(c: Cell) {
    preconditions { c.n == 0; frozen(c) }
    PlainToken(c, 2)
    verify(c.n == 0)
}

@Pure @NeverVerify fun <!VIPER_TEXT!>weight<!>(c: Cell): Int = c.n * 2

@OwnerToken <!VIPER_TEXT!>class WeighingToken<!>(val cell: Cell) {
    init { preconditions { frozen(cell) } }
    var heavy = false
    val weight = weight(cell)
}

fun <!VIPER_TEXT!>createsWeighing<!>(c: Cell) {
    preconditions { frozen(c) }
    val before = weight(c)
    WeighingToken(c)
    verify(weight(c) == before)
}
