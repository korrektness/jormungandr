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
