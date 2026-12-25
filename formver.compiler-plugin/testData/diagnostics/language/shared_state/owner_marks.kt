// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@OwnerToken <!VIPER_TEXT!>class Ownership<!>

<!VIPER_TEXT!>class Node<!>(var bits: Int, var cells: @Unique Array<Any?>, @OwnerMark val ownedBy: Ownership?)

<!VIPER_TEXT!>class Builder<!>(var root: Node) {
    var ownership: @Unique Ownership = Ownership()

    fun <!VIPER_TEXT!>build<!>(): Node {
        postconditions<Node> { result -> frozen(old(ownership)) }
        ownership = Ownership()
        return root
    }

    fun <!VIPER_TEXT!>readsOwnSlotTwice<!>() {
        val first = ownership
        val second = this.ownership
        verify(live(first), first === second)
    }

    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>takesOwnSlot<!>() {
        takeOwnership(<!UNIQUENESS_MISMATCH!>ownership<!>)
    }
}

fun <!VIPER_TEXT!>unknown<!>() {}

fun <!VIPER_TEXT!>takeOwnership<!>(ownership: @Unique Ownership) {}

fun <!VIPER_TEXT!>writeTested<!>(node: Node, owner: Ownership) {
    preconditions { live(owner) }
    if (node.ownedBy === owner) node.bits = 1
}

fun <!VIPER_TEXT!>writeTestedCell<!>(node: Node, owner: Ownership, x: Any) {
    preconditions { live(owner); frozen(x); node.cells.size == 1 }
    if (node.ownedBy === owner) node.cells[0] = x
}

fun <!VIPER_TEXT!>writeUntested<!>(node: Node) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.bits = 1<!>
}

fun <!VIPER_TEXT!>writeUntestedCell<!>(node: Node) {
    preconditions { node.cells.size == 1 }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.cells[0] = null<!>
}

fun <!VIPER_TEXT!>writeWithoutLiveToken<!>(node: Node, owner: Ownership) {
    if (node.ownedBy === owner) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.bits = 1<!>
}

fun <!VIPER_TEXT!>writeFrozen<!>(node: Node) {
    preconditions { frozen(node) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.bits = 1<!>
}

fun <!VIPER_TEXT!>writeThroughBuilder<!>(node: Node, builder: Builder) {
    if (node.ownedBy === builder.ownership) node.bits = 1
}

fun <!VIPER_TEXT!>buildBetween<!>(node: Node, builder: Builder, key: Any) {
    val owner = builder.ownership
    if (node.ownedBy === owner) {
        <!OPAQUE_CALL!>key.hashCode()<!>
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.bits = 1<!>
    }
}

fun <!VIPER_TEXT!>writeAfterBuild<!>(node: Node, builder: Builder) {
    preconditions { node.ownedBy === builder.ownership }
    builder.ownership = Ownership()
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.bits = 1<!>
}

fun <!VIPER_TEXT!>freeze<!>(node: Node, other: Node, builder: Builder) {
    preconditions { node.ownedBy === builder.ownership; frozen(other) }
    verify(!frozen(node))
    builder.ownership = Ownership()
    verify(frozen(node), frozen(other))
    refute(false)
}

fun <!VIPER_TEXT!>keepOtherBuilder<!>(builder: Builder, other: Builder) {
    preconditions { builder !== other }
    val owner = other.ownership
    builder.ownership = Ownership()
    verify(live(owner))
}

fun <!VIPER_TEXT!>keepAnyBuilder<!>(builder: Builder, other: Builder) {
    val owner = other.ownership
    builder.ownership = Ownership()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>live(owner)<!>)
}

fun <!VIPER_TEXT!>frozenAfterCall<!>(node: Node, owner: Ownership) {
    preconditions { node.ownedBy === owner; live(owner) }
    unknown()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!frozen(node)<!>)
}

