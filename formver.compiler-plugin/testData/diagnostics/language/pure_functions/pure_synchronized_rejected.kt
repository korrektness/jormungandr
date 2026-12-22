// DIAGNOSTIC_KINDS

import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.NeverVerify
import org.jetbrains.kotlin.formver.plugin.Pure
import org.jetbrains.kotlin.formver.plugin.Unique

<!PURITY_VIOLATION!>@Synchronized
@Pure
fun <!VIPER_TEXT!>lockedOne<!>(): Int = 1<!>

<!PURITY_VIOLATION!>@NeverVerify
@Synchronized
@Pure
fun <!VIPER_TEXT!>unverifiedLocked<!>(): Int = 1<!>

<!VIPER_TEXT!>class Members<!>(val k: Int) {
    <!PURITY_VIOLATION!>@Pure
    val lockedProperty: Int
        @Synchronized <!VIPER_TEXT!>get<!>() = k<!>
}

<!VIPER_TEXT!>class Cell<!>(@Volatile var v: Int, @get:Synchronized val w: Int, val plain: Int)

data <!VIPER_TEXT!>class LockedPair<!>(@get:Synchronized val first: Int)

<!PURITY_VIOLATION!>@Pure
fun <!VERIFICATION_SKIPPED!>readsVolatile<!>(c: @Unique @Borrowed Cell): Int = c.v<!>

<!PURITY_VIOLATION!>@Pure
fun <!VERIFICATION_SKIPPED!>readsLocked<!>(c: Cell): Int = c.w<!>

<!PURITY_VIOLATION!>@Pure
fun <!VERIFICATION_SKIPPED!>readsLockedComponent<!>(pair: LockedPair): Int = pair.component1()<!>

<!PURITY_VIOLATION!>@Pure
fun <!VERIFICATION_SKIPPED!>comparesLocked<!>(a: LockedPair, b: LockedPair): Boolean = a == b<!>

@Pure
fun <!VIPER_TEXT!>readsPlain<!>(c: Cell): Int = c.plain
