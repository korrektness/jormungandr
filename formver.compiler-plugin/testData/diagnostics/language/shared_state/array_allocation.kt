// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/testData/support/specifications/externalHighestBitSpecs.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class ByteArrayOutput<!>(private var array: ByteArray, private var position: Int) {
    private fun <!VIPER_TEXT!>ensureCapacity<!>(elementsToAppend: Int) {
        preconditions {
            0 <= position && 0 <= elementsToAppend
            position <= 1073741823 - elementsToAppend
        }
        postconditions<Unit> {
            position == old(position)
            position + elementsToAppend <= array.size
        }
        if (position + elementsToAppend <= array.size) {
            return
        }
        val newArray = ByteArray((position + elementsToAppend).takeHighestOneBit() shl 1)
        <!UNTRACKED_WRITE!>array.copyInto(newArray)<!>
        array = newArray
    }

    fun <!VIPER_TEXT!>advances<!>() <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
        preconditions { position < 100 }
        postconditions<Unit> { position == old(position) }
        val scratch = ByteArray(8)
        position += scratch.size
    }<!>
}

<!VIPER_TEXT!>class Cursor<!>(var position: Int)

fun <!VIPER_TEXT!>elementsAcross<!>(values: IntArray) {
    preconditions { values.size > 0 }
    values[0] = 3
    val scratch = IntArray(4)
    verify(values[0] == 3)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>scratch[0] == 3<!>)
}

fun <!VIPER_TEXT!>withoutElementModel<!>(cursor: Cursor) {
    cursor.position = 1
    val flags = BooleanArray(4)
    verify(cursor.position == 1)
}

fun <!VIPER_TEXT!>initializerWrites<!>(cursor: Cursor) {
    cursor.position = 1
    val filled = IntArray(4) { cursor.position = 2; it }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>cursor.position == 1<!>)
}
