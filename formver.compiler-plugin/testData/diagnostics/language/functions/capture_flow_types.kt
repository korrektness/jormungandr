// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

open <!VIPER_TEXT!>class Shape<!>
<!VIPER_TEXT!>class Circle<!>(val radius: Int) : Shape()

interface Reader { fun <!VIPER_TEXT!>read<!>(): Int }

fun <!VIPER_TEXT!>later<!>(f: () -> Int): Int = 0

fun <!VIPER_TEXT!>needsCircle<!>(circle: Circle): Int = 1

fun <!VIPER_TEXT!>conjunction<!>(shape: Shape?, flag: Boolean): Int =
    if (flag && shape is Circle) later { needsCircle(shape) } else 0

fun <!VIPER_TEXT!>exitWhenNull<!>(shape: Shape?): Int {
    if (shape == null) return 0
    return later { verify(<!SENSELESS_COMPARISON!>shape != null<!>); 1 }
}

fun <!VIPER_TEXT!>exitUnlessCircle<!>(shape: Shape): Int {
    if (shape !is Circle) return 0
    return later { later { needsCircle(shape) } }
}

fun <!VIPER_TEXT!>disjunction<!>(shape: Shape): Boolean = shape !is Circle || later { needsCircle(shape) } == 0

fun <!VIPER_TEXT!>aliasOfTested<!>(shape: Shape): Int {
    val alias = shape
    if (alias is Circle) return later { needsCircle(shape); needsCircle(alias) }
    return 0
}

fun Shape?.<!VIPER_TEXT!>receiverCapture<!>(): Int {
    if (this !is Circle) return 0
    return later { needsCircle(this) }
}

fun <!VERIFICATION_SKIPPED!>objectMethod<!>(shape: Shape?): Reader? {
    if (shape !is Circle) return null
    return <!UNSUPPORTED_FEATURE!>object : Reader<!> { override fun <!VIPER_TEXT!>read<!>(): Int = needsCircle(shape) }
}

fun <!VIPER_TEXT!>eitherHolds<!>(shape: Shape?, flag: Boolean): Int =
    if (flag || shape is Circle) later { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); 1 } else 0

fun <!VIPER_TEXT!>createdBeforeTest<!>(shape: Shape?): Int {
    val early = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape != null<!>); 1 }
    if (shape == null) return 0
    return early()
}

fun <!VIPER_TEXT!>afterJoin<!>(shape: Shape): Int {
    if (shape is Circle) needsCircle(shape)
    return later { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); 1 }
}

fun <!VIPER_TEXT!>capturedVar<!>(first: Shape, second: Shape): Int {
    var shape = first
    if (shape !is Circle) return 0
    val reader = { -> verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); 1 }
    shape = second
    return reader()
}

fun <!VERIFICATION_SKIPPED!>objectBeforeTest<!>(shape: Shape?): Int {
    val reader = <!UNSUPPORTED_FEATURE!>object : Reader<!> { override fun <!VIPER_TEXT!>read<!>(): Int { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); return 1 } }
    if (shape !is Circle) return 0
    return reader.read()
}
