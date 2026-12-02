import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>picks<!>(a: Boolean, b: Boolean, c: Boolean, d: Boolean, e: Boolean, f: Boolean): Int {
    postconditions<Int> { result -> result == (if (f) 6 else if (e) 5 else if (d) 4 else if (c) 3 else if (b) 2 else if (a) 1 else 0) }
    var x = 0
    if (a) x = 1
    if (b) x = 2
    if (c) x = 3
    if (d) x = 4
    if (e) x = 5
    if (f) x = 6
    return x
}

fun <!VIPER_TEXT!>picksWrongly<!>(a: Boolean, b: Boolean, c: Boolean, d: Boolean, e: Boolean, f: Boolean): Int {
    postconditions<Int> { result -> result == (if (f) 6 else if (e) 5 else if (d) 4 else if (c) 3 else if (b) 2 else if (a) 1 else 7) }
    var x = 0
    if (a) x = 1
    if (b) x = 2
    if (c) x = 3
    if (d) x = 4
    if (e) x = 5
    if (f) x = 6
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return x<!>
}

fun <!VIPER_TEXT!>picksOneFewer<!>(a: Boolean, b: Boolean, c: Boolean, d: Boolean, e: Boolean): Int {
    var x = 0
    if (a) x = 1
    if (b) x = 2
    if (c) x = 3
    if (d) x = 4
    if (e) x = 5
    return x
}

fun <!VIPER_TEXT!>picksOnNegation<!>(a: Boolean, b: Boolean, c: Boolean, d: Boolean, e: Boolean, f: Boolean, n: Int): Int {
    var x = 0
    if (n != 0) {} else x = 7
    if (a) x = 1
    if (b) x = 2
    if (c) x = 3
    if (d) x = 4
    if (e) x = 5
    if (f) x = 6
    return x
}
