// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(var n: Int, var next: Node?, var items: Array<Any?>)

@Pure fun <!VIPER_TEXT!>second<!>(c: @Borrowed Node): Int = c.next?.n ?: 0

@Pure fun <!VERIFICATION_SKIPPED!>reassigned<!>(c: Node, d: Node): Int {
    var x = c.next
    x = d.next
    return if (x == null) 0 else <!UNSUPPORTED_OWNERSHIP!>x.n<!>
}

@Pure fun <!VERIFICATION_SKIPPED!>choice<!>(c: Node, first: Boolean): Int = second(<!UNSUPPORTED_OWNERSHIP!>if (first) c else c.next!!<!>)

<!PURITY_VIOLATION!>@Pure fun <!VERIFICATION_SKIPPED!>unheld<!>(c: Node): Boolean = c.items[0] == null<!>

<!UNSUPPORTED_FEATURE!>@Pure fun <!VERIFICATION_SKIPPED!>returnsChild<!>(c: Node): Node? = if (c.next == null) null else c.next!!.next<!>

fun <!VERIFICATION_SKIPPED!>owned<!>(c: @Unique @Borrowed Node): Int = <!UNSUPPORTED_FEATURE!>second(c)<!>

<!VIPER_TEXT!>class Box<!>(val slots: @Unique Array<Any?>, val other: Box?) {
    init { require(slots.size == 1 && slots[0] != null) }
    @Law @Pure fun filled(): Boolean = slots.size == 1 && slots[0] != null
    @Law @Pure fun otherFilled(): Boolean = other == null || <!INVALID_LAW!>isFilled(other)<!>
}

@Pure fun <!VIPER_TEXT!>isFilled<!>(b: Box): Boolean = b.slots.size == 1 && b.slots[0] != null
