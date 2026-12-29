// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Box<!>(val size: Int)

fun <!VIPER_TEXT!>first<!>(x: Int, y: Int): Int {
    postconditions<Int> { result -> result == x }
    return x
}

fun Box.<!VIPER_TEXT!>sizeIgnoring<!>(y: Int): Int {
    postconditions<Int> { result -> result == size }
    return size
}

@Pure
fun <!VIPER_TEXT!>pureFirst<!>(x: Int, y: Int): Int = x

fun <!VIPER_TEXT!>callArgument<!>(flag: Boolean) {
    var x = 1
    val r = first(x, if (flag) { x = 2; 0 } else { x = 2; 0 })
    verify(r == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 2<!>)
}

fun <!VIPER_TEXT!>pureCallArgument<!>(flag: Boolean) {
    var x = 1
    val r = pureFirst(x, if (flag) { x = 2; 0 } else { x = 2; 0 })
    verify(r == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 2<!>)
}

fun <!VIPER_TEXT!>receiver<!>(small: Box, large: Box) {
    preconditions {
        small.size == 1
        large.size == 2
    }
    var box = small
    val r = box.sizeIgnoring(run { box = large; 0 })
    verify(r == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 2<!>)
}

fun <!VIPER_TEXT!>nestedInOperand<!>(flag: Boolean) {
    var x = 1
    val r = (x + 1) * (if (flag) { x = 2; 1 } else { x = 2; 1 })
    verify(r == 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 3<!>)
}

fun <!VIPER_TEXT!>propertyOfOperand<!>(small: Box, large: Box) {
    preconditions {
        small.size == 1
        large.size == 2
    }
    var box = small
    val r = box.size + run { box = large; 0 }
    verify(r == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 2<!>)
}

fun <!VIPER_TEXT!>increments<!>() {
    var i = 1
    val r = i + i++
    verify(r == 2)
    val s = i + ++i
    verify(s == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>s == 6<!>)
}

fun <!VIPER_TEXT!>compoundAssignment<!>() {
    var x = 1
    x += run { x = 5; 1 }
    verify(x == 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x == 6<!>)
}

fun <!VIPER_TEXT!>order<!>(flag: Boolean) {
    var x = 1
    val r = x < (if (flag) { x = 5; 3 } else { x = 5; 3 })
    verify(r)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!r<!>)
}

fun <!VIPER_TEXT!>equality<!>(flag: Boolean) {
    var x = 1
    val r = x == (if (flag) { x = 5; 5 } else { x = 5; 5 })
    verify(!r)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r<!>)
}

fun <!VIPER_TEXT!>stringIndex<!>() {
    var s = "ab"
    val r = s[run { s = "cd"; 0 }]
    verify(r == 'a')
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 'c'<!>)
}

fun <!VIPER_TEXT!>stringTemplate<!>() {
    var s = "a"
    val r = "$s${run { s = "b"; "" }}"
    verify(r == "a")
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == "b"<!>)
}
