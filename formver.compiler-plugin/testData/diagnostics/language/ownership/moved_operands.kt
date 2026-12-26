// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Holder<!>(var cell: @Unique Cell)

<!VIPER_TEXT!>class Owner<!>(var holder: @Unique Holder)

<!VIPER_TEXT!>class ArrayHolder<!>(var data: @Unique IntArray)

<!VIPER_TEXT!>class Reference<!>(val cell: Cell, val value: Int)

fun <!VIPER_TEXT!>set<!>(cell: @Borrowed Cell, value: Int) {
    cell.n = value
}

fun <!VIPER_TEXT!>setBorrowed<!>(cell: @Borrowed Cell, value: Int, spare: Int = 0) {
    cell.n = value
}

fun <!VIPER_TEXT!>setAndReturn<!>(cell: @Unique @Borrowed Cell, value: Int): Int {
    postconditions<Int> { cell.n == value }
    cell.n = value
    return value
}

fun <!VIPER_TEXT!>swap<!>(a: @Unique @Borrowed Holder, b: @Unique @Borrowed Holder): Int {
    postconditions<Int> { b.cell.n == old(a.cell.n) }
    val cell: @Unique Cell = a.cell
    a.cell = b.cell
    b.cell = cell
    return 1
}

fun <!VIPER_TEXT!>store<!>(cell: @Unique Cell, holder: @Unique @Borrowed Holder): Int {
    postconditions<Int> { holder.cell.n == old(cell.n) }
    holder.cell = cell
    return 1
}

fun <!VIPER_TEXT!>take<!>(holder: @Unique @Borrowed Holder): @Unique Cell {
    postconditions<Cell> { it.n == old(holder.cell.n) }
    val cell: @Unique Cell = holder.cell
    holder.cell = Cell(0)
    return cell
}

fun <!VIPER_TEXT!>setNullable<!>(cell: @Borrowed Cell?, value: Int) {
    if (cell != null) cell.n = value
}

fun <!VIPER_TEXT!>count<!>(holder: @Unique @Borrowed Holder): Int = 1

inline fun <!VIPER_TEXT!>runThenSet<!>(cell: Cell, block: () -> Unit) {
    block()
    cell.n = 1
}

