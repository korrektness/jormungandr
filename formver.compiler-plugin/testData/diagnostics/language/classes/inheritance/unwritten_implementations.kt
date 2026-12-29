// DIAGNOSTIC_KINDS
// WITH_STDLIB
import org.jetbrains.kotlin.formver.plugin.*

interface PositiveComponent {
    @SpecOf("component1") fun componentSpec() { postconditions<Int> { r -> r > 0 } }
    operator fun <!VIPER_TEXT!>component1<!>(): Int
}
data <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class Component<!>(val x: Int) : PositiveComponent

interface PositiveHash {
    @SpecOf("hashCode") fun hashSpec() { postconditions<Int> { r -> r > 0 } }
    override fun <!VIPER_TEXT!>hashCode<!>(): Int
}
data <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class DataHash<!>(val x: Int) : PositiveHash
@JvmInline value <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ValueHash<!>(val x: Int) : PositiveHash

interface AnyHash {
    @SpecOf("hashCode") fun hashSpec() { postconditions<Int> { r -> r >= -2147483648 } }
    override fun <!VIPER_TEXT!>hashCode<!>(): Int
}
data <!VIPER_TEXT!>class DataAnyHash<!>(val x: Int) : AnyHash

open <!VIPER_TEXT!>class OpenHash<!> {
    override fun <!VIPER_TEXT!>hashCode<!>(): Int { postconditions<Int> { r -> r > 0 }; return 1 }
}
data <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ReplacedHash<!>(val x: Int) : OpenHash()

open <!VIPER_TEXT!>class FinalHash<!> {
    final override fun <!VIPER_TEXT!>hashCode<!>(): Int { postconditions<Int> { r -> r > 0 }; return 1 }
}
data <!VIPER_TEXT!>class KeptHash<!>(val x: Int) : FinalHash()

interface AlwaysEmpty {
    @SpecOf("isEmpty") fun emptySpec() { postconditions<Boolean> { r -> r } }
    fun <!VIPER_TEXT!>isEmpty<!>(): Boolean
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ListAsEmpty<!> : ArrayList<Int>(), AlwaysEmpty

interface Emptiness {
    @SpecOf("isEmpty") fun emptySpec() { postconditions<Boolean> { r -> r || !r } }
    fun <!VIPER_TEXT!>isEmpty<!>(): Boolean
}
<!VIPER_TEXT!>class ListWithEmptiness<!> : ArrayList<Int>(), Emptiness

interface PositiveValue {
    @SpecOf("value") fun valueSpec() { postconditions<Int> { r -> r > 0 } }
    @Pure fun <!VIPER_TEXT!>value<!>(): Int
}
open <!VIPER_TEXT!>class NegativeBase<!> { @Pure fun <!VIPER_TEXT!>value<!>(): Int = -1 }
<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class InheritsNegative<!> : NegativeBase(), PositiveValue<!>
open <!VIPER_TEXT!>class PositiveBase<!> { @Pure fun <!VIPER_TEXT!>value<!>(): Int = 1 }
<!VIPER_TEXT!>class InheritsPositive<!> : PositiveBase(), PositiveValue

interface OwnedPositive {
    @SpecOf("value") fun valueSpec() { postconditions<Int> { r -> r > 0 } }
    @Pure @Unique fun <!VIPER_TEXT!>value<!>(): Int
}
open <!VIPER_TEXT!>class FieldBase<!>(var n: Int) { @Pure @Unique fun <!VIPER_TEXT!>value<!>(): Int = n }
<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class InheritsField<!> : FieldBase(1), OwnedPositive<!>

interface AnyInput { @Pure fun <!VIPER_TEXT!>of<!>(n: Int): Int }
open <!VIPER_TEXT!>class PositiveInput<!> {
    @Pure fun <!VIPER_TEXT!>of<!>(n: Int): Int { preconditions { n > 0 }; return n }
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class InheritsPositiveInput<!> : PositiveInput(), AnyInput
