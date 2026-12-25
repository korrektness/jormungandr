// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var count: Int)

fun <!VIPER_TEXT!>nullOrArray<!>(first: Boolean, array: Array<Any?>?): Array<Any?>? {
    preconditions { array == null || (array.size == 3 && array[0] == null) }
    postconditions<Array<Any?>?> { it == null || (it.size == 3 && it[0] == null) }
    if (first) return null
    refute(false)
    return array
}

fun <!VIPER_TEXT!>nullOrArrayWrongElement<!>(first: Boolean, array: Array<Any?>?): Array<Any?>? {
    preconditions { array == null || (array.size == 3 && array[0] == null) }
    postconditions<Array<Any?>?> { it == null || (it.size == 3 && it[0] != null) }
    if (first) return null
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return array<!>
}

fun <!VIPER_TEXT!>nullOrCounter<!>(first: Boolean, counter: Counter?): Counter? {
    preconditions { counter == null || counter.count == 3 }
    postconditions<Counter?> { it == null || it.count == 3 }
    if (first) return null
    return counter
}

fun <!VIPER_TEXT!>freshOrShared<!>(first: Boolean, counter: Counter, array: Array<Any?>): Array<Any?> {
    postconditions<Array<Any?>> {
        counter.count == old(counter.count)
        !first || (it.size == 2 && it[0] == null)
    }
    if (first) return arrayOfNulls<Any?>(2)
    return array
}

fun <!VIPER_TEXT!>freshOrSharedWrongElement<!>(first: Boolean, array: Array<Any?>): Array<Any?> {
    postconditions<Array<Any?>> { !first || (it.size == 2 && it[0] == null) }
    if (first) {
        val fresh = arrayOfNulls<Any?>(2)
        fresh[0] = array
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return fresh<!>
    }
    return array
}

fun <!VIPER_TEXT!>labelledReturn<!>(first: Boolean, counter: Counter, array: Array<Any?>?) {
    postconditions<Unit> { counter.count == old(counter.count) }
    val result = run<Array<Any?>?> {
        if (first) return@run null
        array
    }
}

fun <!VIPER_TEXT!>make<!>(counter: Counter): @Unique Counter {
    postconditions<Counter> { counter.count == old(counter.count) }
    val before = counter.count
    val made: @Unique Counter = Counter(1)
    counter.count = before
    return made
}

fun <!VIPER_TEXT!>localAtOneReturn<!>(first: Boolean, counter: Counter, array: Array<Any?>): Array<Any?> {
    preconditions { array.size == 1 && array[0] == null }
    postconditions<Array<Any?>> {
        counter.count == old(counter.count)
        it.size == 1 && it[0] == null
    }
    if (first) return array
    val local = arrayOfNulls<Any?>(3)
    local[0] = counter
    return array
}

fun <!VIPER_TEXT!>objectAtOneReturn<!>(first: Boolean, counter: Counter): Int {
    postconditions<Int> { counter.count == old(counter.count) }
    if (first) return 0
    val local = make(counter)
    local.count = 2
    return local.count
}

fun <!VIPER_TEXT!>localWrittenThroughAlias<!>(first: Boolean, shared: Boolean, array: Array<Any?>, value: Any): Array<Any?> {
    preconditions { array.size == 1 && array[0] == null }
    postconditions<Array<Any?>> { it.size == 1 && it[0] == null }
    if (first) return array
    val local = arrayOfNulls<Any?>(1)
    val alias = if (shared) array else local
    alias[0] = value
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return alias<!>
}
