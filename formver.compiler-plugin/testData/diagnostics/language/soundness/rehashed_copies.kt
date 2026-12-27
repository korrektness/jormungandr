// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Cell<!>(var value: Int)
data <!VIPER_TEXT!>class Point<!>(val x: Int, val name: String)
<!VIPER_TEXT!>enum class Color<!> { RED, GREEN }
<!VIPER_TEXT!>class EqualToAll<!> {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = true
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 7
}

fun <!VIPER_TEXT!>emptySetFor<!>(index: Int): @Unique Set<Int> = mutableSetOf<Int>()

fun <!VIPER_TEXT!>evaluateReceiverOnce<!>() {
    var calls = 0
    emptySetFor(calls++) + 2
    verify(calls == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>calls == 2<!>)
}

fun <!VIPER_TEXT!>addChangedCell<!>() {
    val a = Cell(1)
    val b = Cell(2)
    val cells = mutableSetOf<Cell>()
    cells.add(a)
    cells.add(b)
    val before = cells.size
    <!UNTRACKED_WRITE!>b.value = 1<!>
    val copy = cells + a
    verify(copy.size > 0)
    verify(copy.size.toLong() <= before.toLong() + 1L)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy.size >= before<!>)
}

fun <!VIPER_TEXT!>removeFromChangedCells<!>() {
    val a = Cell(1)
    val b = Cell(2)
    val c = Cell(3)
    val cells = mutableSetOf<Cell>()
    cells.add(a)
    cells.add(b)
    cells.add(c)
    val before = cells.size
    <!UNTRACKED_WRITE!>b.value = 1<!>
    <!UNTRACKED_WRITE!>c.value = 1<!>
    val copy = cells - Cell(7)
    verify(copy.size <= before)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy.size.toLong() + 1L >= before.toLong()<!>)
}

fun <!VIPER_TEXT!>mapChangedKeys<!>() {
    val a = Cell(1)
    val b = Cell(2)
    val counts = mutableMapOf<Cell, Int>()
    counts.put(a, 1)
    counts.put(b, 2)
    val before = counts.size
    <!UNTRACKED_WRITE!>b.value = 1<!>
    val copy = counts.mapValues { 0 }
    verify(copy.size <= before)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy.size == before<!>)
}

fun <!VIPER_TEXT!>immutableCells<!>(cells: @Immutable Set<Cell>, cell: Cell) {
    val copy = cells + cell
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy.size >= cells.size<!>)
}

fun <!VIPER_TEXT!>immutableCellKeys<!>(counts: @Immutable Map<Cell, Int>) {
    val copy = counts.mapValues { 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy.size == counts.size<!>)
}

fun <T> <!VIPER_TEXT!>anyElements<!>(values: @Unique @Borrowed Set<T>, value: T) {
    val before = values.size
    val copy = values + value
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy.size >= before<!>)
}

fun <!VIPER_TEXT!>removesAnotherElement<!>() {
    val values = mutableSetOf<Any>()
    values.add(EqualToAll())
    values.add("a")
    val copy = values - "a"
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!copy.contains("a")<!>)
}

fun <!VIPER_TEXT!>removesAbsentElement<!>(values: @Unique @Borrowed Set<Any>) {
    if (values.size != 1 || values.contains("a")) return
    val copy = values - "a"
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copy.size == 1<!>)
}

fun <!VIPER_TEXT!>intAdded<!>(values: @Unique @Borrowed Set<Int>, value: Int) {
    val before = values.size
    val had = values.contains(value)
    val more = values + value
    verify(more.size.toLong() == before.toLong() + if (had) 0L else 1L)
    verify(iterationSequence(more).take(before) == iterationSequence(values))
    refute(false)
}

fun <!VIPER_TEXT!>intRemoved<!>(values: @Unique @Borrowed Set<Int>, value: Int, other: Int) {
    val before = values.size
    val had = values.contains(value)
    val hadOther = values.contains(other)
    val fewer = values - value
    verify(fewer.size.toLong() == before.toLong() - if (had) 1L else 0L)
    verify(!fewer.contains(value))
    if (other != value) verify(fewer.contains(other) == hadOther)
    refute(false)
}

fun <!VIPER_TEXT!>points<!>(values: @Unique @Borrowed Set<Point>, value: Point, colors: @Immutable Set<Color?>) {
    val before = values.size
    val copy = values + value
    verify(copy.size >= before)
    val rest = colors - Color.RED
    verify(rest.size.toLong() + 1L >= colors.size.toLong())
    refute(false)
}

fun <!VIPER_TEXT!>keys<!>(names: @Unique @Borrowed Map<String, Int>, points: @Immutable Map<Point, Int>) {
    val before = names.size
    val copy = names.mapValues { 0 }
    verify(copy.size == before)
    val pointCopy = points.mapValues { 0 }
    verify(pointCopy.size == points.size)
    refute(false)
}

fun <!VIPER_TEXT!>doubles<!>(values: @Unique @Borrowed MutableSet<Double>, value: Double) {
    val before = values.size
    val copy = values + value
    verify(copy.size >= before && copy.contains(value))
    values.add(value)
    verify(values.contains(value))
    refute(false)
}

fun <!VIPER_TEXT!>signedZeros<!>(values: @Unique @Borrowed Set<Double>, a: Double, b: Double) {
    if (a == b && values.contains(a)) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>values.contains(b)<!>)
}
