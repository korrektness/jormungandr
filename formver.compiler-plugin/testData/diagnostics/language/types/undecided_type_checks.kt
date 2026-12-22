// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Slot<!>(var value: Int)
<!VIPER_TEXT!>class Other<!>(val k: Int)
open <!VIPER_TEXT!>class Base<!>(val k: Int)
<!VIPER_TEXT!>class Derived<!>(k: Int) : Base(k)

inline fun <reified T : Any> <!VIPER_TEXT!>isA<!>(x: Any): Boolean = x is T
inline fun <reified T> <!VIPER_TEXT!>isNullableA<!>(x: Any?): Boolean = x is T
inline fun <reified T : Any> <!VIPER_TEXT!>isOrNull<!>(x: Any?): Boolean = x is T?
inline fun <reified T> <!VIPER_TEXT!>isNotA<!>(x: Any?): Boolean = x !is T
inline fun <reified T : Base> <!VIPER_TEXT!>isBase<!>(x: Any): Boolean = x is T
inline fun <reified T : Any> <!VIPER_TEXT!>safeA<!>(x: Any): T? = x as? T
inline fun <reified T> <!VIPER_TEXT!>safeNonNull<!>(x: Any): T? = x <!UNCHECKED_CAST!>as? (T & Any)<!>
inline fun <reified T : Any> <!VIPER_TEXT!>hardA<!>(x: Any): T = <!THROWS_CONDITION_NOT_ESTABLISHED!>x as T<!>
inline fun <reified T : Base> <!VIPER_TEXT!>hardBase<!>(x: Any): T = <!THROWS_CONDITION_NOT_ESTABLISHED!>x as T<!>

fun <!VIPER_TEXT!>staleIs<!>(a: Any) { val r = isA<Slot>(a); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r<!>) }
fun <!VIPER_TEXT!>staleIsNull<!>() { val r = isNullableA<Slot>(null); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r<!>) }
fun <!VIPER_TEXT!>staleIsOrNull<!>(a: Any?) { val r = isOrNull<Slot>(a); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r<!>) }
fun <!VIPER_TEXT!>staleIsNot<!>(a: Any?) { val r = isNotA<Slot>(a); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!r<!>) }
fun <!VIPER_TEXT!>staleSafeCast<!>(a: Any) { val r = safeA<Slot>(a); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r != null<!>) }
fun <!VIPER_TEXT!>staleSafeNonNull<!>(a: Any) { val r = safeNonNull<Slot>(a); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r != null<!>) }
fun <!VIPER_TEXT!>staleCast<!>(a: Any) {
    throwsOnlyIf { false }
    hardA<Slot>(a)
}
fun <!VIPER_TEXT!>staleBoundCast<!>(a: Base) {
    throwsOnlyIf { false }
    hardBase<Derived>(a)
}
@Suppress("UNCHECKED_CAST")
fun <!VIPER_TEXT!>staleArraySafeCast<!>(a: Array<Int>) { val x: Any = a; val r = x as? Array<String>; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r != null<!>) }
@Suppress("UNCHECKED_CAST")
fun <!VIPER_TEXT!>staleArrayCast<!>(a: Array<Int>) {
    throwsOnlyIf { false }
    val x: Any = a
    <!THROWS_CONDITION_NOT_ESTABLISHED!>x as Array<String><!>
}
inline fun <reified T : Any> <!VERIFICATION_SKIPPED!>checkInSpecification<!>(a: Any) { verify(<!UNSUPPORTED_FEATURE!>a is T<!>) }

fun <!VIPER_TEXT!>boundOfPassed<!>(a: Any) {
    val r = isBase<Derived>(a)
    if (r) verify(a is Base)
}
fun <!VIPER_TEXT!>boundOfFailed<!>(a: Other) {
    val r = isBase<Derived>(a)
    verify(!r)
}
fun <!VIPER_TEXT!>boundOfCast<!>(a: Any) {
    val r = safeA<Slot>(a)
    if (r != null) verify(r === a)
}
fun <!VIPER_TEXT!>failedBoundCast<!>(a: Other): Boolean {
    try { hardBase<Derived>(a) } catch (e: ClassCastException) { return true }
    verify(false)
    return false
}
inline fun <reified T : Any> <!VIPER_TEXT!>staticallyKnown<!>(x: T, y: T?) {
    val r = <!USELESS_IS_CHECK!>x is T<!>
    val q = y <!USELESS_CAST!>as? T<!>
    verify(r, q === y)
}
