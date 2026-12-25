package external.effects

fun firstOf(a: IntArray, x: Int = run { a[0] = 1; 1 }): Int = x
