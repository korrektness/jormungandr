// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

@Pure @NeverVerify fun <!VIPER_TEXT!>trusted<!>(c: Cell): Int = 1

interface Sized { @Pure fun <!VIPER_TEXT!>size<!>(): Int }

<!VIPER_TEXT!>class SharedSize<!>(val cell: Cell) : Sized {
    <!UNSUPPORTED_FEATURE!>@Pure override fun <!VERIFICATION_SKIPPED!>size<!>(): Int = trusted(cell)<!>
}

<!VIPER_TEXT!>class SharedLaw<!>(val cell: Cell) {
    @Law @Pure fun positive(): Boolean = <!INVALID_LAW!>helper(cell)<!>
    @Pure @NeverVerify private fun <!VIPER_TEXT!>helper<!>(c: Cell): Boolean = true
}

<!VIPER_TEXT!>class GenericLaw<!><T>(val item: T) {
    @Law @Pure fun marked(): Boolean = <!INVALID_LAW!>marks(item)<!>
}

@Pure @NeverVerify fun <T> <!VIPER_TEXT!>marks<!>(value: T): Boolean = true

<!UNSUPPORTED_FEATURE!>fun <!VERIFICATION_SKIPPED!>measured<!>(c: Cell, i: Int): Int {
    preconditions { decreases(trusted(c)) }
    return if (i <= 0) 0 else measured(c, i - 1)
}<!>
