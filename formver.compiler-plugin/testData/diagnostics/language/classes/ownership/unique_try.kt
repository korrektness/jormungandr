// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(var value: Int)

fun <!VIPER_TEXT!>borrow<!>(n: @Borrowed Node) {}

fun <!VIPER_TEXT!>consume<!>(n: @Unique Node) {}

fun <!VERIFICATION_SKIPPED!>tryWithUniqueParameter<!>(n: @Unique Node) {
    <!UNSUPPORTED_OWNERSHIP!>try {
        n.value = 1
    } catch (e: Exception) {
    }<!>
}

fun <!VIPER_TEXT!>tryWithUniqueLocal<!>() {
    try {
        val n: @Unique Node = Node(0)
        n.value = 1
        borrow(n)
        consume(n)
    } catch (e: Exception) {
    }
}

fun <!VERIFICATION_SKIPPED!>tryWithUniqueLocalBeforeTry<!>() {
    val n: @Unique Node = Node(0)
    <!UNSUPPORTED_OWNERSHIP!>try {
        consume(n)
    } catch (e: Exception) {
    }<!>
}

fun <!VERIFICATION_SKIPPED!>tryWithUniqueLocalInCatch<!>() {
    <!UNSUPPORTED_OWNERSHIP!>try {
        borrow(Node(1))
    } catch (e: Exception) {
        val n: @Unique Node = Node(0)
        consume(n)
    }<!>
}

fun <!VIPER_TEXT!>tryPassingConstructorResults<!>() {
    try {
        consume(Node(1))
        borrow(Node(2))
    } catch (e: Exception) {
    }
}

inline fun <!VIPER_TEXT!>safely<!>(block: () -> Unit) {
    <!UNSUPPORTED_OWNERSHIP, UNSUPPORTED_OWNERSHIP!>try {
        block()
    } catch (e: Exception) {
    }<!>
}

inline fun <!VIPER_TEXT!>once<!>(block: () -> Unit) {
    block()
}

fun <!VIPER_TEXT!>failsAfterWrite<!>(n: @Unique @Borrowed Node, fails: Boolean) {
    postconditions<Unit> { n.value == 4 }
    n.value = 5
    if (fails) throw IllegalStateException()
    n.value = 4
}

fun <!VERIFICATION_SKIPPED!>inlinedTryWithUniqueParameter<!>(n: @Unique Node) {
    preconditions { n.value == 4 }
    safely { failsAfterWrite(n, true) }
    verify(n.value == 4)
}

fun <!VERIFICATION_SKIPPED!>inlinedTryWithUniqueLocalBeforeCall<!>() {
    val n: @Unique Node = Node(4)
    safely { failsAfterWrite(n, true) }
    verify(n.value == 4)
}

fun <!VIPER_TEXT!>inlinedTryWithoutOwnership<!>(n: Node) {
    safely { borrow(n) }
}

fun <!VIPER_TEXT!>tryWithUniqueLocalInLambda<!>() {
    once {
        try {
            val n: @Unique Node = Node(0)
            consume(n)
        } catch (e: Exception) {
        }
    }
}
