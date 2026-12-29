// DIAGNOSTIC_KINDS
// VACUOUS: ThrowingBase.h h EXIT
// VACUOUS: ConditionalBase.h h EXIT
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

interface Positive {
    fun <!VIPER_TEXT!>f<!>(): Int {
        postconditions<Int> { r -> r > 0 }
        return 1
    }
}
interface AboveOne {
    fun <!VIPER_TEXT!>f<!>(): Int {
        postconditions<Int> { r -> r > 1 }
        return 2
    }
}
interface Plain { fun <!VIPER_TEXT!>f<!>(): Int }
<!VIPER_TEXT!>class Negative<!> : Plain { override fun <!VIPER_TEXT!>f<!>(): Int = -1 }

<!DELEGATED_MEMBER_HIDES_SUPERTYPE_OVERRIDE, OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ForwardsPlain<!>(p: Plain) : Positive, Plain by p
<!DELEGATED_MEMBER_HIDES_SUPERTYPE_OVERRIDE, VIPER_TEXT!>class ForwardsAboveOne<!>(p: AboveOne) : Positive, AboveOne by p
<!VIPER_TEXT!>class ForwardsPositive<!>(p: Positive) : Positive by p

abstract <!VIPER_TEXT!>class PositiveBase<!> {
    open fun <!VIPER_TEXT!>f<!>(): Int {
        postconditions<Int> { r -> r > 0 }
        return 1
    }
}
<!DELEGATED_MEMBER_HIDES_SUPERTYPE_OVERRIDE, OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ReplacesSuperclassMember<!>(p: Plain) : PositiveBase(), Plain by p

abstract <!DELEGATED_MEMBER_HIDES_SUPERTYPE_OVERRIDE, OVERRIDE_NOT_REFINING, VIPER_TEXT!>class AbstractForwarder<!>(p: Plain) : Positive, Plain by p
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class InheritsForwarder<!>(p: Plain) : AbstractForwarder(p)
fun <!VERIFICATION_SKIPPED!>literalForwarder<!>(p: Plain): Positive = <!UNSUPPORTED_FEATURE!>object : AbstractForwarder(p)<!> {}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>enum class EnumForwarder<!> : Positive, Plain by Negative() { ENTRY }

