// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>opaque<!>(x: Int): Int = x

fun <!VIPER_TEXT!>producedValue<!>(a: Int, b: Int, c: Int): Int {
    val t = a * b
    @OverflowSensitive val s = <!INTEGER_OVERFLOW!>t + c<!>
    return s + 1
}

fun <!VIPER_TEXT!>throughOperators<!>(a: Int, b: Long): Int {
    @OverflowSensitive val s: Int = <!INTEGER_OVERFLOW!>(<!INTEGER_OVERFLOW!><!INTEGER_OVERFLOW!>a * 2<!> + b<!>).toInt()<!>
    return s
}

fun <!VIPER_TEXT!>stopsAtCalls<!>(a: Int): Int {
    @OverflowSensitive val s = opaque(a + 1)
    return s
}

fun <!VIPER_TEXT!>stopsAtConditional<!>(a: Int, b: Boolean): Int {
    @OverflowSensitive val s = if (b) a + 1 else 0
    return s
}

fun <!VIPER_TEXT!>stopsAtBitwise<!>(a: Int): Int {
    @OverflowSensitive val s = (a + 1) and 1
    return s
}

fun <!VIPER_TEXT!>assignments<!>(a: Int): Int {
    @OverflowSensitive var s = 0
    s = <!INTEGER_OVERFLOW!>a + 1<!>
    return s
}

fun <!VIPER_TEXT!>compoundAssignments<!>(a: Int, b: Int): Int {
    @OverflowSensitive var s = a
    <!INTEGER_OVERFLOW!>s += <!INTEGER_OVERFLOW!>b * 2<!><!>
    return s
}

fun <!VIPER_TEXT!>increments<!>(a: Int): Int {
    @OverflowSensitive var s = a
    s<!INTEGER_OVERFLOW!>++<!>
    return s
}

fun <!VIPER_TEXT!>decrements<!>(a: Int): Int {
    @OverflowSensitive var s = a
    return <!INTEGER_OVERFLOW!>--<!>s
}

<!VIPER_TEXT!>class Counter<!>(@property:OverflowSensitive var count: Int) {
    @OverflowSensitive
    val doubled: Int = <!INTEGER_OVERFLOW!>opaque(0) + <!INTEGER_OVERFLOW!>count * 2<!><!>

    fun <!VIPER_TEXT!>advance<!>(x: Int) {
        count = <!INTEGER_OVERFLOW!>x + 1<!>
    }

    fun <!VIPER_TEXT!>read<!>(): Int = count + 1
}

fun <!VIPER_TEXT!>storesMember<!>(counter: @Unique Counter, x: Int) {
    counter.count = <!INTEGER_OVERFLOW!>x - 1<!>
}

fun <!VIPER_TEXT!>constructs<!>(x: Int): Counter = Counter(x + 1)

<!VIPER_TEXT!>class Sized<!>(@param:OverflowSensitive val size: Int)

fun <!VIPER_TEXT!>constructsSized<!>(x: Int): Sized = Sized(<!INTEGER_OVERFLOW!>x + 1<!>)

open <!VIPER_TEXT!>class Base<!>(@param:OverflowSensitive val size: Int)

<!VIPER_TEXT!>class Derived<!>(x: Int) : Base(<!INTEGER_OVERFLOW!>x + 1<!>)

fun <!VIPER_TEXT!>takes<!>(@OverflowSensitive x: Int, y: Int, @OverflowSensitive z: Int = <!INTEGER_OVERFLOW, INTEGER_OVERFLOW, INTEGER_OVERFLOW!>y * 2<!>) {}

fun <!VIPER_TEXT!>arguments<!>(a: Int) {
    takes(<!INTEGER_OVERFLOW!>a + 1<!>, a + 2, 0)
}

fun <!VIPER_TEXT!>namedArguments<!>(a: Int) {
    takes(z = <!INTEGER_OVERFLOW!>a + 1<!>, x = 0, y = a + 2)
}

fun <!VIPER_TEXT!>defaultArgument<!>(a: Int) {
    takes(0, a)
}

@WrappingIntArithmetic
fun <!VIPER_TEXT!>defaultArgumentOfWrappingCaller<!>(a: Int) {
    takes(0, a)
}

<!VIPER_TEXT!>class Box<!><T> {
    fun <!VIPER_TEXT!>put<!>(@OverflowSensitive value: T) {}
}

fun <!VIPER_TEXT!>genericArgument<!>(box: Box<Int>, a: Int) {
    box.put(<!INTEGER_OVERFLOW!>a + 1<!>)
}

<!VIPER_TEXT!>class Sink<!> {
    operator fun <!VIPER_TEXT!>invoke<!>(@OverflowSensitive x: Int) {}
}

fun <!VIPER_TEXT!>invokeArgument<!>(sink: Sink, a: Int) {
    sink(<!INTEGER_OVERFLOW!>a + 1<!>)
}

fun <!VIPER_TEXT!>inLambda<!>(a: Int): Int = run {
    @OverflowSensitive val s = <!INTEGER_OVERFLOW!>a + 1<!>
    s
}

@WrappingLongArithmetic
fun <!VIPER_TEXT!>otherOperationsWrap<!>(a: Int, b: Long): Long {
    @OverflowSensitive val s = <!INTEGER_OVERFLOW!>a + 1<!>
    return b + 1
}
