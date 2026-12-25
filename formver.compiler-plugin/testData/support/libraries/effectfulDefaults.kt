package external.effects

fun firstOf(a: IntArray, x: Int = run { a[0] = 1; 1 }): Int = x

fun firstOfTwo(a: IntArray, b: Int, x: Int = run { a[0] = 1; 1 }): Int = x

fun firstOfAll(vararg arrays: IntArray, x: Int = run { arrays[0][0] = 1; 1 }): Int = x
