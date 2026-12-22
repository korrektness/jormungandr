// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Account<!>(val owner: String, var balance: Int)

<!VIPER_TEXT!>class Slot<!>(var value: Int)

fun <!VIPER_TEXT!>deposit<!>(account: Account, amount: Int) {
    preconditions {
        0 <= amount
        account.balance <= Int.MAX_VALUE - amount
    }
    postconditions<Unit> { account.balance == old(account.balance) + amount }
    account.balance += amount
}

fun <!VIPER_TEXT!>depositTwice<!>(account: Account) {
    preconditions { account.balance == 5 }
    postconditions<Unit> { account.balance == 12 }
    deposit(account, 3)
    deposit(account, 4)
}

fun <!VIPER_TEXT!>transfer<!>(from: Account, to: Account, amount: Int) {
    preconditions {
        from !== to
        0 <= amount && amount <= from.balance
        to.balance <= Int.MAX_VALUE - amount
    }
    postconditions<Unit> {
        from.balance == old(from.balance) - amount
        to.balance == old(to.balance) + amount
    }
    from.balance -= amount
    to.balance += amount
}

fun <!VIPER_TEXT!>swap<!>(a: Slot, b: Slot) {
    postconditions<Unit> {
        a.value == old(b.value)
        b.value == old(a.value)
    }
    val saved = a.value
    a.value = b.value
    b.value = saved
}

open <!VIPER_TEXT!>class Base<!> {
    var inherited: Int = 0
}

<!VIPER_TEXT!>class Derived<!> : Base()

fun <!VIPER_TEXT!>writeThroughSubclass<!>(derived: Derived) {
    derived.inherited = 7
    val base: Base = derived
    verify(base.inherited == 7)
}

<!VIPER_TEXT!>class Holder<!><T>(var content: T)

fun <!VIPER_TEXT!>genericProperty<!>(holder: Holder<Int>) {
    holder.content = 3
    verify(holder.content == 3)
}

fun <!VIPER_TEXT!>countDown<!>(slot: Slot) {
    preconditions { slot.value >= 0 }
    postconditions<Unit> { slot.value == 0 }
    while (slot.value > 0) {
        loopInvariants { slot.value >= 0 }
        slot.value -= 1
    }
}

fun <!VIPER_TEXT!>valueLibraryCall<!>(slot: Slot, text: String) {
    slot.value = 1
    val shorter = text.length.coerceAtMost(3)
    verify(slot.value == 1)
}

fun <!VIPER_TEXT!>explicitThrowKeepsState<!>(slot: Slot) {
    val failure = IllegalStateException()
    try {
        slot.value = 1
        throw failure
    } catch (e: IllegalStateException) {
        verify(slot.value == 1)
    }
}

fun <!VIPER_TEXT!>freshSlot<!>(): @Unique Slot {
    postconditions<Slot> { r -> r.value == 3 }
    val slot: @Unique Slot = Slot(3)
    return slot
}

fun <!VIPER_TEXT!>freshSlotCaller<!>() {
    val slot: @Unique Slot = freshSlot()
    verify(slot.value == 3)
}

fun <!VIPER_TEXT!>setToOne<!>(slot: Slot): Slot {
    postconditions<Slot> { r -> r.value == 1 }
    slot.value = 1
    return slot
}

fun <!VIPER_TEXT!>uniqueResultCaller<!>(slot: Slot): @Unique Slot {
    val same = setToOne(slot)
    verify(same.value == 1)
    return Slot(0)
}

fun <!VIPER_TEXT!>textMessage<!>(slot: Slot, flag: Boolean) {
    slot.value = 1
    try {
        require(flag) { "text" }
        error("text")
    } catch (e: RuntimeException) {
        verify(slot.value == 1)
    }
}

fun <!VIPER_TEXT!>entryKeyIsFixed<!>(slot: Slot, entry: Map.Entry<Int, Int>) {
    slot.value = 1
    val key = entry.key
    verify(entry.key == key)
}

fun <!VIPER_TEXT!>acrossStoredReads<!>(slot: Slot, pair: Pair<Int, Int>, values: IntArray, list: @Unique @Borrowed MutableList<Int>) {
    slot.value = 2
    val first = <!OPAQUE_CALL!>pair.first<!>
    val size = values.size
    val count = list.size
    verify(slot.value == 2)
}
