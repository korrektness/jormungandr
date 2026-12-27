// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Cell<!>(var value: Int)
data <!VIPER_TEXT!>class Point<!>(val x: Int)

fun <!VIPER_TEXT!>effect<!>() {}

fun <!VIPER_TEXT!>listQuery<!>(cell: Cell, other: Cell) {
    val cells = listOf(cell)
    val before = <!OPAQUE_CALL!>cells.contains(other)<!>
    other.value = 7
    val after = <!OPAQUE_CALL!>cells.contains(other)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before == after<!>)
}

fun <!VIPER_TEXT!>listIndex<!>(cell: Cell, other: Cell) {
    val cells = listOf(cell)
    val before = <!OPAQUE_CALL!>cells.indexOf(other)<!>
    cell.value = 7
    val after = <!OPAQUE_CALL!>cells.indexOf(other)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before == after<!>)
}

fun <!VIPER_TEXT!>mapGet<!>(cells: @Unique @Borrowed Map<Cell, Int>, other: Cell) {
    val before = <!OPAQUE_CALL!>cells[other]<!>
    other.value = 7
    val after = <!OPAQUE_CALL!>cells[other]<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before == after<!>)
}

fun <!VIPER_TEXT!>mapValue<!>(cells: @Unique @Borrowed Map<Int, Cell>, other: Cell) {
    val before = <!OPAQUE_CALL!>cells.containsValue(other)<!>
    other.value = 7
    val after = <!OPAQUE_CALL!>cells.containsValue(other)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before == after<!>)
}

fun <!VIPER_TEXT!>dequeQuery<!>(cells: @Unique @Borrowed ArrayDeque<Cell>, other: Cell) {
    val before = <!OPAQUE_CALL!>cells.contains(other)<!>
    other.value = 7
    val after = <!OPAQUE_CALL!>cells.contains(other)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before == after<!>)
}

fun <T> <!VIPER_TEXT!>genericQuery<!>(cells: @Unique @Borrowed List<T>, other: T) {
    val before = <!OPAQUE_CALL!>cells.contains(other)<!>
    effect()
    val after = <!OPAQUE_CALL!>cells.contains(other)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before == after<!>)
}

fun <!VIPER_TEXT!>changedSetElement<!>(cells: @Unique @Borrowed Set<Cell>) {
    val list = cells.toList()
    if (list.size < 1) return
    val a = list[0]
    a.value = 7
    val found = <!OPAQUE_CALL!>cells.contains(a)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>found<!>)
}

fun <!VIPER_TEXT!>removeTwice<!>(cells: @Unique @Borrowed MutableList<Cell>, other: Cell) {
    val first = cells.remove(other)
    if (first) return
    other.value = 7
    val second = cells.remove(other)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!second<!>)
}

fun <!VIPER_TEXT!>addTwice<!>(cells: @Unique @Borrowed MutableSet<Cell>, other: Cell) {
    cells.add(other)
    other.value = 7
    val again = cells.add(other)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!again<!>)
}

fun <!VIPER_TEXT!>putTwice<!>(cells: @Unique @Borrowed MutableMap<Cell, Int>, other: Cell) {
    cells.put(other, 1)
    other.value = 7
    val previous = cells.put(other, 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>previous == 1<!>)
}

fun <!VIPER_TEXT!>getOrPutTwice<!>(cells: @Unique @Borrowed MutableMap<Cell, Int>, other: Cell) {
    var missed = false
    val first = <!OPAQUE_CALL!>cells.getOrPut(other) { missed = true; 1 }<!>
    if (missed) return
    other.value = 7
    val second = <!OPAQUE_CALL!>cells.getOrPut(other) { 2 }<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
}

fun <!VERIFICATION_SKIPPED!>specifiedSharedQuery<!>(cells: List<Cell>, other: Cell) {
    verify(<!PURITY_VIOLATION, UNCHECKED_LIBRARY_CALL!>cells.contains(other)<!>)
}

fun <!VERIFICATION_SKIPPED!>specifiedQuery<!>(cells: @Unique @Borrowed List<Cell>, other: Cell) {
    verify(<!PURITY_VIOLATION!>cells.contains(other) || !cells.contains(other)<!>)
}

fun <T> <!VERIFICATION_SKIPPED!>relationKept<!>(a: T, b: T) {
    postconditions<Unit> { (<!UNSUPPORTED_FEATURE!>a == b<!>) == old(a == b) }
    effect()
}

fun <!VERIFICATION_SKIPPED!>relationKeptByWrite<!>(a: Cell, b: Cell) {
    postconditions<Unit> { (<!UNSUPPORTED_FEATURE!>a == b<!>) == old(a == b) }
    a.value = 7
}

fun <!VIPER_TEXT!>strings<!>(cells: @Unique @Borrowed List<String>, other: String) {
    val before = cells.contains(other)
    effect()
    verify(before == cells.contains(other))
}

fun <!VIPER_TEXT!>points<!>(cells: @Unique @Borrowed MutableSet<Point>, other: Point) {
    cells.add(other)
    effect()
    val again = cells.add(other)
    verify(!again && cells.contains(other))
}

fun <!VIPER_TEXT!>entryValue<!>(names: @Unique @Borrowed Map<Cell, String>) {
    preconditions { iterationSequence(names).size > 0 }
    verify(names.containsValue(iterationSequence(names)[0].value))
}

<!VIPER_TEXT!>class Digits<!>(private val digit: Int) : AbstractMutableList<Int>() {
    override val size: Int <!VIPER_TEXT!>get<!>() = 1
    override fun <!VIPER_TEXT!>get<!>(index: Int): Int = digit
    override fun <!VIPER_TEXT!>set<!>(index: Int, element: Int): Int = element
    override fun <!VIPER_TEXT!>removeAt<!>(index: Int): Int = index
    override fun <!VIPER_TEXT!>add<!>(index: Int, element: Int) {}
}

fun <!VIPER_TEXT!>inheritedEquals<!>(a: Digits, b: Digits) {
    val equal = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!equal || a === b<!>)
}
