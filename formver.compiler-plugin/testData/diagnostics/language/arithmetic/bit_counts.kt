// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

@WrappingIntArithmetic
fun <!VIPER_TEXT!>entryAt<!>(bitmap: Int, mask: Int, entries: IntArray): Int {
    preconditions {
        mask.countOneBits() == 1 && bitmap and mask != 0
        entries.size == bitmap.countOneBits()
    }
    return entries[(bitmap and (mask - 1)).countOneBits()]
}

@WrappingIntArithmetic
fun <!VIPER_TEXT!>entryAtUnsetBit<!>(bitmap: Int, mask: Int, entries: IntArray): Int {
    preconditions {
        mask.countOneBits() == 1
        entries.size == bitmap.countOneBits()
    }
    return <!POSSIBLE_INDEX_OUT_OF_BOUND!>entries[(bitmap and (mask - 1)).countOneBits()]<!>
}

@WrappingIntArithmetic
fun <!VIPER_TEXT!>entryAtHash<!>(bitmap: Int, hash: Int, entries: IntArray): Int {
    preconditions { entries.size == bitmap.countOneBits() }
    val mask = 1 shl (hash and 31)
    if (bitmap and mask == 0) return 0
    return entries[((mask - 1) and bitmap).countOneBits()]
}

@WrappingIntArithmetic
fun <!VIPER_TEXT!>entryAtShift<!>(bitmap: Int, s: Int, entries: IntArray): Int {
    preconditions { entries.size == bitmap.countOneBits() }
    if (bitmap and (1 shl s) == 0) return 0
    return entries[(bitmap and ((1 shl s) - 1)).countOneBits()]
}

fun <!VIPER_TEXT!>visitBits<!>(start: Int, entries: IntArray): Int {
    preconditions { entries.size == start.countOneBits() }
    var mask = start
    var index = 0
    var last = 0
    while (mask != 0) {
        loopInvariants {
            index in 0..32
            index + mask.countOneBits() == start.countOneBits()
            start and mask == mask
        }
        val bit = mask.takeLowestOneBit()
        verify(start and bit != 0)
        last = entries[index]
        index++
        mask = mask xor bit
    }
    verify(index == entries.size)
    return last
}

fun <!VIPER_TEXT!>visitTooMany<!>(start: Int, entries: IntArray) {
    preconditions { entries.size == start.countOneBits() }
    var mask = start
    var index = 0
    while (mask != 0) {
        loopInvariants {
            index in 0..32
            index + mask.countOneBits() == start.countOneBits()
        }
        index++
        <!POSSIBLE_INDEX_OUT_OF_BOUND!>entries[index] = 0<!>
        mask = mask xor mask.takeLowestOneBit()
    }
}

fun <!VIPER_TEXT!>counts<!>(x: Int, y: Int) {
    verify(0 <= x.countOneBits() && x.countOneBits() <= 32)
    verify((x.countOneBits() == 0) == (x == 0))
    verify((x and y).countOneBits() <= x.countOneBits() && (x and y).countOneBits() <= y.countOneBits())
    verify(x and y == y and x, x or y == y or x, x xor y == y xor x)
    verify((-1).countOneBits() == 32, 12.takeLowestOneBit() == 4, Int.MIN_VALUE.countOneBits() == 1)
    verify((x and 0xFF).countOneBits() <= x.countOneBits())
}

fun <!VIPER_TEXT!>singleBit<!>(x: Int, m: Int) {
    preconditions { m.countOneBits() == 1 }
    verify(x and m == 0 || x and m == m)
    if (x and m == 0) verify((x or m).countOneBits() == x.countOneBits() + 1)
    else verify((x xor m).countOneBits() == x.countOneBits() - 1)
}

fun <!VIPER_TEXT!>combinedBits<!>(x: Int, y: Int, m: Int) {
    preconditions { m.countOneBits() == 1 }
    verify(((x and y) and m != 0) == (x and m != 0 && y and m != 0))
    verify(((x or y) and m != 0) == (x and m != 0 || y and m != 0))
}

@WrappingIntArithmetic
fun <!VIPER_TEXT!>lowestBit<!>(x: Int) {
    val t = x.takeLowestOneBit()
    verify((t == 0) == (x == 0))
    if (x != 0) verify(t.countOneBits() == 1, x and t == t, x and (t - 1) == 0)
}

