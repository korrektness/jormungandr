// DIAGNOSTIC_KINDS
// WITH_STDLIB
// BUNDLED_SPECS
// TRUST_REPORT

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Slot<!>(var value: Int)

<!VIPER_TEXT!>class EntryHolder<!>(val entry: Map.Entry<Int, Int>) {
    @Law @Pure @Unique fun positive(): Boolean = <!INVALID_LAW!>entry.value<!> > 0
    @Law @Pure @Unique fun positiveKey(): Boolean = <!INVALID_LAW!>entry.key<!> > 0
}

fun <!VIPER_TEXT!>functionValueMaySet<!>(e: MutableMap.MutableEntry<Int, Int>, g: () -> Unit) {
    val a = e.value
    g()
    val b = e.value
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
}

fun <!VIPER_TEXT!>functionValueMayChangeKey<!>(e: MutableMap.MutableEntry<Int, Int>, g: () -> Unit) {
    val a = e.key
    g()
    val b = e.key
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
}

fun <!VIPER_TEXT!>setValue<!>(e: MutableMap.MutableEntry<Int, Int>) {
    preconditions { e.value == 4 }
    <!OPAQUE_CALL!>e.setValue(5)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>e.value == 4<!>)
}

fun <!VIPER_TEXT!>destructured<!>(e: Map.Entry<Int, Int>, g: () -> Unit) {
    val (_, a) = e
    g()
    val (_, b) = e
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
}

fun <!VIPER_TEXT!>writeBehindGetter<!>(slot: Slot, e: Map.Entry<Int, Int>) {
    preconditions { e.value == 4 }
    slot.value = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>e.value == 4<!>)
}

fun <!VIPER_TEXT!>quietLoop<!>(e: Map.Entry<Int, Int>, n: Int) {
    preconditions { e.value == 4 }
    var i = 0
    while (i < n) {
        loopInvariants { e.value == 4 }
        i = i + 1
        refute(false)
    }
    verify(e.value == 4)
    refute(false)
}

fun <!VIPER_TEXT!>callingLoop<!>(e: Map.Entry<Int, Int>, n: Int, g: () -> Unit) {
    preconditions { e.value == 4 }
    var i = 0
    while (i < n) {
        loopInvariants { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>e.value == 4<!> }
        g()
        i = i + 1
    }
}

fun <!VIPER_TEXT!>ownedMap<!>(m: @Unique @Borrowed Map<Int, Int>, g: () -> Unit) {
    preconditions {
        m.size > 0
        iterationSequence(m)[0].value == 4
    }
    g()
    verify(iterationSequence(m)[0].value == 4)
    verify(m[iterationSequence(m)[0].key] == 4)
    refute(false)
}

fun <!VIPER_TEXT!>immutableMap<!>(m: @Immutable Map<Int, Int>, g: () -> Unit) {
    preconditions {
        m.size > 0
        iterationSequence(m)[0].value == 4
    }
    g()
    verify(iterationSequence(m)[0].value == 4)
    refute(false)
}

fun <!VIPER_TEXT!>entriesOfOwnedMap<!>(m: @Unique @Borrowed Map<Int, Int>, slot: Slot) {
    m.forEach { e ->
        val key = e.key
        val value = e.value
        verify(m[key] == value)
        slot.value = 1
        val again = e.key
        verify(slot.value == 1)
        refute(false)
    }
}

fun <!VIPER_TEXT!>otherEntryInTemplate<!>(m: @Unique @Borrowed Map<Int, Int>, other: Map.Entry<Int, Int>, slot: Slot) {
    m.forEach { e ->
        slot.value = 1
        val key = other.key
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
    }
}

fun <!VIPER_TEXT!>mappedValues<!>(m: @Unique @Borrowed Map<Int, Int>, g: () -> Unit) {
    preconditions {
        m.size > 0
        iterationSequence(m)[0].value == 4
    }
    val values: @Unique List<Int> = m.map { it.value }
    g()
    verify(values[0] == 4)
    refute(false)
}
