

fun <!VIPER_TEXT!>shadowLocal<!>(): Unit {
    var foo: Int
    val x = 0
    if (x == 0) {
        foo = x
        val x = 1
        foo = x
    } else {
        foo = x
        val x = 2
        foo = x
    }
    foo = x
}

fun <!VIPER_TEXT!>shadowParam<!>(x: Int): Unit {
    var foo: Int
    foo = x
    val x = 0
    foo = x
}

fun <!VIPER_TEXT!>shadowNested<!>(x: Int): Unit {
    var foo: Int
    foo = x
    val x = 0
    foo = x
    if (true) {
        foo = x
        val x = 1
        foo = x
        while (foo != x) {
            foo = x
            val x = 2
            foo = x
        }
        foo = x
    }
    foo = x
}

fun <!VIPER_TEXT!>applyToTriple<!>(f: (Triple<Int, Int?, Int>) -> Boolean): Boolean = f(Triple(1, 2, 3))

fun <!VIPER_TEXT!>shadowDestructuredLambdaParam<!>(): Boolean =
    applyToTriple { (<!OPAQUE_CALL!>_<!>, <!OPAQUE_CALL!>position<!>, <!OPAQUE_CALL!>c<!>) ->
        val position = checkNotNull(position)
        position == c
    }
