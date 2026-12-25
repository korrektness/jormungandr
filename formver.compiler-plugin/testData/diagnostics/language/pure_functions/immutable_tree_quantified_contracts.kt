// DIAGNOSTIC_KINDS
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

sealed <!VIPER_TEXT!>class Tree<!>
<!VIPER_TEXT!>object Leaf<!> : Tree()
<!VIPER_TEXT!>class Branch<!>(val left: Tree, val value: Int, val right: Tree) : Tree()

@Pure
fun <!VIPER_TEXT!>contains<!>(tree: Tree, x: Int): Boolean {
    preconditions { decreases(tree) }
    return when (tree) {
        is Leaf -> false
        is Branch -> x == tree.value || contains(tree.left, x) || contains(tree.right, x)
    }
}

fun <!VIPER_TEXT!>insert<!>(tree: Tree, value: Int): Tree {
    postconditions<Tree> { result ->
        forAll<Int> { x -> contains(result, x) == (x == value || contains(tree, x)) }
    }
    return when (tree) {
        is Leaf -> {
            refute(false)
            Branch(Leaf, value, Leaf)
        }
        is Branch ->
            if (value < tree.value) Branch(insert(tree.left, value), tree.value, tree.right)
            else if (value > tree.value) Branch(tree.left, tree.value, insert(tree.right, value))
            else tree
    }
}

fun <!VIPER_TEXT!>insertDroppingRight<!>(tree: Tree, value: Int): Tree {
    postconditions<Tree> { result ->
        forAll<Int> { x -> contains(result, x) == (x == value || contains(tree, x)) }
    }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return when (tree) {
        is Leaf -> Branch(Leaf, value, Leaf)
        is Branch -> Branch(insertDroppingRight(tree.left, value), tree.value, Leaf)
    }<!>
}

sealed <!VIPER_TEXT!>class Term<!>
<!VIPER_TEXT!>object Variable<!> : Term()
<!VIPER_TEXT!>class Constant<!>(val value: Int) : Term()
<!VIPER_TEXT!>class Plus<!>(val left: Term, val right: Term) : Term()

@Pure
@WrappingIntArithmetic
fun <!VIPER_TEXT!>eval<!>(term: Term, x: Int): Int {
    preconditions { decreases(term) }
    return when (term) {
        is Variable -> x
        is Constant -> term.value
        is Plus -> eval(term.left, x) + eval(term.right, x)
    }
}

fun <!VIPER_TEXT!>substitute<!>(term: Term, replacement: Term): Term {
    postconditions<Term> { result ->
        forAll<Int> { x -> eval(result, x) == eval(term, eval(replacement, x)) }
    }
    return when (term) {
        is Variable -> replacement
        is Constant -> term
        is Plus -> {
            val left = substitute(term.left, replacement)
            val right = substitute(term.right, replacement)
            refute(false)
            Plus(left, right)
        }
    }
}

fun <!VIPER_TEXT!>substituteLeftOnly<!>(term: Term, replacement: Term): Term {
    postconditions<Term> { result ->
        forAll<Int> { x -> eval(result, x) == eval(term, eval(replacement, x)) }
    }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return when (term) {
        is Variable -> replacement
        is Constant -> term
        is Plus -> Plus(substituteLeftOnly(term.left, replacement), term.right)
    }<!>
}

fun <!VIPER_TEXT!>leafIsTheObject<!>(tree: Tree) {
    if (tree is Leaf) {
        verify(Leaf === tree)
        refute(false)
    }
}

fun <!VIPER_TEXT!>nullableLeafMayBeNull<!>(leaf: Leaf?) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Leaf === leaf<!>)
}

<!VIPER_TEXT!>enum class Side<!> { LEFT, RIGHT }

fun <!VIPER_TEXT!>entryIsNotTheOnlyValue<!>(side: Side) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Side.LEFT === side<!>)
}

open <!VIPER_TEXT!>class Holder<!>(val held: Any?)

<!VIPER_TEXT!>object SelfHolder<!> : Holder(SelfHolder) {
    init {
        refute(false)
    }
}
