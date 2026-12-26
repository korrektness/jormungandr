// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>sameArity<!>() {
    val x: Any = { a: Int -> a }
    verify(x is Function1<*, *>)
}

fun <!VIPER_TEXT!>receiverCountsAsArgument<!>() {
    val f: Int.() -> Int = { this }
    val x: Any = f
    verify(x is Function1<*, *>)
}

fun <!VIPER_TEXT!>otherArity<!>() {
    val x: Any = { a: Int -> a }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x is Function0<*><!>)
}

fun <!VIPER_TEXT!>arityFromTest<!>(x: Any) {
    if (x is Function0<*>) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x is Function1<*, *><!>)
}

fun <!VIPER_TEXT!>arityFromCast<!>(x: Any) {
    x as Function1<*, *>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x is Function0<*><!>)
}

fun <!VIPER_TEXT!>arityWhen<!>() {
    val x: Any = { a: Int -> a }
    val n = when (x) {
        is Function0<*> -> 0
        is Function1<*, *> -> 1
        else -> 2
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 0<!>)
}

fun <!VIPER_TEXT!>castInTry<!>() {
    val x: Any = { a: Int -> a }
    var reached = 0
    try {
        x as Function0<*>
        reached = 1
    } catch (e: ClassCastException) {
        reached = 2
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>reached == 1<!>)
}

fun <!VIPER_TEXT!>suspendArity<!>(f: suspend () -> Unit) {
    val x: Any = f
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x is Function0<*><!>)
}

fun <!VIPER_TEXT!>takesSuspend<!>(block: suspend () -> Unit) {}

fun <!VIPER_TEXT!>takesSuspendWithParameter<!>(block: suspend (Int) -> Int) {}

fun <!VIPER_TEXT!>suspendLambdaArgument<!>() {
    takesSuspend { }
    takesSuspendWithParameter { it }
}

fun <!VIPER_TEXT!>suspendLambdaVariable<!>() {
    val f: suspend () -> Unit = { }
    takesSuspend(f)
}

fun <!VIPER_TEXT!>suspendLambdaArity<!>() {
    val f: suspend () -> Unit = { }
    val x: Any = f
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x is Function0<*><!>)
}
