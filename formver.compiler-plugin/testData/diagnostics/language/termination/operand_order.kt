// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(val child: Node?)

fun <!VIPER_TEXT!>walkToSelf<!>(node: Node, flag: Boolean): Boolean {
    preconditions { decreases(node) }
    val child = node.child ?: return flag
    var arg = node
    return <!TERMINATION_NOT_ESTABLISHED!>walkToSelf(arg, if (flag) { arg = child; true } else { arg = child; false })<!>
}

fun <!VIPER_TEXT!>walkToChild<!>(node: Node, flag: Boolean): Boolean {
    preconditions { decreases(node) }
    val child = node.child ?: return flag
    var arg = child
    return walkToChild(arg, if (flag) { arg = node; true } else { arg = node; false })
}
