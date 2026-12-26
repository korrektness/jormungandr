// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Holder<!>(var items: Array<Any?>, var n: Int, @Volatile var flag: Boolean)

<!VIPER_TEXT!>class Buffer<!>(val data: @Unique IntArray)

fun <!VIPER_TEXT!>swap<!>(a: Array<Any?>, i: Int, j: Int) {
    preconditions { 0 <= i && i < a.size; 0 <= j && j < a.size }
    postconditions<Unit> {
        a[i] === old(a[j])
        a[j] === old(a[i])
        forAll<Int> { (0 <= it && it < a.size && it != i && it != j) implies (a[it] === old(a[it])) }
    }
    val saved = a[i]
    a[i] = a[j]
    a[j] = saved
}

fun <!VIPER_TEXT!>callerOfSwap<!>(a: Array<Any?>) {
    preconditions { a.size == 3; a[2] == null }
    swap(a, 0, 1)
    verify(a[2] == null)
    swap(a, 1, 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[2] == null<!>)
}

fun <!VIPER_TEXT!>distinctArrays<!>(a: IntArray, b: IntArray, i: Int) {
    preconditions { a !== b; 0 <= i && i < a.size; b.size > 0 }
    postconditions<Unit> { a[i] == 7; b[0] == old(b[0]) }
    a[i] = 7
}

fun <!VIPER_TEXT!>aliasedArrays<!>(a: IntArray, b: IntArray) {
    preconditions { a.size == 1; b.size == 1; b[0] == 1 }
    a[0] = 7
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b[0] == 1<!>)
}

fun <!VIPER_TEXT!>distinctClasses<!>(a: IntArray, b: LongArray) {
    preconditions { a.size == 1; b.size == 1; b[0] == 3L }
    a[0] = 1
    verify(b[0] == 3L)
}

fun <!VIPER_TEXT!>aliasThroughAny<!>(a: Array<Any?>, x: Any) {
    preconditions { a.size == 1; a[0] === x }
    val b: Any = a
    if (b is Array<*> && b.size == 1) (b <!UNCHECKED_CAST!>as Array<Any?><!>)[0] = null
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] === x<!>)
}

fun <!VIPER_TEXT!>fillLoop<!>(a: ByteArray) {
    postconditions<Unit> { forAll<Int> { (0 <= it && it < a.size) implies (a[it].toInt() == 0) } }
    var i = 0
    while (i < a.size) {
        loopInvariants {
            0 <= i && i <= a.size
            forAll<Int> { (0 <= it && it < i) implies (a[it].toInt() == 0) }
        }
        a[i] = 0
        i = i + 1
    }
}

fun <!VIPER_TEXT!>loopWithoutInvariant<!>(a: IntArray) {
    preconditions { a.size == 1; a[0] == 5 }
    var i = 0
    while (i < 3) {
        i = i + 1
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == 5<!>)
}

fun <!VIPER_TEXT!>unknownCall<!>(a: IntArray, f: () -> Unit) {
    preconditions { a.size == 1; a[0] == 5 }
    f()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == 5<!>)
}

fun <!VIPER_TEXT!>unknownEquals<!>(a: Array<Any?>, x: Any) {
    preconditions { a.size == 1; a[0] == null }
    if (x == a) return
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == null<!>)
}

fun <!VIPER_TEXT!>volatileRead<!>(h: Holder, a: IntArray) {
    preconditions { a.size == 1; a[0] == 5 }
    if (h.flag) return
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == 5<!>)
}

fun <!VIPER_TEXT!>caughtException<!>(a: IntArray, f: () -> Unit) {
    preconditions { a.size == 1 }
    try {
        a[0] = 6
        f()
    } catch (e: Exception) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == 6<!>)
    }
}

fun <!VIPER_TEXT!>replacedArray<!>(h: Holder) {
    preconditions { h.items.size == 1; h.n == 1 }
    h.items[0] = null
    verify(h.items[0] == null, h.n == 1)
    val before = h.items
    h.items = arrayOfNulls<Any?>(1)
    verify(before[0] == null)
    verify(h.items[0] == null)
}

fun <!VIPER_TEXT!>nestedArrays<!>(grid: Array<IntArray>) {
    preconditions { grid.size == 1; grid[0].size == 1 }
    postconditions<Unit> { grid[0].size == 1 && grid[0][0] == 4 }
    grid[0][0] = 4
}

fun <!VIPER_TEXT!>writePastEnd<!>(a: IntArray) {
    <!POSSIBLE_INDEX_OUT_OF_BOUND!>a[a.size] = 0<!>
}

