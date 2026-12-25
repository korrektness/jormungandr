// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Node<!>(var bits: Int, var cells: Array<Any?>) {
    init { require(bits == 0 || cells.size == bits.countOneBits()) }
    @Law @Pure fun sized(): Boolean = bits == 0 || cells.size == bits.countOneBits()

    fun <!VIPER_TEXT!>replace<!>(newBits: Int, newCells: Array<Any?>) {
        preconditions { newBits == 0 || newCells.size == newBits.countOneBits() }
        postconditions<Unit> { bits == newBits && cells === newCells }
        bits = newBits
        cells = newCells
    }

    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>replaceUnchecked<!>(newBits: Int, newCells: Array<Any?>) {
        bits = newBits
        cells = newCells
    }<!>

    fun <!VIPER_TEXT!>clear<!>() {
        bits = 0
    }

    fun <!VIPER_TEXT!>knownSize<!>() {
        verify(bits == 0 || cells.size == bits.countOneBits())
    }
}

<!VIPER_TEXT!>class HighestBits<!>(var long: Long, var int: Int, val limit: Int) {
    init { require(long.countLeadingZeroBits() < limit && int.countLeadingZeroBits() < limit) }
    @Law @Pure fun bounded(): Boolean = long.countLeadingZeroBits() < limit && int.countLeadingZeroBits() < limit

    fun <!VIPER_TEXT!>knownBounds<!>() {
        verify(long.countLeadingZeroBits() < limit, int.countLeadingZeroBits() < limit)
    }
}

sealed <!VIPER_TEXT!>class Shape<!>(var width: Int) {
    init { require(width >= 0) }
    @Law @Pure fun wide(): Boolean = width >= 0
}
<!VIPER_TEXT!>class Square<!>(width: Int, var tag: Int) : Shape(width) {
    init { require(tag > 0) }
    @Law @Pure fun tagged(): Boolean = tag > 0
}

fun <!VIPER_TEXT!>widen<!>(shape: Shape, width: Int) {
    preconditions { width >= 0 }
    shape.width = width
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>narrow<!>(shape: Shape) {
    shape.width = -1
}<!>

<!VIPER_TEXT!>class Circle<!>(width: Int) : Shape(width)

fun <!VIPER_TEXT!>retag<!>(square: Square, circle: Circle) {
    square.tag = 1
    widen(circle, 1)
}

fun <!VIPER_TEXT!>readShape<!>(square: Square) {
    verify(square.width >= 0 && square.tag > 0)
}

sealed <!VIPER_TEXT!>class Limited<!>(var count: Int) {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = count >= 0
}
<!VIPER_TEXT!>class Small<!>(count: Int) : Limited(count) {
    init { require(count < 10) }
    @Law @Pure fun small(): Boolean = count < 10
}

fun <!VERIFICATION_SKIPPED!>breakSubclassLaw<!>(limited: Limited) {
    <!UNSUPPORTED_FEATURE!>limited.count = 100<!>
}

fun <!VIPER_TEXT!>readSubclassLaw<!>(small: Small) {
    verify(small.count >= 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>small.count < 10<!>)
}

open <!VIPER_TEXT!>class Open<!>(var count: Int) {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = count >= 0
}

fun <!VERIFICATION_SKIPPED!>writeOpen<!>(open: Open) {
    <!UNSUPPORTED_FEATURE!>open.count = 1<!>
}

sealed <!VIPER_TEXT!>class SealedParent<!>(var count: Int) {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = count >= 0
}
open <!VIPER_TEXT!>class OpenChild<!>(count: Int) : SealedParent(count)

fun <!VERIFICATION_SKIPPED!>writeSealedWithOpenChild<!>(parent: SealedParent) {
    <!UNSUPPORTED_FEATURE!>parent.count = 1<!>
}

<!VIPER_TEXT!>class Marked<!>(@LawBound var count: Int) {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = count >= 0
}

fun <!VERIFICATION_SKIPPED!>writeMarked<!>(marked: Marked) {
    <!UNSUPPORTED_FEATURE!>marked.count = 1<!>
}

sealed <!VERIFICATION_SKIPPED!>class Exposing<!> {
    init { check() }
    fun <!VIPER_TEXT!>check<!>() {
        if (this is Late) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>late > 0<!>)
    }
}
<!INVALID_LAW!>class Late(var late: Int) : Exposing() {
    init { require(late > 0) }
    @Law @Pure fun positive(): Boolean = late > 0
}<!>

fun <!VERIFICATION_SKIPPED!>writeLate<!>(l: Late) {
    <!UNSUPPORTED_FEATURE!>l.late = 1<!>
}

<!VIPER_TEXT!>class Building<!>(var low: Int, var high: Int, value: Int) {
    init {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>low <= high<!>)
        require(low <= high)
    }
    @Law @Pure fun ordered(): Boolean = low <= high
}

<!VIPER_TEXT!>class VolatileLaw<!>(@Volatile var count: Int) {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = <!INVALID_LAW!>count<!> >= 0
}

<!VIPER_TEXT!>class SynchronizedLaw<!>(@get:Synchronized @set:Synchronized var count: Int) {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = <!INVALID_LAW!>count<!> >= 0
}

<!VIPER_TEXT!>class Child<!>(var count: Int)
<!VIPER_TEXT!>class ProtectedChild<!>(@LawBound var count: Int)

@Pure fun <!VIPER_TEXT!>countOf<!>(child: @Unique @Borrowed Child): Int = child.count
@Pure fun <!VIPER_TEXT!>protectedCountOf<!>(child: @Unique @Borrowed ProtectedChild): Int = child.count

<!VIPER_TEXT!>class ChildLaw<!>(val child: @Unique Child) {
    init { require(countOf(child) >= 0) }
    @Law @Pure @Unique fun counted(): Boolean = <!INVALID_LAW!>countOf(child)<!> >= 0
}

<!VIPER_TEXT!>class ProtectedChildLaw<!>(val child: @Unique ProtectedChild) {
    init { require(protectedCountOf(child) >= 0) }
    @Law @Pure @Unique fun counted(): Boolean = protectedCountOf(child) >= 0
}

fun <!VERIFICATION_SKIPPED!>writeProtectedChild<!>(owner: @Borrowed ProtectedChildLaw) {
    <!UNSUPPORTED_FEATURE!>owner.child.count = -1<!>
}
