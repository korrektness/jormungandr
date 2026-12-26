// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var count: Int)

fun <!VIPER_TEXT!>elvis<!>(counter: Counter, array: Array<Any?>?) {
    postconditions<Unit> { counter.count == old(counter.count) }
    val joined = array ?: arrayOfNulls<Any?>(2)
    refute(false)
}

fun <!VIPER_TEXT!>elvisOverLocal<!>(counter: Counter, array: Array<Any?>?, other: Array<Any?>) {
    preconditions { other.size == 2 && other[0] == null }
    postconditions<Unit> { counter.count == old(counter.count) }
    val fresh = arrayOfNulls<Any?>(2)
    val joined = array ?: fresh
    verify(other[0] == null)
}

fun <!VIPER_TEXT!>whenArms<!>(counter: Counter, selector: Int, array: Array<Any?>) {
    postconditions<Unit> { counter.count == old(counter.count) }
    val joined = when (selector) {
        0 -> array
        1 -> arrayOfNulls<Any?>(2)
        else -> arrayOfNulls<Any?>(3)
    }
}

fun <!VIPER_TEXT!>keepsCounter<!>(counter: Counter, array: Array<Any?>) {
    postconditions<Unit> { counter.count == old(counter.count) }
}

fun <!VIPER_TEXT!>joinedArgument<!>(counter: Counter, array: Array<Any?>?) {
    postconditions<Unit> { counter.count == old(counter.count) }
    keepsCounter(counter, array ?: arrayOfNulls<Any?>(2))
}

fun <!VIPER_TEXT!>loopLocal<!>(counter: Counter, count: Int) {
    postconditions<Unit> { counter.count == old(counter.count) }
    var index = 0
    while (index < count) {
        loopInvariants { counter.count == old(counter.count) }
        val fresh = arrayOfNulls<Any?>(3)
        index = index + 1
        refute(false)
    }
}

fun <!VIPER_TEXT!>setFirst<!>(array: @Borrowed Array<Any?>, value: Any) {
    preconditions { array.size == 2 }
    postconditions<Unit> { array[0] != null }
    array[0] = value
}

fun <!VIPER_TEXT!>staleAfterBranch<!>(shared: Boolean, array: Array<Any?>, value: Any) {
    preconditions { array.size == 2 }
    var joined = arrayOfNulls<Any?>(2)
    setFirst(joined, value)
    joined[0] = null
    if (shared) joined = array
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shared || joined[0] != null<!>)
}

fun <!VIPER_TEXT!>staleAfterAlias<!>(shared: Boolean, array: Array<Any?>, value: Any) {
    preconditions { array.size == 2 }
    val fresh = arrayOfNulls<Any?>(2)
    setFirst(fresh, value)
    fresh[0] = null
    val joined = if (shared) array else fresh
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shared || joined[0] != null<!>)
}

fun <!VIPER_TEXT!>staleAfterLabel<!>(shared: Boolean, counter: Counter, array: Array<Any?>, value: Any) {
    preconditions { array.size == 2 }
    var joined = arrayOfNulls<Any?>(2)
    setFirst(joined, value)
    joined[0] = null
    val before = counter.count
    run {
        if (shared) {
            joined = array
            return@run
        }
    }
    verify(counter.count == before)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shared || joined[0] != null<!>)
}

fun <!VIPER_TEXT!>staleAfterReassignedReceiver<!>(owned: Boolean, array: Array<Any?>, value: Any) {
    preconditions { array.size == 2 }
    var local = arrayOfNulls<Any?>(2)
    setFirst(local, value)
    local[0] = null
    val read = (if (owned) local else array)[run { local = arrayOfNulls<Any?>(2); 0 }]
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!owned || read != null<!>)
}

fun <!VIPER_TEXT!>staleAfterMove<!>(owned: Boolean, array: Array<Any?>, value: Any) {
    preconditions { array.size == 2 }
    val local: @Unique Array<Any?> = arrayOfNulls<Any?>(2)
    setFirst(local, value)
    local[0] = null
    val read = (if (owned) local else array)[run { val other: @Unique Array<Any?> = local; 0 }]
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!owned || read != null<!>)
}

fun <!VIPER_TEXT!>needsElement<!>(array: Array<Any?>, index: Int) {
    preconditions { 0 <= index && index < array.size && array[index] != null }
}

fun <!VIPER_TEXT!>staleAfterReassignedArgument<!>(value: Any) {
    var local = arrayOfNulls<Any?>(2)
    setFirst(local, value)
    local[0] = null
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>needsElement(local, run { local = arrayOfNulls<Any?>(2); 0 })<!>
}

<!VIPER_TEXT!>class Holder<!>(var data: @Unique Array<Any?>)

fun <!VIPER_TEXT!>needsBorrowedElement<!>(array: @Borrowed Array<Any?>, index: Int) {
    preconditions { 0 <= index && index < array.size && array[index] != null }
}

fun <!VIPER_TEXT!>staleAfterReplacedProperty<!>(holder: @Unique @Borrowed Holder, value: Any) {
    preconditions { holder.data.size == 2 }
    setFirst(holder.data, value)
    holder.data[0] = null
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>needsBorrowedElement(holder.data, run { holder.data = arrayOfNulls<Any?>(2); 0 })<!>
}

fun <!VIPER_TEXT!>throwPastLocal<!>(flag: Boolean, array: Array<Any?>, exception: Exception) {
    preconditions { array.size == 2 && array[0] == null }
    verify(array[0] == null)
    try {
        if (flag) {
            val local = arrayOfNulls<Any?>(2)
            local[0] = array
            throw exception
        }
    } finally {
        verify(array.size == 2)
    }
    refute(false)
}
