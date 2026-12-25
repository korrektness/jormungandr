// RENDER_PREDICATES
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.Unique
import org.jetbrains.kotlin.formver.plugin.verify

<!VIPER_TEXT!>class Link<!>(var data: Int, val next: @Unique Link?)

fun <!VIPER_TEXT!>getVal<!>(l: @Unique Link): Int? {
    return l.next?.data
}

// The second expression is true too, but nothing is known of an object that a `@Unique` property of a shared object holds.
fun <!VIPER_TEXT!>test<!>() {
    val l = Link(5, Link(3, null))
    val expr1 = l.data == 5
    verify(expr1)
    val expr2 = l.next?.data == 3
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>expr2<!>)
}
