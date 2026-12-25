// DIAGNOSTIC_KINDS
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class VarInt<!> {
    companion <!VIPER_TEXT!>object<!> {
        private val LENGTHS = IntArray(65) { (63 - it) / 7 }
    }

    fun <!VIPER_TEXT!>lengthAt<!>(zeros: Int): Int {
        preconditions { 0 <= zeros && zeros <= 64 }
        postconditions<Int> { it == (63 - zeros) / 7 }
        return LENGTHS[zeros]
    }

    fun <!VIPER_TEXT!>groupsAfterFirst<!>(value: Long): Int {
        postconditions<Int> { groups ->
            0 <= groups && groups <= 9
            (value ushr (7 * groups)) in 0L..127L
            groups == 0 || value ushr (7 * groups) != 0L
        }
        return LENGTHS[value.countLeadingZeroBits()]
    }

    fun <!VIPER_TEXT!>wrongGroupsAfterFirst<!>(value: Long): Int {
        postconditions<Int> { groups ->
            0 <= groups && groups <= 9
            groups == 0 || value ushr (7 * groups) != 1L
        }
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return LENGTHS[value.countLeadingZeroBits()]<!>
    }

    fun <!VIPER_TEXT!>pastEnd<!>(): Int = <!POSSIBLE_INDEX_OUT_OF_BOUND!>LENGTHS[65]<!>

    fun <!VIPER_TEXT!>wrongElement<!>() {
        val last = LENGTHS[64]
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>last == 1<!>)
    }
}

<!VIPER_TEXT!>enum class WireType<!>(val typeId: Int) {
    INVALID(-1),
    VARINT(0),
    I32(5);

    companion <!VIPER_TEXT!>object<!> {
        private val byId = Array(8) { typeId -> <!OPAQUE_CALL!><!OPAQUE_CALL!>WireType.entries<!>.find { it.typeId == typeId }<!> ?: INVALID }

        fun <!VIPER_TEXT!>of<!>(value: Int): WireType = byId[value and 0b111]
    }
}

<!VIPER_TEXT!>object Tables<!> {
    private const val COUNT = 4
    private val bytes = ByteArray(COUNT) { if (it < 2) 1 else (it * 3).toByte() }
    private val boxed = Array(COUNT) { it + 10 }
    private val sums = IntArray(COUNT) { bytes[it] + 1 }

    @Pure
    fun <!VIPER_TEXT!>size<!>(): Int = sums.size

    fun <!VIPER_TEXT!>elements<!>(i: Int) {
        preconditions { 0 <= i && i < 4 }
        val byte = bytes[i]
        verify(i >= 2 || byte == 1.toByte())
        verify(boxed[2] == 12)
        verify(size() == 4)
    }

    fun <!VIPER_TEXT!>elementFromOtherArray<!>() {
        val sum = sums[0]
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>sum == 2<!>)
    }
}

<!VIPER_TEXT!>class Counter<!>(var steps: Int)

<!VIPER_TEXT!>object Reached<!> {
    private val table = IntArray(3) { it }

    private fun <!VIPER_TEXT!>after<!>(counter: Counter): Reached {
        postconditions<Reached> { counter.steps == 1 }
        counter.steps = 1
        return this
    }

    private fun <!VIPER_TEXT!>index<!>(counter: Counter): Int {
        preconditions { counter.steps == 1 }
        postconditions<Int> { it == 2 }
        return 2
    }

    fun <!VIPER_TEXT!>receiverFirst<!>(counter: Counter): Int = after(counter).table[index(counter)]
}

<!VIPER_TEXT!>object Written<!> {
    private val table = IntArray(3) { it }

    fun <!VIPER_TEXT!>increment<!>() {
        preconditions { table.size == 3 }
        table[0] += 1
    }

    fun <!VIPER_TEXT!>read<!>() = verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
}

fun <!VIPER_TEXT!>use<!>(array: IntArray) {}

