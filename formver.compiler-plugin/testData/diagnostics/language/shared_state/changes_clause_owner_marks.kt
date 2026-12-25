// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@OwnerToken <!VIPER_TEXT!>class Ownership<!>

<!VIPER_TEXT!>class Node<!>(var bits: Int, @OwnerMark val ownedBy: Ownership?)

<!VIPER_TEXT!>class Builder<!> {
    var ownership: @Unique Ownership = Ownership()

    fun <!VIPER_TEXT!>retire<!>() {
        postconditions<Unit> { changes(this@Builder) }
        ownership = Ownership()
    }
}

fun <!VIPER_TEXT!>setBits<!>(node: Node) {
    preconditions { !frozen(node) }
    postconditions<Unit> { changes(node); node.bits == 1 }
    node.bits = 1
}

fun <!VIPER_TEXT!>keepsToken<!>(builder: Builder, a: Node, b: Node) {
    preconditions { a !== b && a.ownedBy === builder.ownership && b.ownedBy === builder.ownership }
    setBits(a)
    setBits(b)
    verify(a.bits == 1)
}

fun <!VIPER_TEXT!>retiresToken<!>(builder: Builder, node: Node) {
    preconditions { node.ownedBy === builder.ownership }
    builder.retire()
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>setBits(node)<!>
}

fun <!VIPER_TEXT!>retiresUnlisted<!>(builder: Builder) {
    postconditions<Unit> { changes() }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>builder.ownership = Ownership()<!>
}

fun <!VIPER_TEXT!>createsNode<!>(builder: Builder): Node {
    postconditions<Node> { changes() }
    val node = Node(0, builder.ownership)
    node.bits = 2
    return node
}