interface GenericPositive<T> {
    fun <!VIPER_TEXT!>m<!>(x: T): Int
    @SpecOf("m") fun mSpec(x: T) { postconditions<Int> { r -> r > 0 } }
}
interface IntPlain { fun <!VIPER_TEXT!>m<!>(x: Int): Int }
interface IntAbove {
    fun <!VIPER_TEXT!>m<!>(x: Int): Int
    @SpecOf("m") fun mSpec(x: Int) { postconditions<Int> { r -> r > x && r > 0 } }
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ForwardsIntPlain<!>(p: IntPlain) : GenericPositive<Int>, IntPlain by p
<!DELEGATED_MEMBER_HIDES_SUPERTYPE_OVERRIDE, VIPER_TEXT!>class ForwardsIntAbove<!>(p: IntAbove) : GenericPositive<Int>, IntAbove by p
<!VIPER_TEXT!>class ForwardsGeneric<!><T>(p: GenericPositive<T>) : GenericPositive<T> by p

interface NeedsTen {
    fun <!VIPER_TEXT!>g<!>(x: Int): Int
    @SpecOf("g") fun gSpec(x: Int) { preconditions { x > 10 } }
}
interface NeedsPositive {
    fun <!VIPER_TEXT!>g<!>(x: Int): Int
    @SpecOf("g") fun gSpec(x: Int) { preconditions { x > 0 } }
}
interface NeedsNothing { fun <!VIPER_TEXT!>g<!>(x: Int): Int }
<!DELEGATED_MEMBER_HIDES_SUPERTYPE_OVERRIDE, OVERRIDE_NOT_REFINING, VIPER_TEXT!>class StrongerPrecondition<!>(p: NeedsTen) : NeedsPositive, NeedsTen by p
<!DELEGATED_MEMBER_HIDES_SUPERTYPE_OVERRIDE, VIPER_TEXT!>class WeakerPrecondition<!>(p: NeedsPositive) : NeedsTen, NeedsPositive by p
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class UnexpectedPrecondition<!>(p: NeedsTen) : NeedsNothing, NeedsTen by p
open <!VIPER_TEXT!>class NeedsTenBase<!> {
    fun <!VIPER_TEXT!>g<!>(x: Int): Int {
        preconditions { x > 10 }
        return x
    }
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class InheritsUnexpectedPrecondition<!> : NeedsTenBase(), NeedsNothing

interface Quiet {
    fun <!VIPER_TEXT!>h<!>()
    @SpecOf("h") fun hSpec() { throwsOnlyIf { false } }
}
interface MayThrow { fun <!VIPER_TEXT!>h<!>() }
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ForwardsThrowing<!>(p: MayThrow) : Quiet, MayThrow by p
<!VIPER_TEXT!>class ForwardsQuiet<!>(p: Quiet) : MayThrow, Quiet by p
open <!VIPER_TEXT!>class ThrowingBase<!> { fun <!VIPER_TEXT!>h<!>() { <!THROWS_CONDITION_NOT_ESTABLISHED!>throw <!THROWS_CONDITION_NOT_ESTABLISHED!>RuntimeException()<!><!> } }
<!VIPER_TEXT!>class InheritsThrowing<!> : ThrowingBase(), Quiet
open <!VIPER_TEXT!>class ConditionalBase<!> {
    fun <!VIPER_TEXT!>h<!>() {
        throwsOnlyIf { true }
        throw RuntimeException()
    }
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class InheritsConditional<!> : ConditionalBase(), Quiet
open <!VIPER_TEXT!>class QuietBase<!> { fun <!VIPER_TEXT!>h<!>() {} }
<!VIPER_TEXT!>class InheritsQuiet<!> : QuietBase(), Quiet

interface Tally {
    @Pure @Unique fun <!VIPER_TEXT!>count<!>(): Int
    @SpecOf("inc") @Unique @Borrowed fun incSpec() {
        preconditions { count() < 2147483647 }
        postconditions<Unit> { count() == old(count()) + 1 }
    }
    @Unique @Borrowed fun <!VIPER_TEXT!>inc<!>()
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class CountsForDelegate<!>(p: Tally) : Tally by p {
    @Pure @Unique override fun <!VIPER_TEXT!>count<!>(): Int = 5
}
interface OwnsReceiver { @Unique @Borrowed fun <!VIPER_TEXT!>touch<!>() }
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ForwardsOwner<!>(p: OwnsReceiver) : OwnsReceiver by p
interface Fluent {
    fun <!VIPER_TEXT!>self<!>(): Fluent
    @SpecOf("self") fun selfSpec() { postconditions<Fluent> { r -> r === this@Fluent } }
}
<!OVERRIDE_NOT_REFINING, VIPER_TEXT!>class ForwardsFluent<!>(p: Fluent) : Fluent by p

interface PlatformResult {
    fun <!VIPER_TEXT!>name<!>() = <!OPAQUE_CALL!>System.getProperty("name")<!>
    val label <!VIPER_TEXT!>get<!>() = <!OPAQUE_CALL!>System.getProperty("label")<!>
}
interface NonNullName { fun <!VIPER_TEXT!>name<!>(): String }
interface NonNullLabel { val label: String }
<!UNSUPPORTED_FEATURE!>class ForwardsPlatformName(p: PlatformResult) : NonNullName, PlatformResult by p<!>
<!UNSUPPORTED_FEATURE!>class ForwardsPlatformLabel(p: PlatformResult) : NonNullLabel, PlatformResult by p<!>
<!VIPER_TEXT!>class ForwardsNonNullLabel<!>(p: NonNullLabel) : NonNullLabel by p
open <!VIPER_TEXT!>class PlatformBase<!> { val label <!VIPER_TEXT!>get<!>() = <!OPAQUE_CALL!>System.getProperty("label")<!> }
<!UNSUPPORTED_FEATURE!>class InheritsPlatformLabel : PlatformBase(), NonNullLabel<!>
