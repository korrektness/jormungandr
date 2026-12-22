// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class ReadCounter<!>(var value: Int)

fun <!VIPER_TEXT!>ownedReads<!>(xs: @Unique @Borrowed List<Int>, counter: ReadCounter): Int {
    counter.value = 1
    val size = xs.size
    val last = xs.lastIndex
    verify(counter.value == 1)
    verify(last == size - 1)
    return last
}

fun <!VIPER_TEXT!>syntheticIterator<!>(xs: List<Int>, counter: ReadCounter) {
    var ran = false
    for (element in <!UNCHECKED_LIBRARY_CALL!>xs<!>) {
        loopInvariants { !ran || counter.value == 0 }
        counter.value = 0
        ran = true
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!ran || counter.value == 0<!>)
}

fun <!VIPER_TEXT!>iteratorBreak<!>(xs: List<Int>, counter: ReadCounter) {
    var breaking = false
    for (element in <!UNCHECKED_LIBRARY_CALL!>xs<!>) {
        loopInvariants { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!breaking || counter.value == 1<!> }
        counter.value = 0
        breaking = true
        break
    }
}

fun <!VERIFICATION_SKIPPED!>invariantReadsElement<!>(xs: List<Int>) {
    for (element in <!UNCHECKED_LIBRARY_CALL!>xs<!>) {
        loopInvariants { <!UNSUPPORTED_FEATURE!>element<!> == 0 }
        verify(element == 0)
    }
}

fun <!VIPER_TEXT!>explicitIterator<!>(xs: List<Int>, counter: ReadCounter) {
    val iterator = <!UNCHECKED_LIBRARY_CALL!>xs.iterator()<!>
    counter.value = 1
    verify(counter.value == 1)
    if (<!UNCHECKED_LIBRARY_CALL!>iterator.hasNext()<!>) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>counter.value == 1<!>)
    }
    counter.value = 1
    <!UNCHECKED_LIBRARY_CALL!>iterator.next()<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>counter.value == 1<!>)
}
