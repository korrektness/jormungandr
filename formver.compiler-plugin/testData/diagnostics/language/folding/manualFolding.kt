// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

abstract <!VIPER_TEXT!>class Super<!>(
    var x: Int
)

@Manual
<!VIPER_TEXT!>class Test<!>(
    x: Int
) : Super(x)

fun <!VIPER_TEXT!>test<!>(p: @Unique Test) {
    unfold(UniquePred(p))
    unfold(UniquePred(p as Super))
    p.x = 5
    fold(UniquePred(p as Super))
    fold(UniquePred(p))
}


@Manual
<!VIPER_TEXT!>class Tree<!>(
    var left: @Unique Tree?,
    var right: @Unique Tree?,
    var data: Int,
)


fun <!VIPER_TEXT!>contains<!>(tree: @Unique @Borrowed Tree?, search: Int) : Boolean {
    if (tree == null) return false
    unfold(UniquePred(tree))
    if (tree.data == search) {
        fold(UniquePred(tree))
        return true
    }
    val res = contains(tree.left, search) || contains(tree.right, search)
    fold(UniquePred(tree))
    return res
}


fun <!VIPER_TEXT!>combine<!>(left: @Unique Tree, right: @Unique Tree): @Unique Tree {
    preconditions { left.data >= -100; left.data <= 100; right.data >= -100; right.data <= 100 }
    unfold(UniquePred(left))
    unfold(UniquePred(right))
    val data = left.data + right.data
    fold(UniquePred(left))
    fold(UniquePred(right))
    val res: @Unique Tree = Tree(left, right, data)
    return res
}
