// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!> { var n: Int = 0 }
interface Lends { fun <!VIPER_TEXT!>use<!>(c: @Unique @Borrowed Cell) }
interface Keeps { fun <!VIPER_TEXT!>use<!>(c: Cell) }
<!OVERRIDE_UNIQUENESS_MISMATCH!><!VIPER_TEXT!>class ForwardsKeeping<!>(p: Keeps) : Lends, Keeps by p<!>
<!VIPER_TEXT!>class ForwardsLending<!>(p: Lends) : Lends by p
open <!VIPER_TEXT!>class KeepingBase<!> {
    var kept: Cell? = null
    fun <!VIPER_TEXT!>use<!>(c: Cell) { kept = c }
}
<!OVERRIDE_UNIQUENESS_MISMATCH!><!VIPER_TEXT!>class InheritsKeeping<!> : KeepingBase(), Lends<!>

interface MakesFresh { fun <!VIPER_TEXT!>make<!>(): @Unique Cell }
interface MakesShared { fun <!VIPER_TEXT!>make<!>(): Cell }
<!OVERRIDE_UNIQUENESS_MISMATCH!><!VIPER_TEXT!>class ForwardsShared<!>(p: MakesShared) : MakesFresh, MakesShared by p<!>

interface OwnedCell { val cell: @Unique Cell }
interface SharedCell { val cell: Cell }
<!OVERRIDE_UNIQUENESS_MISMATCH!><!VIPER_TEXT!>class ForwardsSharedCell<!>(p: SharedCell) : OwnedCell, SharedCell by p<!>

interface OwnsThis { @Unique @Borrowed fun <!VIPER_TEXT!>touch<!>() }
interface SharesThis { fun <!VIPER_TEXT!>touch<!>() }
<!OVERRIDE_UNIQUENESS_MISMATCH!><!VIPER_TEXT!>class ForwardsSharedReceiver<!>(p: SharesThis) : OwnsThis, SharesThis by p<!>

<!VIPER_TEXT!>enum class WithInterface<!> : SharedCell {
    ENTRY;
    override val cell: Cell <!VIPER_TEXT!>get<!>() = Cell()
}

interface RedeclaresHashCode { override fun <!VIPER_TEXT!>hashCode<!>(): Int }
<!VIPER_TEXT!>enum class InheritsHashCode<!> : RedeclaresHashCode { ENTRY }
interface HasName { val name: String }
<!VIPER_TEXT!>enum class InheritsName<!> : HasName { ENTRY }

interface OwnedComponent { operator fun <!VIPER_TEXT!>component1<!>(): @Unique Cell }
<!OVERRIDE_UNIQUENESS_MISMATCH!>data <!VIPER_TEXT!>class GeneratedComponent<!>(val cell: Cell) : OwnedComponent<!>