<!VIPER_TEXT!>object Passed<!> {
    private val table = IntArray(3) { it }
    fun <!VIPER_TEXT!>pass<!>() = use(table)
    fun <!VIPER_TEXT!>read<!>() = verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
}

<!VIPER_TEXT!>object Referenced<!> {
    private val table = IntArray(3) { it }
    fun <!VERIFICATION_SKIPPED!>reference<!>() = <!UNSUPPORTED_FEATURE!>Referenced::table<!>
    fun <!VIPER_TEXT!>read<!>() = verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
}

<!VIPER_TEXT!>object Visible<!> {
    val table = IntArray(3) { it }
    fun <!VIPER_TEXT!>read<!>() = verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
}

<!VERIFICATION_SKIPPED!>object ReadByInit<!> {
    init { read() }
    private val table = IntArray(3) { it }
    fun <!VIPER_TEXT!>read<!>() = verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
}

<!VERIFICATION_SKIPPED!>object ReadByEarlierProperty<!> {
    private val first = read()
    private val table = IntArray(3) { it }
    fun <!VIPER_TEXT!>read<!>(): Int {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
        return 0
    }
}

<!VERIFICATION_SKIPPED!>object ReadByLambda<!> {
    private val table: IntArray = IntArray(3) { read() }
    fun <!VIPER_TEXT!>read<!>(): Int {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
        return 0
    }
}

fun <!VIPER_TEXT!>readByEntry<!>(): Int = ReadByEntry.read()

<!VIPER_TEXT!>enum class ReadByEntry<!>(val id: Int) {
    ONLY(readByEntry());

    companion <!VIPER_TEXT!>object<!> {
        private val table = IntArray(3) { it }
        fun <!VIPER_TEXT!>read<!>(): Int {
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
            return 0
        }
    }
}

<!VIPER_TEXT!>enum class Other<!>(val id: Int) {
    ONLY(ReadByOtherEnum.read())
}

<!VIPER_TEXT!>object ReadByOtherEnum<!> {
    private val table = IntArray(3) { <!UNCHECKED_LIBRARY_CALL, UNCHECKED_LIBRARY_CALL!><!OPAQUE_CALL, OPAQUE_CALL!>Other.entries<!>.size<!> }
    fun <!VIPER_TEXT!>read<!>(): Int {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
        return 0
    }
}

open <!VIPER_TEXT!>class Base<!> {
    companion <!VIPER_TEXT!>object<!> {
        val first = ReadBySuperclass.read()
    }
}

<!VIPER_TEXT!>class ReadBySuperclass<!> : Base() {
    companion <!VIPER_TEXT!>object<!> {
        private val table = IntArray(3) { it }
        fun <!VIPER_TEXT!>read<!>(): Int {
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
            return 0
        }
    }
}

<!VIPER_TEXT!>enum class ReadByToString<!> {
    ONLY;

    override fun <!VIPER_TEXT!>toString<!>(): String = <!OPAQUE_CALL!>read().toString()<!>

    companion <!VIPER_TEXT!>object<!> {
        private val names = <!UNCHECKED_LIBRARY_CALL!><!OPAQUE_CALL!>ReadByToString.entries<!>.joinToString()<!>
        private val table = IntArray(3) { it }
        fun <!VIPER_TEXT!>read<!>(): Int {
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
            return 0
        }
    }
}

<!VERIFICATION_SKIPPED!>object ReadByReceiver<!> {
    private const val COUNT = 3
    private val earlier = IntArray(COUNT) { it }
    private val size: Int = self().earlier.size
    private val table = IntArray(COUNT) { it }

    fun <!VIPER_TEXT!>self<!>(): ReadByReceiver {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
        return this
    }
}

<!VERIFICATION_SKIPPED!>object ReadByConstReceiver<!> {
    private const val COUNT = 3
    private val count: Int = self().COUNT
    private val table = IntArray(3) { it }

    fun <!VIPER_TEXT!>self<!>(): ReadByConstReceiver {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>table.size == 3<!>)
        return this
    }
}
