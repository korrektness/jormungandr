// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Box<!>(var content: Int)

<!VIPER_TEXT!>class Node<!>(val value: Int, var next: @Unique Node?)

<!VIPER_VERIFICATION_ERROR!>@Pure
fun <!VERIFICATION_SKIPPED!>readShared<!>(b: Box): Int = <!UNSUPPORTED_OWNERSHIP!>b.content<!><!>

@Pure
fun <!VIPER_TEXT!>readUnique<!>(b: @Unique Box): Int = b.content

fun <!VIPER_TEXT!>callsShared<!>(b: Box): Int {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>preconditionShared(b)<!>
    return readShared(b)
}

fun <!VIPER_TEXT!>preconditionShared<!>(b: Box) {
    preconditions {
        b.content > 0
    }
}

fun <!VIPER_TEXT!>invariantShared<!>(b: Box) {
    var i = 0
    while (i < 1) {
        loopInvariants {
            <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.content >= 0<!>
        }
        i++
    }
}

fun <!VIPER_TEXT!>verifyShared<!>(b: Box) {
    verify(b.content == b.content)
}

fun <!VERIFICATION_SKIPPED!>postconditionConsumed<!>(n: @Unique Node) {
    postconditions<Unit> {
        <!UNSUPPORTED_OWNERSHIP!>n.next<!> == null
    }
}

fun <!VIPER_TEXT!>postconditionConsumedOld<!>(n: @Unique Node) {
    postconditions<Unit> {
        old(n.next) == old(n.next)
        n.value == old(n.value)
    }
}

fun <!VIPER_TEXT!>postconditionBorrowed<!>(n: @Unique @Borrowed Node) {
    preconditions {
        n.next == null
    }
    postconditions<Unit> {
        n.next == null
    }
}
