// FULL_JDK
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*
import kotlin.reflect.KProperty

<!VIPER_TEXT!>class Positive<!>(val n: Int) {
    operator fun <!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: KProperty<*>): Int {
        postconditions<Int> { it > 0 }
        return if (n > 0) n else 1
    }

    operator fun <!VIPER_TEXT!>setValue<!>(thisRef: Any?, property: KProperty<*>, value: Int) {
        preconditions { value > 0 }
    }
}

<!VERIFICATION_SKIPPED!>class Holder<!> {
    var <!VIPER_TEXT, VIPER_TEXT!>e<!>: Int by <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Positive(2)<!>

    fun <!VIPER_TEXT!>readMember<!>() {
        val v = e
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>v > 1<!>)
    }

    fun <!VIPER_TEXT!>writeMember<!>() {
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>e = 0<!>
    }
}

fun <!VIPER_TEXT!>localDelegate<!>() {
    var x: Int by Positive(4)
    val before = x
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before > 1<!>)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x = 0<!>
}

fun <!VIPER_TEXT!>classOf<!>(a: Any, b: Any) {
    val same = a::class == b::class
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>same<!>)
}

fun <!VIPER_TEXT!>classOfEvaluatesReceiver<!>(s: String?) {
    var reached = false
    try {
        val k = s!!::class
        reached = true
    } catch (e: NullPointerException) {
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>reached<!>)
}

fun <!VIPER_TEXT!>javaFieldWriteIsNotKept<!>(p: java.awt.Point) {
    p.x = 3
    val v = <!OPAQUE_CALL!>p.x<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>v == 3<!>)
}

fun <!VIPER_TEXT!>javaFieldMayThrow<!>(p: java.awt.Point) {
    var reached = false
    try {
        val q = p.location
        q.x = 1
        reached = true
    } catch (e: NullPointerException) {
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>reached<!>)
}

<!VIPER_TEXT!>class Slot<!>(var n: Int)
<!VIPER_TEXT!>class ItemsHolder<!>(var items: IntArray)

<!VIPER_TEXT!>class CountingReads<!>(val reads: Slot, val target: Slot) {
    operator fun <!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: KProperty<*>): Slot {
        preconditions { reads.n < 5 }
        postconditions<Slot> { r -> reads.n == old(reads.n) + 1 && r === target }
        reads.n = reads.n + 1
        return target
    }
}

<!VIPER_TEXT!>class ReplacesItems<!>(val holder: ItemsHolder, val replacement: IntArray) {
    operator fun <!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: KProperty<*>): Int {
        preconditions { replacement.size > 0 }
        postconditions<Int> { r -> holder.items === replacement && replacement[0] == old(replacement[0]) && r == 0 }
        holder.items = replacement
        return 0
    }
}

fun <!VIPER_TEXT!>incrementReadsDelegateOnce<!>(delegate: CountingReads) {
    preconditions { delegate.reads !== delegate.target && delegate.reads.n == 0 }
    val d by delegate
    d.n++
    verify(delegate.reads.n == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>delegate.reads.n == 2<!>)
}

fun <!VIPER_TEXT!>indexReplacesArray<!>(delegate: ReplacesItems) {
    preconditions { delegate.holder.items !== delegate.replacement && delegate.holder.items.size == 1 && delegate.replacement.size == 1 && delegate.replacement[0] == 0 }
    val holder = delegate.holder
    val index by delegate
    holder.items[index] += 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>delegate.replacement[0] == 1<!>)
}
