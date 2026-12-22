// DIAGNOSTIC_KINDS
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

sealed <!VIPER_TEXT!>class Expr<!>
<!VIPER_TEXT!>class Literal<!>(val value: Boolean) : Expr()
<!VIPER_TEXT!>class Negate<!>(val operand: Expr) : Expr()
<!VIPER_TEXT!>class Conjunction<!>(val left: Expr, val right: Expr) : Expr()
<!VIPER_TEXT!>class Disjunction<!>(left: Expr, val right: Expr) : Expr() {
    val left = left
}

@Pure
fun <!VIPER_TEXT!>evaluateExpression<!>(tree: Expr): Boolean {
    preconditions { decreases(tree) }
    return when (tree) {
        is Literal -> tree.value
        is Negate -> !evaluateExpression(tree.operand)
        is Conjunction -> evaluateExpression(tree.left) && evaluateExpression(tree.right)
        is Disjunction -> evaluateExpression(tree.left) || evaluateExpression(tree.right)
    }
}

fun <!VIPER_TEXT!>commuteExpression<!>(tree: Expr): Expr {
    preconditions { decreases(tree) }
    postconditions<Expr> { evaluateExpression(it) == evaluateExpression(tree) }
    return when (tree) {
        is Literal -> tree
        is Negate -> Negate(commuteExpression(tree.operand))
        is Conjunction -> Conjunction(commuteExpression(tree.right), commuteExpression(tree.left))
        is Disjunction -> Disjunction(commuteExpression(tree.right), commuteExpression(tree.left))
    }
}

fun <!VIPER_TEXT!>wrongRewrite<!>(tree: Expr): Expr {
    postconditions<Expr> { evaluateExpression(it) == evaluateExpression(tree) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return Negate(tree)<!>
}

sealed <!VIPER_TEXT!>class Chain<!>
<!VIPER_TEXT!>class End<!> : Chain()
<!VIPER_TEXT!>class Link<!>(next: Chain, val other: Chain?) : Chain() {
    val next: Chain? = next
}

@Pure
fun <!VIPER_TEXT!>ends<!>(chain: Chain?): Boolean {
    preconditions { decreases(chain) }
    return when (chain) {
        null, is End -> true
        is Link -> ends(chain.next) && ends(chain.other)
    }
}

<!VERIFICATION_SKIPPED!>class SelfLink<!> {
    val link = this
}

@Pure
fun <!VIPER_TEXT!>followSelf<!>(node: SelfLink): Boolean {
    preconditions { decreases(node) }
    return <!TERMINATION_NOT_ESTABLISHED!>followSelf(node.link)<!>
}

<!VIPER_TEXT!>class MutableLink<!>(var link: MutableLink?)

fun <!VIPER_TEXT!>followMutable<!>(node: MutableLink?): Boolean {
    preconditions { decreases(node) }
    return if (node == null) true else <!TERMINATION_NOT_ESTABLISHED!>followMutable(node.link)<!>
}

<!VIPER_TEXT!>class OwnedNode<!>

<!VIPER_VERIFICATION_ERROR!>@Pure
fun <!VIPER_TEXT!>mixedShared<!>(shared: Chain, owned: @Unique OwnedNode): Boolean {
    preconditions { decreases(shared) }
    return <!TERMINATION_NOT_ESTABLISHED!>mixedOwned(shared, owned)<!>
}<!>

<!VIPER_VERIFICATION_ERROR!>@Pure
fun <!VIPER_TEXT!>mixedOwned<!>(shared: Chain, owned: @Unique OwnedNode): Boolean {
    preconditions { decreases(owned) }
    return <!TERMINATION_NOT_ESTABLISHED!>mixedShared(shared, owned)<!>
}<!>
