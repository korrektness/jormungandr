// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Element<!>(var n: Int)
<!VIPER_TEXT!>class Holder<!>(var element: @Unique Element)
<!VIPER_TEXT!>class Pack<!>(vararg items: Element)

fun <!VIPER_TEXT!>keep<!>(holder: @Unique @Borrowed Holder, value: @Unique Element): Int {
    postconditions<Int> { holder.element.n == old(value.n) }
    holder.element = value
    return 1
}

fun <!VIPER_TEXT!>accept<!>(vararg items: Any) {}
fun <!VIPER_TEXT!>acceptWithTag<!>(vararg items: Element, tag: Int) {}
inline fun <!VIPER_TEXT!>acceptInline<!>(vararg items: Element, tag: Int, block: () -> Unit) = block()

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>arrayFactory<!>(value: @Unique Element, holder: @Unique @Borrowed Holder) {
    val packed = <!UNSUPPORTED_OWNERSHIP!>arrayOf<Any>(value, keep(holder, value))<!>
    val saved = holder.element.n
    (packed[0] as Element).n = 7
    verify(holder.element.n == saved)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>genericVararg<!>(value: @Unique Element, holder: @Unique @Borrowed Holder) {
    <!UNSUPPORTED_OWNERSHIP!>accept(value, keep(holder, value))<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>namedArguments<!>(value: @Unique Element, holder: @Unique @Borrowed Holder) {
    <!UNSUPPORTED_OWNERSHIP!>acceptWithTag(value, tag = keep(holder, value))<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>constructorVararg<!>(value: @Unique Element, holder: @Unique @Borrowed Holder) {
    <!UNSUPPORTED_OWNERSHIP!>Pack(value, Element(keep(holder, value)))<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>alongsideSpread<!>(value: @Unique Element, holder: @Unique @Borrowed Holder, rest: Array<Any>) {
    <!UNSUPPORTED_OWNERSHIP!>arrayOf<Any>(value, *rest, keep(holder, value))<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>listFactory<!>(value: @Unique Element, holder: @Unique @Borrowed Holder) {
    <!UNSUPPORTED_OWNERSHIP!>listOf<Any>(value, keep(holder, value))<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inlineVararg<!>(value: @Unique Element, holder: @Unique @Borrowed Holder) {
    <!UNSUPPORTED_OWNERSHIP!>acceptInline(value, tag = keep(holder, value)) {}<!>
}

fun <!VIPER_TEXT!>independentElement<!>(value: @Unique Element, other: @Unique Element, holder: @Unique @Borrowed Holder) {
    arrayOf<Any>(value, keep(holder, other))
}
