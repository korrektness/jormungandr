// DIAGNOSTIC_KINDS
// FULL_JDK
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Slot<!>(var value: Int)

<!VIPER_TEXT!>class Printed<!>(val slot: Slot) {
    override fun <!VIPER_TEXT!>toString<!>(): String {
        slot.value = 9
        return "printed"
    }
}

fun <!VIPER_TEXT!>offByOne<!>(slot: Slot, amount: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { 0 <= amount && slot.value <= 100 && amount <= 100 }
    postconditions<Unit> { slot.value == old(slot.value) + amount }
    slot.value += amount + 1
}<!>

fun <!VIPER_TEXT!>aliasedTransfer<!>(from: Slot, to: Slot) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { 0 <= from.value && from.value <= 100 && 0 <= to.value && to.value <= 100 }
    postconditions<Unit> { from.value == old(from.value) - 1 }
    from.value -= 1
    to.value += 1
}<!>

fun <!VIPER_TEXT!>unknown<!>(slot: Slot) {
    slot.value = 9
}

fun <!VIPER_TEXT!>acrossCall<!>(slot: Slot) {
    slot.value = 1
    unknown(slot)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossConstructor<!>(slot: Slot) {
    slot.value = 1
    val other = Slot(2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>catchSeesCallEffect<!>(slot: Slot) {
    slot.value = 1
    try {
        unknown(slot)
    } catch (e: IllegalStateException) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
    }
}

fun <!VIPER_TEXT!>acrossFunctionValue<!>(slot: Slot, action: () -> Unit) {
    slot.value = 1
    action()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossPrintln<!>(slot: Slot) {
    slot.value = 1
    <!OPAQUE_CALL!>println(slot)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossToString<!>(slot: Slot, printed: Printed) {
    slot.value = 1
    val text = "$printed"
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossEquals<!>(slot: Slot, a: Any, b: Any) {
    slot.value = 1
    val same = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossIteration<!>(slot: Slot, slots: List<Int>) {
    slot.value = 1
    for (element in <!UNCHECKED_LIBRARY_CALL!>slots<!>) {
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossLoop<!>(slot: Slot, count: Int) {
    slot.value = 1
    var i = 0
    while (i < count) {
        i = count
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>set<!>(slot: Slot): Int {
    postconditions<Int> { slot.value == 2 }
    slot.value = 2
    return 0
}

fun <!VIPER_TEXT!>pair<!>(first: Int, second: Int): Int {
    postconditions<Int> { result -> result == first }
    return first
}

fun <!VIPER_TEXT!>evaluationOrder<!>(slot: Slot) {
    slot.value = 1
    val first = pair(slot.value, set(slot))
    verify(first == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == 2<!>)
}

<!VIPER_TEXT!>class Flag<!>(@Volatile var raised: Boolean, var data: Int)

fun <!VIPER_TEXT!>volatileValue<!>(flag: Flag) {
    flag.raised = true
    val raised = flag.raised
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>raised<!>)
}

fun <!VIPER_TEXT!>volatileReadForgets<!>(flag: Flag) {
    flag.data = 1
    val raised = flag.raised
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.data == 1<!>)
}

fun <!VIPER_TEXT!>discardedVolatileReadForgets<!>(flag: Flag) {
    flag.data = 1
    flag.raised
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.data == 1<!>)
}

<!VIPER_TEXT!>class Monitor<!>(var count: Int) {
    @Synchronized
    fun <!VIPER_TEXT!>enter<!>(other: Slot) {
        val before = other.value
        verify(before == before)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>other.value == 0<!>)
    }
}

fun <!VIPER_TEXT!>catchSeesFunctionValueEffect<!>(slot: Slot, action: () -> Unit) {
    slot.value = 1
    try {
        action()
    } catch (e: IllegalStateException) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
    }
}

fun <!VIPER_TEXT!>catchSeesScopeFunctionEffect<!>(slot: Slot, action: (Int) -> Unit) {
    slot.value = 1
    try {
        3.let(action)
    } catch (e: IllegalStateException) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
    }
}

fun <!VIPER_TEXT!>receiverBeforeValue<!>(a: Slot, b: Slot) {
    var target = a
    target.value = run {
        target = b
        5
    }
    verify(a.value == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.value == 5<!>)
}

fun <!VIPER_TEXT!>nestedReceiverBeforeValue<!>(a: Slot, b: Slot, choose: Boolean) {
    var target = a
    target.value = if (choose) run {
        target = b
        5
    } else 5
    verify(a.value == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>target.value == 5<!>)
}

fun <!VERIFICATION_SKIPPED!>ownedReceiverBeforeValue<!>(b: @Unique Slot) {
    var target: @Unique Slot = Slot(0)
    <!UNSUPPORTED_FEATURE!>target.value = run {
        target = b
        5
    }<!>
    verify(target.value == 5)
}

<!VIPER_TEXT!>class Outer<!>(var inner: @Unique Slot)

fun <!VERIFICATION_SKIPPED!>ownedPathBeforeValue<!>(outer: @Unique @Borrowed Outer, b: @Unique Slot) {
    <!UNSUPPORTED_FEATURE!>outer.inner.value = run {
        outer.inner = b
        5
    }<!>
    verify(outer.inner.value == 5)
}

fun <!VIPER_TEXT!>ownedValueAssignsOther<!>(a: @Unique Slot) {
    var count = 0
    a.value = run {
        count = 5
        count
    }
    verify(a.value == 5)
}

fun <!VIPER_TEXT!>catchSeesErrorMessage<!>(slot: Slot, printed: Printed) {
    slot.value = 1
    try {
        error(printed)
    } catch (e: IllegalStateException) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
    }
}

fun <!VIPER_TEXT!>catchSeesRequireMessage<!>(slot: Slot, printed: Printed, flag: Boolean) {
    slot.value = 1
    try {
        require(flag) { printed }
    } catch (e: IllegalArgumentException) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
    }
}

fun <!VIPER_TEXT!>setTo5<!>(slot: @Borrowed Slot) {
    postconditions<Unit> { slot.value == 5 }
    slot.value = 5
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>ownedAfterLoan<!>(): @Unique Slot {
    val slot: @Unique Slot = Slot(0)
    setTo5(slot)
    slot.value = 1
    return slot
}

fun <!VIPER_TEXT!>readsInlineResult<!>() {
    val n = ownedAfterLoan().value
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 5<!>)
}

interface Source {
    val stored: Int
    var mutable: Int
}

<!VIPER_TEXT!>class Writing<!>(val slot: Slot) : Source {
    override val stored: Int
        <!VIPER_TEXT!>get<!>() {
            slot.value = 9
            return 1
        }
    override var mutable: Int
        <!VIPER_TEXT!>get<!>() {
            slot.value = 9
            return 1
        }
        <!VIPER_TEXT!>set<!>(_) {
            slot.value = 9
        }
}

<!VIPER_TEXT!>class Via<!>(source: Source) : Source by source

fun <!VIPER_TEXT!>acrossDelegatedRead<!>(slot: Slot, via: Via) {
    slot.value = 1
    val read = via.stored
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossDelegatedVarRead<!>(slot: Slot, via: Via) {
    slot.value = 1
    val read = via.mutable
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossDelegatedWrite<!>(slot: Slot, via: Via) {
    slot.value = 1
    via.mutable = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossDelegatedUpdate<!>(slot: Slot, via: Via) {
    slot.value = 1
    via.mutable += 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>delegatedReadsDiffer<!>(via: Via) {
    val first = via.stored
    val second = via.stored
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
}

<!VIPER_TEXT!>class WritingEntry<!>(val slot: Slot) : Map.Entry<Int, Int> {
    override val key: Int
        <!VIPER_TEXT!>get<!>() {
            slot.value = 9
            return 1
        }
    override val value: Int
        <!VIPER_TEXT!>get<!>() = 1
}

fun <!VIPER_TEXT!>acrossEntryKey<!>(slot: Slot, entry: Map.Entry<Int, Int>) {
    slot.value = 1
    val key = entry.key
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossEntryDestructuring<!>(slot: Slot, entry: Map.Entry<Int, Int>) {
    slot.value = 1
    val (key, value) = entry
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossEntryKeyInTry<!>(slot: Slot, entry: Map.Entry<Int, Int>) {
    slot.value = 1
    try {
        val key = entry.key
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
    } catch (e: IllegalStateException) {
    }
}

<!VIPER_TEXT!>class Sized<!>(val slot: Slot) : AbstractList<Int>() {
    override val size: Int
        <!VIPER_TEXT!>get<!>() {
            slot.value = 9
            return 1
        }

    override fun <!VIPER_TEXT!>get<!>(index: Int): Int = 0
}

fun <!VIPER_TEXT!>acrossSharedSize<!>(slot: Slot) {
    val list: List<Int> = Sized(slot)
    slot.value = 1
    val size = <!UNCHECKED_LIBRARY_CALL!>list.size<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossSharedLastIndex<!>(slot: Slot, list: List<Int>) {
    slot.value = 1
    val last = <!UNCHECKED_LIBRARY_CALL!>list.lastIndex<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>acrossSharedIndices<!>(slot: Slot, list: List<Int>) {
    slot.value = 1
    val indices = <!UNCHECKED_LIBRARY_CALL!>list.indices<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}

fun <!VIPER_TEXT!>ownedSize<!>(slot: Slot, list: @Unique List<Int>) {
    preconditions { slot.value == 1 }
    postconditions<Unit> { slot.value == 1 }
    val size = list.size
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>passesSizedAsOwned<!>(slot: Slot) {
    slot.value = 1
    ownedSize(slot, <!UNIQUENESS_MISMATCH!>Sized(slot)<!>)
}

interface Observed {
    @Pure
    val state: Int
}

fun <!VIPER_TEXT!>acrossOverridablePureProperty<!>(slot: Slot, observed: @Unique @Borrowed Observed) {
    slot.value = 1
    val state = observed.state
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>slot.value == 1<!>)
}
