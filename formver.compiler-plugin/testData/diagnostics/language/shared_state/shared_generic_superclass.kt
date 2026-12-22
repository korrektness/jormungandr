// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

open <!VIPER_TEXT!>class Box<!><T>(var item: T, var count: Int)

<!VIPER_TEXT!>class IntBox<!>(start: Int) : Box<Int>(start, 0)

open <!VIPER_TEXT!>class Middle<!><T>(start: T) : Box<T>(start, 0)

<!VIPER_TEXT!>class Bottom<!>(start: Int) : Middle<Int>(start)

fun <!VIPER_TEXT!>writeThroughSubclass<!>(a: Box<Int>, b: IntBox) {
    a.item = 1
    b.item = 2
    verify(b.item == 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.item == 1<!>)
}

fun <!VIPER_TEXT!>writeNonGenericProperty<!>(a: Box<Int>, b: IntBox) {
    a.count = 1
    b.count = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.count == 1<!>)
}

fun <!VIPER_TEXT!>writeThroughTwoLevels<!>(a: Box<Int>, m: Middle<Int>, b: Bottom) {
    a.item = 1
    b.item = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.item == 1<!>)
    m.item = 3
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.item == 2<!>)
}

fun <!VIPER_TEXT!>writeAfterSmartCast<!>(a: Box<Int>) {
    a.item = 1
    if (a is IntBox) {
        a.item = 2
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.item == 1<!>)
}

fun <T : Box<Int>> <!VIPER_TEXT!>writeBesideTypeParameter<!>(a: T, b: IntBox) {
    a.item = 1
    b.item = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.item == 1<!>)
}

fun <!VIPER_TEXT!>incrementThroughSubclass<!>(a: Box<Int>, b: IntBox) {
    a.item = 1
    b.item = 1
    b.item++
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.item == 1<!>)
}

fun <!VIPER_TEXT!>wrongFrame<!>(a: Box<Int>, b: IntBox) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { a.item == old(a.item) }
    b.item = 2
}<!>

fun <!VIPER_TEXT!>setItem<!>(a: @Unique @Borrowed Box<Int>) {
    postconditions<Unit> { a.item == 5 }
    a.item = 5
}

fun <!VIPER_TEXT!>ownedLoanToSuperclass<!>(b: @Unique @Borrowed IntBox) {
    b.item = 1
    setItem(b)
    verify(b.item == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.item == 1<!>)
}

fun <!VIPER_TEXT!>sameObject<!>(b: IntBox) {
    val a: Box<Int> = b
    a.item = 1
    b.item = 2
    a.count = 3
    b.count += 1
    verify(a.item == 2, b.item == 2)
    verify(a.count == 4)
    refute(false)
}

fun <!VIPER_TEXT!>setBoth<!>(a: Box<Int>, b: IntBox) {
    postconditions<Unit> { a.item == 2 && b.item == 2 }
    b.item = 2
    a.item = 2
    refute(false)
}
