// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@OwnerToken <!VIPER_TEXT!>class Ownership<!>

<!VIPER_TEXT!>class Table<!>(var used: Int, var slots: @Unique Array<Any?>, @OwnerMark val ownedBy: Ownership?) {
    init { require(used == slots.size) }
    @Law @Pure fun full(): Boolean = used == slots.size
}

<!VIPER_TEXT!>class Leaf<!>(val child: Any?, @OwnerMark val ownedBy: Ownership?)

<!VIPER_TEXT!>class Bits<!>(val words: @Unique IntArray, @OwnerMark val ownedBy: Ownership?)

<!VIPER_TEXT!>class Builder<!> {
    var ownership: @Unique Ownership = Ownership()
}

fun <!VIPER_TEXT!>unknown<!>() {}

fun <!VIPER_TEXT!>grow<!>(table: Table, owner: Ownership) {
    preconditions { live(owner); table.ownedBy === owner }
    table.slots = arrayOfNulls<Any?>(3)
    table.used = 3
    unknown()
    verify(table.used == table.slots.size)
}

fun <!VIPER_TEXT!>breakLaw<!>(table: Table, owner: Ownership) {
    preconditions { live(owner); table.ownedBy === owner; table.used == 0 }
    table.used = 3
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>unknown()<!>
}

fun <!VIPER_TEXT!>newTable<!>(owner: Ownership): Table {
    preconditions { live(owner) }
    val table = Table(2, arrayOfNulls<Any?>(2), owner)
    verify(table.used == 2, table.slots.size == 2)
    return table
}

fun <!VIPER_TEXT!>newLeaf<!>(owner: Ownership, child: Table): Leaf {
    preconditions { live(owner); child.ownedBy === owner }
    return Leaf(child, owner)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>newLeafWithForeignChild<!>(builder: Builder, child: Table): Leaf {
    preconditions { !frozen(child) }
    return Leaf(child, builder.ownership)
}<!>

fun <!VIPER_TEXT!>childOfFrozenLeaf<!>(leaf: Leaf) {
    preconditions { frozen(leaf) }
    verify(frozen(leaf.child))
}

fun <!VIPER_TEXT!>setWord<!>(bits: Bits, owner: Ownership) {
    preconditions { live(owner); bits.words.size == 1 }
    if (bits.ownedBy === owner) bits.words[0] = 1
}

fun <!VIPER_TEXT!>setWordUntested<!>(bits: Bits) {
    preconditions { bits.words.size == 1 }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>bits.words[0] = 1<!>
}

fun <!VIPER_TEXT!>writeChild<!>(table: Table, owner: Ownership) {
    preconditions { live(owner); table.used == 1 }
    val child = table.slots[0]
    if (child is Table && child.ownedBy === owner && child.slots.size == 1) child.slots[0] = null
}

fun <!VIPER_TEXT!>writeChildUntested<!>(table: Table, owner: Ownership) {
    preconditions { live(owner); table.ownedBy === owner; table.used == 1 }
    val child = table.slots[0]
    if (child is Table && child.slots.size == 1) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>child.slots[0] = null<!>
}

@Pure
fun <!VIPER_TEXT!>usedOf<!>(table: Table): Int = table.used

fun <!VIPER_TEXT!>pureRead<!>(table: Table, owner: Ownership) {
    preconditions { live(owner); table.ownedBy === owner; table.slots.size == 4 }
    verify(usedOf(table) == 4)
}

fun <!VIPER_TEXT!>builderIsFrozen<!>(builder: Builder) {
    verify(frozen(builder))
    refute(false)
}

@OwnerToken <!VIPER_TEXT!>class Chained<!>(val previous: Chained? = Chained(null))

fun <!VIPER_TEXT!>constructCyclic<!>(owner: Ownership) {
    preconditions { live(owner) }
    Chained(null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>live(owner)<!>)
}
