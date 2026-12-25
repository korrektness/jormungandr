// DIAGNOSTIC_KINDS
// WITH_STDLIB
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

fun <!VIPER_TEXT!>arrayIterators<!>(c: Cell, texts: Array<String>, numbers: IntArray) {
    c.n = 1
    val text = <!OPAQUE_CALL!>texts.iterator()<!>
    verify(c.n == 1)
    if (<!UNCHECKED_LIBRARY_CALL!>text.hasNext()<!>) {
        <!UNCHECKED_LIBRARY_CALL!>text.next()<!>
        verify(c.n == 1)
    }
    val number = <!OPAQUE_CALL!>numbers.iterator()<!>
    <!UNCHECKED_LIBRARY_CALL!>number.hasNext()<!>
    verify(c.n == 1)
    refute(false)
}

fun <!VIPER_TEXT!>ownedList<!>(c: Cell, text: String) {
    c.n = 1
    val list = mutableListOf<String>()
    list.add(text)
    verify(!list.isEmpty())
    verify(c.n == 1)
    val iterator = <!OPAQUE_CALL!>list.iterator()<!>
    verify(c.n == 1)
    if (<!UNCHECKED_LIBRARY_CALL!>iterator.hasNext()<!>) <!UNCHECKED_LIBRARY_CALL!>iterator.next()<!>
    verify(c.n == 1)
    refute(false)
}

fun <!VIPER_TEXT!>ownedListIterator<!>(c: Cell, text: String) {
    val list = mutableListOf<String>()
    c.n = 1
    val iterator = <!OPAQUE_CALL!>list.listIterator()<!>
    <!OPAQUE_CALL!>iterator.previousIndex()<!>
    <!OPAQUE_CALL!>iterator.hasNext()<!>
    <!OPAQUE_CALL!>iterator.add(text)<!>
    verify(c.n == 1)
}

fun <!VIPER_TEXT!>keep<!>(list: MutableList<String>) {}

fun <!VIPER_TEXT!>escapedList<!>(c: Cell, text: String) {
    val list = mutableListOf<String>()
    keep(list)
    c.n = 1
    <!UNCHECKED_LIBRARY_CALL!>list.add(text)<!>
    <!UNCHECKED_LIBRARY_CALL!>list.isEmpty()<!>
    <!UNCHECKED_LIBRARY_CALL!>list.size<!>
    verify(c.n == 1)
}

fun <!VIPER_TEXT!>collects<!>(c: Cell, cells: Array<Cell>) {
    val list = mutableListOf<Cell>()
    val iterator = <!OPAQUE_CALL!>cells.iterator()<!>
    c.n = 1
    while (<!UNCHECKED_LIBRARY_CALL!>iterator.hasNext()<!>) {
        loopInvariants { c.n == 1 }
        list.add(<!UNCHECKED_LIBRARY_CALL!>iterator.next()<!>)
        refute(false)
    }
    verify(c.n == 1)
}

<!VIPER_TEXT!>class Texts<!>(private val c: Cell) {
    private val list = mutableListOf<String>()

    fun <!VIPER_TEXT!>append<!>(text: String) {
        c.n = 1
        <!UNCHECKED_LIBRARY_CALL!>list.add(text)<!>
        verify(c.n == 1)
    }
}

<!VIPER_TEXT!>class Writer<!>(private val c: Cell) : Iterator<Int> {
    override fun <!VIPER_TEXT!>hasNext<!>(): Boolean = true
    override fun <!VIPER_TEXT!>next<!>(): Int {
        c.n = 2
        return 0
    }
}

