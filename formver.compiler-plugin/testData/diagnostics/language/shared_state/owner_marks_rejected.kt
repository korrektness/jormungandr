// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@OwnerToken <!VIPER_TEXT!>class Ownership<!>

<!VIPER_TEXT!>class Node<!>(var bits: Int, var cells: @Unique Array<Any?>, @OwnerMark var ownedBy: Ownership?)

<!VIPER_TEXT!>class Builder<!>(var root: Node) {
    var ownership: @Unique Ownership = Ownership()
}

fun <!VIPER_TEXT!>plain<!>(items: Array<Any?>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>changeThroughAlias<!>(node: Node) {
    plain(<!INVALID_HELD_ARRAY_USE!>node.cells<!>)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>returnRetiredToken<!>(builder: Builder) {
    val old = builder.ownership
    builder.ownership = Ownership()
    builder.ownership = <!UNIQUENESS_MISMATCH!>old<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>copyToken<!>(from: Builder, to: Builder) {
    to.ownership = <!UNIQUENESS_MISMATCH!>from.ownership<!>
}

fun <!VERIFICATION_SKIPPED!>changeMark<!>(node: Node, owner: Ownership) {
    <!INVALID_OWNER_MARK, UNSUPPORTED_FEATURE!>node.ownedBy = owner<!>
}

fun <!VIPER_TEXT!>own<!>(node: <!INVALID_OWNER_MARK!>@Unique Node<!>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>ownNew<!>(owner: Ownership) {
    own(<!UNIQUENESS_MISMATCH!>Node(0, arrayOfNulls<Any?>(0), owner)<!>)
}

fun <!VERIFICATION_SKIPPED!>referTo<!>(): (Int, Array<Any?>, Ownership?) -> Node = <!INVALID_OWNER_MARK, UNSUPPORTED_FEATURE!>::Node<!>

fun <!VERIFICATION_SKIPPED!>queryAtRuntime<!>(node: Node): Boolean = <!UNSUPPORTED_FEATURE!>frozen(node)<!>

@Pure
fun <!VERIFICATION_SKIPPED!>pureQuery<!>(node: Node): Boolean = <!UNSUPPORTED_FEATURE!>frozen(node)<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED, VIPER_VERIFICATION_ERROR!><!VIPER_TEXT!>class FrozenLaw<!>(var node: Node) {
    init { require(node.bits == 0) }
    @Law @Pure fun isFrozen(): Boolean = <!INVALID_LAW!>frozen(node)<!>
}<!>

<!INVALID_OWNER_MARK!>@OwnerToken interface TokenInterface<!>

<!INVALID_OWNER_MARK!>@OwnerMark val topLevelMark: Ownership? = null<!>

val <!VERIFICATION_SKIPPED!>anonymous<!>: Any = <!UNSUPPORTED_FEATURE!>object<!> {
    <!INVALID_OWNER_MARK!>@OwnerMark val ownedBy: Ownership? = null<!>
}

<!VIPER_TEXT!>class NoToken<!>(<!INVALID_OWNER_MARK!>@OwnerMark val ownedBy: Any?<!>)

<!VIPER_TEXT!>class UniqueMark<!>(<!INVALID_OWNER_MARK!>@OwnerMark val ownedBy: @Unique Ownership<!>)

<!INVALID_OWNER_MARK!><!VIPER_TEXT!>class TwoMarks<!>(@OwnerMark val first: Ownership?, @OwnerMark val second: Ownership?)<!>

<!INVALID_OWNER_MARK!><!VIPER_TEXT!>class TwoSlots<!> {
    var first: @Unique Ownership = Ownership()
    var second: @Unique Ownership = Ownership()
}<!>

<!VIPER_TEXT!>class NullableSlot<!> {
    <!INVALID_OWNER_MARK!>var slot: @Unique Ownership? = null<!>
}

<!VIPER_TEXT!>class VolatileSlot<!> {
    <!INVALID_OWNER_MARK!>@Volatile var slot: @Unique Ownership = Ownership()<!>
}

<!VIPER_TEXT!>class ManualSlot<!> {
    <!INVALID_OWNER_MARK!>@Manual var slot: @Unique Ownership = Ownership()<!>
}

<!VIPER_TEXT!>object ManualGlobal<!> {
    <!INVALID_OWNER_MARK!>@Manual var slot: @Unique Ownership = Ownership()<!>
}

<!VIPER_TEXT!>class ManualNode<!>(@OwnerMark val ownedBy: Ownership?, <!INVALID_OWNER_MARK!>@Manual var bits: Int<!>) {
    @Manual val computed: Int <!VIPER_TEXT!>get<!>() = 0
}

<!INVALID_OWNER_MARK!>open <!VIPER_TEXT!>class OpenNode<!>(@OwnerMark val ownedBy: Ownership?)<!>

<!INVALID_OWNER_MARK!>data <!VIPER_TEXT!>class DataNode<!>(@OwnerMark val ownedBy: Ownership?)<!>

open <!VIPER_TEXT!>class Base<!>(var bits: Int)

<!INVALID_OWNER_MARK!><!VIPER_TEXT!>class DerivedNode<!>(@OwnerMark val ownedBy: Ownership?) : Base(0)<!>

<!INVALID_OWNER_MARK!><!VIPER_TEXT!>class LeakingNode<!><!UNSUPPORTED_OWNERSHIP, VERIFICATION_SKIPPED!>(@OwnerMark val ownedBy: Ownership?)<!> {
    init { register(this) }
}<!>

fun <!VIPER_TEXT!>register<!>(node: Any) {}

sealed <!VERIFICATION_SKIPPED!>class LeakingParent<!> {
    init { expose() }
    fun <!VIPER_TEXT!>expose<!>() { register(this) }
}

<!INVALID_OWNER_MARK!><!VERIFICATION_SKIPPED!>class LeakingBuilder<!> : LeakingParent() {
    var ownership: @Unique Ownership = Ownership()
}<!>

interface Counted {
    var count: Int
}

<!VERIFICATION_SKIPPED!>class StoredOddly<!>(@OwnerMark val ownedBy: Ownership?, <!INVALID_OWNER_MARK!>override var count: Int<!>, <!INVALID_OWNER_MARK!>var array: @Unique IntArray?<!>) : Counted {
    <!INVALID_OWNER_MARK!>lateinit var late: String<!>
    <!INVALID_OWNER_MARK!>var checked: Int = 0
        <!VIPER_TEXT!>set<!>(value) { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>field = value<!> }<!>
    val computed: Int <!VIPER_TEXT!>get<!>() = checked
}

<!VIPER_TEXT!>class OwningMember<!>(@OwnerMark val ownedBy: Ownership?) {
    <!INVALID_OWNER_MARK!>@Unique fun <!VIPER_TEXT!>own<!>() {}<!>
}

<!VIPER_TEXT!>class GenericBuilder<!><E>(var size: Int) {
    var ownership: @Unique Ownership = Ownership()
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>copyGenericToken<!>(builder: GenericBuilder<Int>, other: GenericBuilder<Int>) {
    builder.ownership = <!UNIQUENESS_MISMATCH!>other.ownership<!>
}