fun <!VIPER_TEXT!>movesVariable<!>(cell: @Unique Cell, holder: @Unique Holder) {
    preconditions { cell.n == 4 }
    set(cell, run { holder.cell = cell; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>holder.cell.n == 4<!>)
}

fun <!VIPER_TEXT!>movesOnOneBranch<!>(cell: @Unique Cell, holder: @Unique Holder, move: Boolean) {
    preconditions { cell.n == 4; holder.cell.n == 4 }
    set(cell, if (move) { holder.cell = cell; 1 } else 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>holder.cell.n == 4<!>)
}

fun <!VIPER_TEXT!>replacesProperty<!>(from: @Unique Holder, to: @Unique Holder) {
    preconditions { from.cell.n == 4 }
    setBorrowed(from.cell, run { to.cell = from.cell; from.cell = Cell(0); 1 }, 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>to.cell.n == 4<!>)
}

fun <!VIPER_TEXT!>replacesBeforeDefault<!>(from: @Unique Holder, to: @Unique Holder) {
    preconditions { from.cell.n == 4 }
    setBorrowed(from.cell, run { to.cell = from.cell; from.cell = Cell(0); 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>to.cell.n == 4<!>)
}

fun <!VIPER_TEXT!>movesOwner<!>(holder: @Unique Holder, owner: @Unique Owner) {
    preconditions { holder.cell.n == 4 }
    set(holder.cell, run { owner.holder = holder; 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>owner.holder.cell.n == 4<!>)
}

fun <!VIPER_TEXT!>calleeSwaps<!>(from: @Unique Holder, to: @Unique Holder) {
    preconditions { from.cell.n == 4 }
    set(from.cell, swap(from, to))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>to.cell.n == 4<!>)
}

fun <!VIPER_TEXT!>calleeStores<!>(cell: @Unique Cell, holder: @Unique Holder) {
    preconditions { cell.n == 4 }
    set(cell, store(cell, holder))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>holder.cell.n == 4<!>)
}

fun <!VIPER_TEXT!>calleeReturns<!>(from: @Unique Holder) {
    preconditions { from.cell.n == 4 }
    var taken: @Unique Cell = Cell(0)
    set(from.cell, run { taken = take(from); 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>taken.n == 4<!>)
}

fun <!VIPER_TEXT!>safeCall<!>(from: @Unique Holder?, to: @Unique Holder) {
    preconditions { from != null; from!!.cell.n == 4 }
    setNullable(from?.cell, if (from != null) { to.cell = from.cell; from.cell = Cell(0); 1 } else 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>to.cell.n == 4<!>)
}

fun <!VIPER_TEXT!>functionObject<!>(from: @Unique Holder, to: @Unique Holder, f: (@Borrowed Cell, Int) -> Unit) {
    preconditions { from.cell.n == 4 }
    f(from.cell, run { to.cell = from.cell; from.cell = Cell(0); 1 })
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>to.cell.n == 4<!>)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>assignsProperty<!>(cell: @Unique Cell, holder: @Unique Holder) {
    preconditions { cell.n == 4 }
    <!UNSUPPORTED_OWNERSHIP!>cell.n = run { holder.cell = cell; 1 }<!>
    verify(holder.cell.n == 4)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>assignsElement<!>(array: @Unique IntArray, holder: @Unique ArrayHolder) {
    preconditions { array.size > 0; array[0] == 4 }
    <!UNSUPPORTED_OWNERSHIP!>array[0] += run { holder.data = array; 1 }<!>
    verify(holder.data.size > 0 && holder.data[0] == 4)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>assignsGenericElement<!>(array: @Unique Array<Int>, spare: @Unique Array<Int>) {
    preconditions { array.size > 0; array[0] == 4 }
    var other: @Unique Array<Int> = spare
    <!UNSUPPORTED_OWNERSHIP!>array[0] += run { other = array; 1 }<!>
    verify(other.size > 0 && other[0] == 4)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inlineLambda<!>(from: @Unique Holder, to: @Unique Holder) {
    preconditions { from.cell.n == 4 }
    <!UNSUPPORTED_OWNERSHIP!>runThenSet(from.cell) { to.cell = from.cell; from.cell = Cell(0) }<!>
    verify(to.cell.n == 4)
}

fun <!VIPER_TEXT!>keepsUnrelated<!>(holder: @Unique Holder, other: @Unique Cell, third: @Unique Cell) {
    preconditions { other.n == 4; third.n == 5 }
    setBorrowed(holder.cell, count(holder) + setAndReturn(other, 6), 0)
    verify(other.n == 6, third.n == 5)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptByConstructor<!>(cell: @Unique Cell, holder: @Unique Holder) {
    val reference = <!UNSUPPORTED_OWNERSHIP!>Reference(cell, run { holder.cell = cell; 1 })<!>
    reference.cell.n = 0
    holder.cell.n = 5
    verify(reference.cell.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptAfterReplacement<!>(from: @Unique Holder, to: @Unique Holder) {
    val reference = <!UNSUPPORTED_OWNERSHIP!>Reference(from.cell, run { to.cell = from.cell; from.cell = Cell(0); 1 })<!>
    reference.cell.n = 0
    to.cell.n = 5
    verify(reference.cell.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptAfterSwap<!>(from: @Unique Holder, to: @Unique Holder) {
    val reference = <!UNSUPPORTED_OWNERSHIP!>Reference(from.cell, swap(from, to))<!>
    reference.cell.n = 0
    to.cell.n = 5
    verify(reference.cell.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptOnOneBranch<!>(cell: @Unique Cell, holder: @Unique Holder, move: Boolean) {
    val reference = <!UNSUPPORTED_OWNERSHIP!>Reference(cell, if (move) { holder.cell = cell; 1 } else 1)<!>
    reference.cell.n = 0
    holder.cell.n = 5
    verify(reference.cell.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptByFunctionObject<!>(cell: @Unique Cell, holder: @Unique Holder, keep: (Cell, Int) -> Cell) {
    val kept = <!UNSUPPORTED_OWNERSHIP!>keep(cell, run { holder.cell = cell; 1 })<!>
    kept.n = 0
    holder.cell.n = 5
    verify(kept.n == 0)
}

@Pure
fun <!VIPER_TEXT!>first<!>(cell: Cell, value: Int): Cell = cell

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>returnedByPureFunction<!>(cell: @Unique Cell, holder: @Unique Holder) {
    val alias = <!UNSUPPORTED_OWNERSHIP!>first(cell, run { holder.cell = cell; 1 })<!>
    alias.n = 0
    holder.cell.n = 5
    verify(alias.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptByMap<!>(cell: @Unique Cell, holder: @Unique Holder, map: MutableMap<Cell, Int>) {
    <!UNCHECKED_LIBRARY_CALL, UNSUPPORTED_OWNERSHIP!>map.put(cell, run { holder.cell = cell; 1 })<!>
    holder.cell.n = 5
}

fun <!VIPER_TEXT!>leavesAfterMove<!>(cell: @Unique Cell, holder: @Unique Holder, move: Boolean) {
    preconditions { cell.n == 4 }
    val reference = Reference(cell, if (move) { holder.cell = cell; return } else 1)
    verify(reference.value == 1)
}

fun <!VIPER_TEXT!>movesUnrelated<!>(cell: @Unique Cell, other: @Unique Cell, holder: @Unique Holder) {
    preconditions { other.n == 4 }
    val reference = Reference(cell, run { holder.cell = other; 1 })
    reference.cell.n = 0
    verify(holder.cell.n == 4)
}

@Pure
fun <!VIPER_TEXT!>absent<!>(cell: Cell, value: Int): Int? = null

fun <!VIPER_TEXT!>passedToNullablePureFunction<!>(cell: @Unique Cell, holder: @Unique Holder) {
    val result = absent(cell, run { holder.cell = cell; 1 })
    holder.cell.n = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>holder.cell.n == 0<!>)
}

@Pure
fun <!VIPER_TEXT!>unsignedSize<!>(cell: Cell): UInt = 1u

@Pure
fun <!VIPER_TEXT!>unsignedSizeOfOwned<!>(cell: @Unique @Borrowed Cell): UInt = 1u

fun <!VIPER_TEXT!>keptAcrossUnsignedPureFunctions<!>() {
    val cell: @Unique Cell = Cell(0)
    val size = unsignedSize(cell)
    val ownedSize = unsignedSizeOfOwned(cell)
    cell.n = 5
    verify(cell.n == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>cell.n == 0<!>)
}

<!VIPER_TEXT!>class Grid<!>(val cells: Array<Cell>)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptByPropertyArrayOnOneBranch<!>(grid: Grid, cell: @Unique Cell, holder: @Unique Holder, move: Boolean) {
    preconditions { grid.cells.size > 0; cell.n == 4; holder.cell.n == 4 }
    <!UNSUPPORTED_OWNERSHIP!>grid.cells.set(value = cell, index = if (move) { holder.cell = cell; 0 } else 0)<!>
    grid.cells[0].n = 5
    verify(holder.cell.n == 4)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptByArrayAfterReplacement<!>(array: Array<Any?>, from: @Unique Holder, to: @Unique Holder) {
    preconditions { array.size > 0; from.cell.n == 4 }
    <!UNSUPPORTED_OWNERSHIP!>array.set(value = from.cell, index = run { to.cell = from.cell; from.cell = Cell(0); 0 })<!>
    val stored = array[0]
    if (stored is Cell) stored.n = 5
    verify(to.cell.n == 4)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptByFill<!>(array: Array<Cell>, cell: @Unique Cell, holder: @Unique Holder) {
    preconditions { array.size > 0; cell.n == 4 }
    <!UNSUPPORTED_OWNERSHIP!>array.fill(cell, run { holder.cell = cell; 0 }, array.size)<!>
    array[0].n = 5
    verify(holder.cell.n == 4)
}
