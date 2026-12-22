// DIAGNOSTIC_KINDS
// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Slot<!>(var value: Int)

open <!VIPER_TEXT!>class Signal<!><T>(var payload: T) {
    @Volatile
    var flag: Int = 0
}

<!VIPER_TEXT!>class TextSignal<!> : Signal<String>("")

<!VIPER_TEXT!>class Host<!><T>(var payload: T) {
    inner <!VIPER_TEXT!>class Door<!> {
        @Volatile
        var flag: Int = 0
    }
}

fun <!VIPER_TEXT!>readInstantiated<!>(slot: Slot, signal: Signal<Int>) {
    slot.value = 1
    val read = signal.flag
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>writeInstantiated<!>(slot: Slot, signal: Signal<Int>) {
    slot.value = 1
    signal.flag = 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>readSubclass<!>(slot: Slot, signal: TextSignal) {
    slot.value = 1
    val read = signal.flag
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>readInner<!>(slot: Slot, door: Host<Int>.Door) {
    slot.value = 1
    val read = door.flag
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>volatileValue<!>(signal: Signal<Int>) {
    signal.flag = 1
    val read = signal.flag
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>read == 1<!>)
}

fun <!VIPER_TEXT!>handshake<!>(slot: Slot, ask: Signal<Int>, done: Signal<Int>) {
    slot.value = 1
    ask.flag = 1
    while (done.flag == 0) {
        loopInvariants { <!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!> }
    }
    verify(slot.value == 1)
}

fun <!VIPER_TEXT!>ordinaryPropertyKeeps<!>(slot: Slot, signal: Signal<Int>) {
    slot.value = 1
    signal.payload = 2
    val read = signal.payload
    verify(slot.value == 1, read == 2)
    refute(false)
}
