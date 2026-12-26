// DIAGNOSTIC_KINDS
// WITH_STDLIB
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

fun <!VERIFICATION_SKIPPED!>castsView<!>(l: @Unique @Borrowed List<Int>) {
    preconditions { l.size == 2 }
    val v = l.subList(0, 2)
    <!OPAQUE_CALL!>(<!UNSUPPORTED_FEATURE!>v as MutableList<Int><!>).clear()<!>
    verify(l.size == 2)
}

fun <!VERIFICATION_SKIPPED!>smartCastsView<!>(l: @Unique @Borrowed List<Int>) {
    preconditions { l.size == 2 }
    val v = l.subList(0, 2)
    if (v is MutableList<Int>) <!OPAQUE_CALL!><!UNSUPPORTED_FEATURE!>v<!>.clear()<!>
    verify(l.size == 2)
}

fun <!VERIFICATION_SKIPPED!>castsIterator<!>(l: @Unique @Borrowed List<Int>) {
    preconditions { l.size == 2 }
    val it = l.iterator()
    it.next()
    <!OPAQUE_CALL!>(<!UNSUPPORTED_FEATURE!>it as MutableIterator<Int><!>).remove()<!>
    verify(l.size == 2)
}

fun <!VIPER_TEXT!>testsOnly<!>(l: List<Int>): Boolean = l is MutableList<Int>

fun <!VIPER_TEXT!>castsMutable<!>(l: MutableCollection<Int>): MutableList<Int> = l as MutableList<Int>