fun <!VIPER_TEXT!>wrongCounts<!>(x: Int, m: Int) {
    preconditions { m.countOneBits() == 1 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(x or m).countOneBits() == x.countOneBits() + 1<!>)
}

fun <!VIPER_TEXT!>twoBitsMeet<!>(x: Int, m: Int) {
    preconditions { m.countOneBits() == 2 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x and m == 0 || x and m == m<!>)
}

fun <!VIPER_TEXT!>literalBits<!>() {
    val m = 1 shl 5
    val top = 1 shl 31
    verify(m.countOneBits() == 1, top.countOneBits() == 1)
}

fun <!VIPER_TEXT!>literalTwoBits<!>() {
    val m = 33
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>m.countOneBits() == 1<!>)
}

fun <!VIPER_TEXT!>maskedEntry<!>(x: Int, mask: Int, entries: IntArray): Int {
    preconditions { x >= 0 && x < entries.size && mask.countOneBits() == 1 }
    return entries[x and mask]
}

fun <!VIPER_TEXT!>maskedEntryWithoutBound<!>(x: Int, mask: Int, entries: IntArray): Int {
    preconditions { x >= 0 && x <= entries.size && mask.countOneBits() == 1 }
    return <!POSSIBLE_INDEX_OUT_OF_BOUND!>entries[x and mask]<!>
}

fun <!VIPER_TEXT!>bitBounds<!>(x: Int, y: Int) {
    verify(x.countOneBits() >= 0)
    if (x >= 0 && y >= 0) {
        verify((x and y) <= y, x <= (x or y), y <= (x or y))
        verify((x or y).toLong() <= x.toLong() + y, (x xor y).toLong() <= x.toLong() + y, (x xor y) >= 0)
    }
    if (x < 0 && y < 0) verify((x and y) < 0, (x or y) < 0, (x xor y) >= 0)
    if (x < 0 && y >= 0) verify((x or y) < 0, (x xor y) < 0, (x and y) >= 0, (x and y) <= y)
}

@Lemma
fun <!VIPER_TEXT!>containedOperands<!>(x: Int, y: Int, z: Int) {
    preconditions { x and y == y && x and z == z && z.countOneBits() == 1 }
    postconditions<Unit> {
        x and (y or z) == (y or z)
        x and (y xor z) == (y xor z)
    }
}

fun <!VIPER_TEXT!>uncontainedOrOperand<!>(x: Int, y: Int, z: Int) {
    preconditions { x and y == y && z.countOneBits() == 1 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x and (y or z) == (y or z)<!>)
}

fun <!VIPER_TEXT!>uncontainedXorOperand<!>(x: Int, y: Int, z: Int) {
    preconditions { x and y == y && z.countOneBits() == 1 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x and (y xor z) == (y xor z)<!>)
}

fun <!VIPER_TEXT!>leadingZeros<!>(x: Long) {
    val n = x.countLeadingZeroBits()
    verify(0 <= n && n <= 64, (n == 64) == (x == 0L), (n == 0) == (x < 0L))
    if (x > 0L) verify((1L shl (63 - n)) <= x, x - (1L shl (63 - n)) < (1L shl (63 - n)))
    if (128L <= x && x < 16384L) verify(n in 50..56)
}

fun <!VIPER_TEXT!>leadingZerosOfInt<!>(x: Int) {
    val n = x.countLeadingZeroBits()
    verify(0 <= n && n <= 32, (n == 32) == (x == 0), (n == 0) == (x < 0))
    if (x > 0) verify((1 shl (31 - n)) <= x, x - (1 shl (31 - n)) < (1 shl (31 - n)))
}

fun <!VIPER_TEXT!>leadingZerosOfLiterals<!>() {
    verify(0L.countLeadingZeroBits() == 64, (-1L).countLeadingZeroBits() == 0, 128L.countLeadingZeroBits() == 56)
    verify(0.countLeadingZeroBits() == 32, Int.MIN_VALUE.countLeadingZeroBits() == 0, 1.countLeadingZeroBits() == 31)
}

fun <!VIPER_TEXT!>wrongHighestBit<!>(x: Long) {
    preconditions { x > 0L }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(1L shl (63 - x.countLeadingZeroBits())) < x<!>)
}
