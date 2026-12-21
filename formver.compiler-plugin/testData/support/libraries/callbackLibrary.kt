package external.callbacks

fun repeated(f: (Int) -> Int): Int = f(0) - f(0)
