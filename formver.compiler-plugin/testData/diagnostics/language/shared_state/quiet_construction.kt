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

fun <!VIPER_TEXT!>createsPlain<!>(c: Cell) {
    preconditions { c.n == 0; frozen(c) }
    PlainToken(c, 2)
    verify(c.n == 0)
}