fun <!VIPER_TEXT!>storeSameMark<!>(node: Node, child: Node, owner: Ownership) {
    preconditions { live(owner); node.ownedBy === owner; child.ownedBy === owner; node.cells.size == 1 }
    node.cells[0] = child
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>storeOtherMark<!>(node: Node, child: Node, builder: Builder, other: Builder) {
    preconditions { node.ownedBy === builder.ownership; child.ownedBy === other.ownership; node.cells.size == 1 }
    node.cells[0] = child
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>storeUnknown<!>(node: Node, child: Any, owner: Ownership) {
    preconditions { live(owner); node.ownedBy === owner; node.cells.size == 1 }
    node.cells[0] = child
}<!>

fun <!VIPER_TEXT!>storeValues<!>(node: Node, owner: Ownership) {
    preconditions { live(owner); node.ownedBy === owner; node.cells.size == 2 }
    node.cells[0] = "text"
    node.cells[1] = 1
}

fun <!VIPER_TEXT!>childFrozenWithParent<!>(node: Node, builder: Builder) {
    preconditions { node.ownedBy === builder.ownership; node.cells.size == 1 }
    val child = node.cells[0]
    builder.ownership = Ownership()
    verify(frozen(child))
}

fun <!VIPER_TEXT!>childMayBeLive<!>(node: Node) {
    preconditions { node.cells.size == 1 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>frozen(node.cells[0])<!>)
}

fun <!VIPER_TEXT!>create<!>(owner: Ownership, child: Node): Node {
    preconditions { live(owner); child.ownedBy === owner }
    postconditions<Node> { result -> result.bits == 1; result.ownedBy === owner; !frozen(result) }
    val cells: @Unique Array<Any?> = arrayOfNulls<Any?>(1)
    cells[0] = child
    val node = Node(1, cells, owner)
    verify(node.cells[0] === child, node !== child)
    node.bits = 1
    refute(false)
    return node
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>createWithForeignChild<!>(builder: Builder, other: Builder, child: Node): Node {
    preconditions { child.ownedBy === other.ownership }
    val cells: @Unique Array<Any?> = arrayOfNulls<Any?>(1)
    cells[0] = child
    return Node(1, cells, builder.ownership)
}<!>

fun <!VIPER_TEXT!>keepsMark<!>(node: Node, builder: Builder) {
    preconditions { node.ownedBy === builder.ownership; node.cells.size == 1 }
    val child = Node(0, arrayOfNulls<Any?>(0), builder.ownership)
    node.cells[0] = child
}

fun <!VIPER_TEXT!>writeUnowned<!>(): Node {
    val node = Node(0, arrayOfNulls<Any?>(1), null)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.bits = 1<!>
    return node
}

fun <!VIPER_TEXT!>replaceCells<!>(node: Node, owner: Ownership) {
    preconditions { live(owner); node.ownedBy === owner }
    node.cells = arrayOfNulls<Any?>(2)
    verify(node.cells.size == 2, node.cells[0] == null)
}

fun <!VIPER_TEXT!>startBuilder<!>(root: Node) {
    val builder = Builder(root)
    val owner = builder.ownership
    verify(live(owner), builder.root === root)
    val node = Node(0, arrayOfNulls<Any?>(0), owner)
    verify(!frozen(node))
    builder.ownership = Ownership()
    verify(frozen(node))
}

fun <!VIPER_TEXT!>loopForgets<!>(node: Node, builder: Builder, n: Int) {
    preconditions { node.ownedBy === builder.ownership }
    var i = 0
    while (i < n) {
        i++
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node.bits = i<!>
    }
}

fun <!VIPER_TEXT!>loopKeeps<!>(node: Node, builder: Builder, n: Int) {
    preconditions { node.ownedBy === builder.ownership }
    var i = 0
    while (i < n) {
        loopInvariants { !frozen(node) }
        i++
        node.bits = i
    }
}

<!VIPER_TEXT!>class GenericBuilder<!><E>(var size: Int) {
    var ownership: @Unique Ownership = Ownership()
}

fun <E> <!VIPER_TEXT!>readGenericSlotTwice<!>(builder: GenericBuilder<E>) {
    val first = builder.ownership
    val second = builder.ownership
    verify(live(first), first === second)
}

<!VIPER_TEXT!>class VarMarked<!>(var bits: Int, @OwnerMark var ownedBy: Ownership?)

fun <!VIPER_TEXT!>writeTestedVarMark<!>(node: VarMarked, owner: Ownership) {
    preconditions { live(owner) }
    if (node.ownedBy === owner) node.bits = 1
}

<!VIPER_TEXT!>class InitRequires<!>(var bits: Int, @OwnerMark val ownedBy: Ownership?) {
    init { preconditions { bits >= 0 } }
}

fun <!VIPER_TEXT!>keepAcrossInitRequires<!>(node: Node, owner: Ownership) {
    preconditions { live(owner); node.bits == 7 }
    InitRequires(1, owner)
    verify(node.bits == 7, live(owner))
}

<!VIPER_TEXT!>class SecondaryRequires<!>(var bits: Int, @OwnerMark val ownedBy: Ownership?) {
    constructor(owner: Ownership) : this(1, owner) {
        preconditions { live(owner) }
    }
}

fun <!VIPER_TEXT!>keepAcrossSecondaryRequires<!>(node: Node, owner: Ownership) {
    preconditions { live(owner); node.bits == 7 }
    SecondaryRequires(owner)
    verify(node.bits == 7, live(owner))
}

<!VIPER_TEXT!>class PlainCells<!>(var bits: Int, val cells: Array<Any?>, @OwnerMark val ownedBy: Ownership?)

fun <!VIPER_TEXT!>keepAcrossNewArray<!>(node: Node, owner: Ownership) {
    preconditions { node.bits == 7 }
    val made = PlainCells(1, arrayOfNulls<Any?>(1), owner)
    verify(node.bits == 7, made.cells[0] == null)
    refute(false)
}