fun <!VIPER_TEXT!>writingIterator<!>(c: Cell) {
    val iterator: Iterator<Int> = Writer(c)
    c.n = 1
    <!UNCHECKED_LIBRARY_CALL!>iterator.next()<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>parameterIterator<!>(c: Cell, iterator: ListIterator<Int>) {
    c.n = 1
    <!OPAQUE_CALL!>iterator.previousIndex()<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>parameterListIterator<!>(c: Cell, list: MutableList<String>) {
    c.n = 1
    val iterator = <!OPAQUE_CALL!>list.iterator()<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
    c.n = 1
    <!UNCHECKED_LIBRARY_CALL!>iterator.hasNext()<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>parameterAdd<!>(c: Cell, list: MutableList<String>, text: String) {
    c.n = 1
    <!UNCHECKED_LIBRARY_CALL!>list.add(text)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>replacedList<!>(c: Cell, other: MutableList<String>, text: String) {
    var list = mutableListOf<String>()
    keep(list)
    list = other
    c.n = 1
    <!UNCHECKED_LIBRARY_CALL!>list.add(text)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>comparesElements<!>(c: Cell, element: Any) {
    val list = mutableListOf<Any>()
    c.n = 1
    list.remove(element)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>setToOne<!>(c: Cell) {
    postconditions<Unit> { c.n == 1 }
    c.n = 1
}

fun <!VIPER_TEXT!>addsOwnedToOwned<!>() {
    val list = mutableListOf<Cell>()
    val c = Cell(0)
    setToOne(c)
    c.n = 2
    list.add(c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

fun <!VIPER_TEXT!>keepCells<!>(list: MutableList<Cell>) {}

fun <!VIPER_TEXT!>addsOwnedToShared<!>() {
    val list = mutableListOf<Cell>()
    keepCells(list)
    val c = Cell(0)
    setToOne(c)
    c.n = 2
    <!UNCHECKED_LIBRARY_CALL!>list.add(c)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
}

<!VIPER_TEXT!>class Range<!>(var low: Int, var high: Int) {
    init { require(low <= high) }
    @Law @Pure fun ordered(): Boolean = low <= high
}

fun <!VIPER_TEXT!>keepsLaw<!>(r: Range, numbers: Array<Int>) {
    val iterator = <!OPAQUE_CALL!>numbers.iterator()<!>
    r.low = 1
    r.high = 2
    <!UNCHECKED_LIBRARY_CALL!>iterator.next()<!>
    verify(r.low == 1 && r.high == 2)
    refute(false)
}

fun <!VIPER_TEXT!>stepsWithBrokenLaw<!>(r: Range, numbers: Array<Int>) {
    val iterator = <!OPAQUE_CALL!>numbers.iterator()<!>
    r.low = 1
    r.high = 0
    <!UNCHECKED_LIBRARY_CALL, VERIFICATION_CONDITION_NOT_ESTABLISHED!>iterator.next()<!>
    r.high = 1
}

fun <!VIPER_TEXT!>setFirst<!>(numbers: IntArray) {
    preconditions { numbers.size > 0 }
    postconditions<Unit> { numbers.size > 0; numbers[0] == 1 }
    numbers[0] = 1
}

fun <!VIPER_TEXT!>iteratesOwnedArray<!>(flag: Boolean) {
    val first = IntArray(1)
    val second = IntArray(1)
    setFirst(first)
    setFirst(second)
    first[0] = 2
    second[0] = 2
    <!OPAQUE_CALL!>(if (flag) first else second).iterator()<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first[0] == 1<!>)
}

fun <!VIPER_TEXT!>collectsChangingNothing<!>(c: Cell, texts: Array<String>) {
    preconditions { c.n == 1 }
    postconditions<Unit> { changes() }
    val list = mutableListOf<String>()
    val iterator = <!OPAQUE_CALL!>texts.iterator()<!>
    while (<!UNCHECKED_LIBRARY_CALL!>iterator.hasNext()<!>) {
        loopInvariants { c.n == 1 }
        list.add(<!UNCHECKED_LIBRARY_CALL!>iterator.next()<!>)
    }
    verify(c.n == 1)
    refute(false)
}

fun <!VIPER_TEXT!>addsToParameterChangingNothing<!>(list: MutableList<String>, text: String) {
    postconditions<Unit> { changes() }
    <!UNCHECKED_LIBRARY_CALL, VERIFICATION_CONDITION_NOT_ESTABLISHED!>list.add(text)<!>
}

fun <!VIPER_TEXT!>catchesChangingNothing<!>(c: Cell, numbers: Array<Int>) {
    preconditions { c.n == 1 }
    postconditions<Unit> { changes() }
    val iterator = <!OPAQUE_CALL!>numbers.iterator()<!>
    try {
        <!UNCHECKED_LIBRARY_CALL!>iterator.next()<!>
    } catch (e: NoSuchElementException) {
        verify(c.n == 1)
        refute(false)
    }
}

<!VIPER_TEXT!>class Cells<!> {
    private val list = mutableListOf<Cell>()

    fun <!VIPER_TEXT!>append<!>() {
        postconditions<Unit> { changes() }
        val c = Cell(0)
        <!UNCHECKED_LIBRARY_CALL!>list.add(c)<!>
        c.n = 2
        verify(c.n == 2)
        refute(false)
    }

    fun <!VIPER_TEXT!>appendInTry<!>() {
        val c = Cell(0)
        setToOne(c)
        c.n = 2
        try {
            <!UNCHECKED_LIBRARY_CALL!>list.add(0, c)<!>
        } catch (e: Exception) {
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.n == 1<!>)
        }
    }
}

@Pure @NeverVerify fun <!VIPER_TEXT!>total<!>(list: MutableList<Int>): Int = list.size

fun <!VIPER_TEXT!>staleTotalOfOwnedList<!>(c: Cell, x: Int) {
    val list = mutableListOf<Int>()
    c.n = 1
    val before = total(list)
    list.add(x)
    verify(c.n == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>total(list) == before<!>)
}

fun <!VIPER_TEXT!>keepNumbers<!>(list: MutableList<Int>) {}

fun <!VIPER_TEXT!>staleTotalOfSharedList<!>(c: Cell, x: Int) {
    val list = mutableListOf<Int>()
    keepNumbers(list)
    c.n = 1
    val before = total(list)
    verify(total(list) == before)
    <!UNCHECKED_LIBRARY_CALL!>list.add(x)<!>
    verify(c.n == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>total(list) == before<!>)
}
