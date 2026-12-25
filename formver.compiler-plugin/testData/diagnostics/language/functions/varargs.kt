// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>count<!>(vararg xs: Int): Int {
    postconditions<Int> { it == xs.size }
    return xs.size
}

fun <!VIPER_TEXT!>countChars<!>(vararg cs: Char): Int {
    postconditions<Int> { it == cs.size }
    return cs.size
}

fun <T> <!VIPER_TEXT!>countAll<!>(prefix: Int, vararg xs: T): Int {
    preconditions { prefix >= 0 && prefix < 100 && xs.size < 100 }
    postconditions<Int> { it == prefix + xs.size }
    return prefix + xs.size
}

fun <!VIPER_TEXT!>flags<!>(vararg bs: Boolean) {}

fun <!VIPER_TEXT!>elements<!>() {
    val three = count(1, 2, 3)
    val none = count()
    val chars = countChars('a', 'b')
    val strings = countAll(1, "a", "b")
    val omitted = countAll<String>(2)
    flags(true, false)
    verify(three == 3, none == 0, chars == 2, strings == 3, omitted == 2)
}

fun <!VIPER_TEXT!>spreadCopies<!>(a: @Unique IntArray) {
    preconditions { a.size == 2 }
    a[0] = 5
    val whole = count(*a)
    val mixed = count(1, *a, 2, *a)
    verify(whole == 2, mixed == 6, a[0] == 5)
}

fun <!VIPER_TEXT!>genericSpreadCopies<!>(a: @Unique Array<String?>) {
    preconditions { a.size == 1 }
    a[0] = "x"
    val copied = countAll(0, *a)
    verify(copied == 1, a[0] == "x")
}

fun <!VIPER_TEXT!>factorySizes<!>(x: String, a: IntArray) {
    val generic = arrayOf(x)
    val empty = arrayOf<String>()
    val primitive = intArrayOf(1, 2)
    val spread = intArrayOf(0, *a)
    verify(generic.size == 1, empty.size == 0, primitive.size == 2, spread.size == a.size + 1)
}

fun <!VIPER_TEXT!>nullSpreads<!>(ints: java.util.concurrent.atomic.AtomicReference<IntArray>, strings: java.util.concurrent.atomic.AtomicReference<Array<String>>) {
    val xs = <!OPAQUE_CALL!>ints.get()<!>
    val primitive = count(1, *xs)
    verify(xs != null, primitive == xs.size + 1)
    val ys = <!OPAQUE_CALL!>strings.get()<!>
    val mixed = arrayOf("a", *ys).size
    verify(if (ys == null) mixed == 1 else mixed == ys.size + 1)
    arrayOf(*ys)
    verify(ys != null)
}

open <!VIPER_TEXT!>class Bag<!>(vararg xs: Int) {
    val n: Int = xs.size
}

<!VIPER_TEXT!>class EmptyBag<!> : Bag()

<!VIPER_TEXT!>class PairBag<!> : Bag(1, 2)

fun <!VIPER_TEXT!>constructed<!>(a: IntArray) {
    Bag(1, *a)
}

fun <!VIPER_TEXT!>writeFirst<!>(a: IntArray): Int {
    preconditions { a.size == 1 }
    postconditions<Int> { a.size == 1 && a[0] == 9 }
    a[0] = 9
    return 1
}

fun <!VIPER_TEXT!>writtenAfterSpread<!>(a: IntArray) {
    preconditions { a.size == 1 && a[0] == 0 }
    val b = intArrayOf(*a, writeFirst(a))
    verify(b[0] == 9)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b[0] == 0<!>)
}

fun <!VIPER_TEXT!>ownedWrittenAfterSpread<!>(a: @Unique IntArray) {
    preconditions { a.size == 1 && a[0] == 0 }
    val b = intArrayOf(*a, run { a[0] = 9; 1 })
    verify(b[0] == 9)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b[0] == 0<!>)
}

fun <!VIPER_TEXT!>ownedReplacedAfterSpread<!>() {
    var a: @Unique IntArray = IntArray(1)
    val b = intArrayOf(*a, run { a = IntArray(1) { 5 }; 1 })
    verify(b.size == 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b[0] == 5<!>)
}

fun <!VIPER_TEXT!>consume<!>(a: @Unique IntArray): Int = 1

fun <!VIPER_TEXT!>ownedMovedAfterSpread<!>(a: @Unique IntArray) {
    preconditions { a.size == 1 && a[0] == 0 }
    val b = intArrayOf(*a, consume(a))
    verify(b.size == 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b[0] == 0<!>)
}
