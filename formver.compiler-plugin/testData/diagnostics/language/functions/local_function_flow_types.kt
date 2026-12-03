import org.jetbrains.kotlin.formver.plugin.*

open <!VIPER_TEXT!>class Shape<!>
<!VIPER_TEXT!>class Circle<!>(val radius: Int) : Shape()
<!VIPER_TEXT!>class Square<!> : Shape()
<!VIPER_TEXT!>class Holder<!>(val shape: Shape?) {
    fun <!VIPER_TEXT!>readThis<!>(): Int {
        if (shape !is Circle) return 0
        fun <!VIPER_TEXT!>read<!>(): Int = needsCircle(shape)
        return read()
    }
}

fun <!VIPER_TEXT!>later<!>(f: () -> Int): Int = 0
fun <!VIPER_TEXT!>needsCircle<!>(circle: Circle): Int = 1

fun <!VIPER_TEXT!>earlyExit<!>(shape: Shape?): Int {
    if (shape !is Circle) return 0
    fun <!VIPER_TEXT!>read<!>(): Int = needsCircle(shape)
    return read()
}
fun <!VIPER_TEXT!>memberPath<!>(h: Holder): Int {
    if (h.shape !is Circle) return 0
    fun <!VIPER_TEXT!>read<!>(): Int = needsCircle(h.shape)
    return read()
}
fun Shape?.<!VIPER_TEXT!>receiverCapture<!>(): Int {
    if (this !is Circle) return 0
    fun <!VIPER_TEXT!>read<!>(): Int = needsCircle(this)
    return read()
}
fun <!VIPER_TEXT!>recursive<!>(shape: Shape, n: Int): Int {
    if (shape !is Circle) return 0
    fun <!VIPER_TEXT!>read<!>(i: Int): Int = if (i > 0) read(i - 1) else needsCircle(shape)
    return read(n)
}
fun <!VIPER_TEXT!>inLambda<!>(shape: Shape?): Int = later {
    if (shape !is Circle) return@later 0
    fun <!VIPER_TEXT!>read<!>(): Int = needsCircle(shape)
    read()
}

fun <!VIPER_TEXT!>declaredBeforeTest<!>(shape: Shape?): Int {
    fun <!VIPER_TEXT!>read<!>(): Int { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); return 1 }
    if (shape !is Circle) return 0
    return read()
}
fun <!VIPER_TEXT!>pathDeclaredBeforeTest<!>(h: Holder): Int {
    fun <!VIPER_TEXT!>read<!>(): Int { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.shape is Circle<!>); return 1 }
    if (h.shape !is Circle) return 0
    return read()
}
fun <!VIPER_TEXT!>afterJoin<!>(shape: Shape): Int {
    if (shape is Circle) needsCircle(shape)
    fun <!VIPER_TEXT!>read<!>(): Int { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); return 1 }
    return read()
}
fun <!VIPER_TEXT!>eitherType<!>(h: Holder): Int {
    if (h.shape !is Circle && h.shape !is Square) return 0
    fun <!VIPER_TEXT!>read<!>(): Int { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.shape is Circle<!>); return 1 }
    return read()
}
fun <!VIPER_TEXT!>capturedVar<!>(first: Shape, second: Shape): Int {
    var shape = first
    if (shape !is Circle) return 0
    fun <!VIPER_TEXT!>read<!>(): Int { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); return 1 }
    shape = second
    return read()
}
fun <!VIPER_TEXT!>recursiveBeforeTest<!>(shape: Shape, n: Int): Int {
    fun <!VIPER_TEXT!>read<!>(i: Int): Int {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>)
        return if (i > 0) read(i - 1) else 1
    }
    if (shape !is Circle) return 0
    return read(n)
}