fun <!VIPER_TEXT!>makePair<!>(first: Any?): Array<Any?> {
    postconditions<Array<Any?>> { it.size == 2 && it[0] === first && it[1] == null }
    val pair: @Unique Array<Any?> = arrayOfNulls<Any?>(2)
    pair[0] = first
    return pair
}

fun <!VIPER_TEXT!>setFirst<!>(a: @Borrowed IntArray, v: Int) {
    preconditions { a.size == 2; a[1] == 3 }
    postconditions<Unit> { a[0] == v; a[1] == old(a[1]) }
    a[0] = v
}

fun <!VIPER_TEXT!>lendTwice<!>() {
    val a: @Unique IntArray = IntArray(2)
    a[1] = 3
    setFirst(a, 9)
    verify(a[0] == 9, a[1] == 3)
    a[0] = 1
    setFirst(a, 8)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a[0] == 9<!>)
}

fun <!VIPER_TEXT!>lendWithoutContents<!>() {
    val a: @Unique IntArray = IntArray(2)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>setFirst(a, 9)<!>
}

fun <!VIPER_TEXT!>writeAfterLoan<!>(a: @Unique IntArray) {
    preconditions { a.size == 2; a[1] == 3 }
    setFirst(a, 1)
    a[0] = 2
    val shared: IntArray = a
    verify(shared[0] == 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shared[0] == 1<!>)
}

fun <!VIPER_TEXT!>nullableToShared<!>(a: @Unique IntArray?) {
    preconditions { a == null || (a.size == 1 && a[0] == 6) }
    val shared: IntArray? = a
    if (shared != null) verify(shared[0] == 6)
}

fun <!VIPER_TEXT!>shareOwner<!>(b: @Unique Buffer) {
    preconditions { b.data.size == 1; b.data[0] == 5 }
    val shared: Buffer = b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shared.data[0] == 5<!>)
}

fun <!VIPER_TEXT!>mayReadOwned<!>(c: Boolean, a: @Unique IntArray, b: IntArray) {
    preconditions { a.size == 1; b.size == 1; b[0] == 1 }
    val x = (if (c) a else b)[0]
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x == 1<!>)
}

fun <!VIPER_TEXT!>firstArgument<!>(vararg xs: Int): Int {
    preconditions { xs.size > 0; xs[0] > 2 }
    postconditions<Int> { it == old(xs[0]) }
    return xs[0]
}

fun <!VIPER_TEXT!>passArguments<!>(a: IntArray) {
    preconditions { a.size == 1; a[0] == 5 }
    val single = firstArgument(3, 4)
    verify(single == 3)
}

fun <!VIPER_TEXT!>spreadArgument<!>(a: IntArray) {
    preconditions { a.size == 1; a[0] == 5 }
    val spread = firstArgument(*a)
    verify(spread == 5)
}

fun <!VIPER_TEXT!>passTooSmall<!>() {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>firstArgument(2)<!>
}

@Pure
fun <!VERIFICATION_SKIPPED!>pureRead<!>(a: IntArray): Int {
    preconditions { a.size > 0 }
    return <!UNSUPPORTED_OWNERSHIP!>a[0]<!>
}

@Synchronized
fun <!VERIFICATION_SKIPPED!>synchronizedContract<!>(a: IntArray) {
    preconditions { a.size > 0 && <!UNSUPPORTED_OWNERSHIP!>a[0]<!> == 1 }
}

fun <!VERIFICATION_SKIPPED!>quantifiedArrays<!>() {
    preconditions { forAll<IntArray> { (it.size > 0) implies (<!UNSUPPORTED_OWNERSHIP!>it[0]<!> == 0) } }
}

fun <!VERIFICATION_SKIPPED!>conditionalInContract<!>(c: Boolean, a: IntArray, b: IntArray) {
    preconditions { a.size == 1 && b.size == 1 && <!UNSUPPORTED_OWNERSHIP!>(if (c) a else b)[0]<!> == 0 }
}

<!VIPER_TEXT!>class Cell<!>(var n: Int)

fun <!VIPER_TEXT!>makeCell<!>(): @Unique Cell = Cell(1)

fun <!VIPER_TEXT!>storedLocalIsShared<!>(a: Array<Cell>) {
    preconditions { a.size == 1 }
    val c = makeCell()
    a[0] = c
    a[0].n = 2
    verify(c.n == 2)
}

fun <!VIPER_TEXT!>storedLocalForgets<!>(a: Array<Cell>) {
    preconditions { a.size == 1 }
    val c = makeCell()
    c.n = 1
    a[0] = c
    a[0].n = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>filledLocalForgets<!>(a: Array<Cell>) {
    preconditions { a.size == 1 }
    val c = makeCell()
    c.n = 1
    a.fill(c)
    a[0].n = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}
