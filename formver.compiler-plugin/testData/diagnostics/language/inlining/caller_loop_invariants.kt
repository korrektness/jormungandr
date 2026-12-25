// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)

<!VIPER_TEXT!>class Holder<!>(var counter: @Unique Counter)

inline fun Int.<!VIPER_TEXT!>forEachOneBit<!>(body: (mask: Int, index: Int) -> Unit) {
    var rest = this
    var index = 0
    while (rest != 0) {
        val mask = rest and -rest
        body(mask, index)
        index++
        rest = rest xor mask
    }
}

inline fun <!VIPER_TEXT!>each<!>(n: Int, body: (Int) -> Unit) {
    var i = 0
    while (i < n) {
        body(i)
        i++
    }
}

inline fun <!VIPER_TEXT!>grid<!>(n: Int, body: (Int, Int) -> Unit) {
    for (i in 0 until n) {
        for (j in 0 until n) body(i, j)
    }
}

inline fun <!VIPER_TEXT!>twoLoops<!>(n: Int, body: (Int) -> Unit) {
    var i = 0
    while (i < n) {
        body(i)
        i++
    }
    do {
        body(i)
        i--
    } while (i > 0)
}

inline fun <!VIPER_TEXT!>firstOutside<!>(n: Int, body: (Int) -> Unit) {
    body(0)
    for (i in 1 until n) body(i)
}

inline fun <!VIPER_TEXT!>forwarding<!>(n: Int, body: (Int) -> Unit) {
    each(n) { body(it) }
}

inline fun <!VIPER_TEXT!>whileHolds<!>(n: Int, condition: (Int) -> Boolean) {
    var i = 0
    while (i < n && condition(i)) i++
}

inline fun <!VIPER_TEXT!>characters<!>(s: String, body: (Char) -> Unit) {
    s.forEach { body(it) }
}

inline fun <!VIPER_TEXT!>indexedCharacters<!>(s: String, body: (Int, Char) -> Unit) {
    <!OPAQUE_CALL!>s.forEachIndexed(body)<!>
}

inline fun <!VIPER_TEXT!>once<!>(body: (Int) -> Unit) {
    body(0)
}

inline fun <!VIPER_TEXT!>onCounter<!>(c: @Unique @Borrowed Counter, n: Int, body: (Int) -> Unit) {
    <!UNSUPPORTED_OWNERSHIP!>for (i in 0 until n) {
        body(i)
        if (c.n < 100) c.n = c.n + 1
    }<!>
}

fun <!VIPER_TEXT!>variable<!>(bits: Int) {
    var count = 0
    bits.forEachOneBit { _, _ ->
        loopInvariants { 0 <= count && count <= 100 }
        if (count < 100) count++
    }
    verify(0 <= count, count <= 100)
}

fun <!VIPER_TEXT!>falseOnEntry<!>(n: Int) {
    var count = 0
    each(n) {
        loopInvariants { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count >= 1<!> }
        count = 1
    }
}

fun <!VIPER_TEXT!>notPreserved<!>(n: Int) {
    var count = 0
    each(n) {
        loopInvariants { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count == 0<!> }
        count = 1
    }
}

fun <!VIPER_TEXT!>nonLocalReturn<!>(n: Int): Int {
    postconditions<Int> { it == 0 || it == 7 }
    var count = 0
    each(n) {
        loopInvariants { count == 0 }
        count = 7
        if (it == 4) return count
        count = 0
    }
    return count
}

fun <!VIPER_TEXT!>nonLocalReturnAssumesNothing<!>(n: Int): Int {
    postconditions<Int> { it == 0 }
    var count = 0
    each(n) {
        loopInvariants { count == 0 }
        count = 7
        if (it == 4) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return count<!>
        count = 0
    }
    return count
}

fun <!VIPER_TEXT!>labelledReturn<!>(n: Int) {
    var count = 0
    each(n) {
        loopInvariants { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count == 0<!> }
        count = 1
        if (it == 4) return@each
        count = 0
    }
}

fun <!VIPER_TEXT!>breakOfCallerLoop<!>(n: Int) {
    var count = 0
    while (true) {
        loopInvariants { count == 0 }
        each(n) {
            loopInvariants { count == 0 }
            if (it == 4) break
        }
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count == 1<!>)
}

fun <!VIPER_TEXT!>continueOfCallerLoop<!>(n: Int) {
    var count = 0
    for (i in 0 until n) {
        loopInvariants { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count == 0<!> }
        each(i) {
            loopInvariants { count == 0 }
            count = 1
            if (it == 4) continue
            count = 0
        }
    }
}

fun <!VIPER_TEXT!>caughtException<!>(n: Int) {
    var count = 0
    try {
        each(n) {
            loopInvariants { count == 0 }
            count = 7
            if (it == 4) throw IllegalStateException()
            count = 0
        }
    } catch (e: IllegalStateException) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count == 0<!>)
    }
}

fun <!VIPER_TEXT!>nestedLoops<!>(n: Int) {
    var count = 0
    grid(n) { _, _ ->
        loopInvariants { count >= 0 }
        if (count < 100) count++
    }
    verify(count >= 0)
}

fun <!VIPER_TEXT!>severalLoops<!>(n: Int) {
    var count = 0
    twoLoops(n) {
        loopInvariants { count >= 0 }
        if (count < 100) count++
    }
    verify(count >= 0)
}

fun <!VIPER_TEXT!>runBeforeLoop<!>(n: Int) {
    var count = 0
    firstOutside(n) {
        loopInvariants { count == 1 }
        count = 1
    }
    verify(count == 1)
}

fun <!VIPER_TEXT!>throughAnotherInlineFunction<!>(n: Int) {
    var count = 0
    forwarding(n) {
        loopInvariants { count >= 0 }
        if (count < 100) count++
    }
    verify(count >= 0)
}

fun <!VIPER_TEXT!>insideCallerLoop<!>(n: Int) {
    var last = -2
    for (i in 0 until n) {
        last = -1
        each(i) {
            loopInvariants { last == -1 || last == i }
            last = i
        }
        verify(last == -1 || last == i)
    }
}

fun <!VIPER_TEXT!>nestedLambdas<!>(n: Int) {
    var outer = 0
    var inner = 0
    each(n) {
        loopInvariants { outer >= 0 && inner >= 0 }
        each(it) {
            loopInvariants { inner >= 0 }
            if (inner < 100) inner++
        }
        if (outer < 100) outer++
    }
    verify(outer >= 0, inner >= 0)
}

fun <!VIPER_TEXT!>inCondition<!>(n: Int) {
    var count = 0
    whileHolds(n) {
        loopInvariants { count >= 0 }
        if (count < 100) count++
        it < 5
    }
    verify(count >= 0)
}

fun <!VIPER_TEXT!>throughTemplate<!>(s: String) {
    var count = 0
    characters(s) {
        loopInvariants { count >= 0 }
        if (count < 100) count++
    }
    verify(count >= 0)
}

fun <!VIPER_TEXT!>templateParameter<!>(s: String) {
    var count = 0
    indexedCharacters(s) { i, _ ->
        loopInvariants { 0 <= count && count <= i }
        count++
    }
    verify(count <= s.length)
}

fun <!VIPER_TEXT!>ownedObject<!>(n: Int) {
    val c: @Unique Counter = Counter(0)
    each(n) {
        loopInvariants { c.n >= 0 }
        if (c.n < 100) c.n = c.n + 1
    }
    verify(c.n >= 0)
}

fun <!VIPER_TEXT!>borrowedArgument<!>(n: Int) {
    val c: @Unique Counter = Counter(0)
    var count = 0
    onCounter(c, n) {
        loopInvariants { count >= 0 && c.n >= 0 }
        if (count < 100) count++
    }
    verify(count >= 0, c.n >= 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedPath<!>(h: @Unique @Borrowed Holder, n: Int) {
    preconditions { h.counter.n == 0 }
    onCounter(h.counter, n) {
        loopInvariants { h.counter.n >= 0 }
    }
    verify(h.counter.n >= 0)
}

fun <!VIPER_TEXT!>fillArray<!>(a: @Unique @Borrowed IntArray, bits: Int) {
    preconditions { a.size == 32 }
    postconditions<Unit> { forAll<Int> { k -> (0 <= k && k < a.size) implies (a[k] >= 0) } }
    for (i in 0 until 32) {
        loopInvariants {
            a.size == 32
            forAll<Int> { k -> (0 <= k && k < i) implies (a[k] >= 0) }
        }
        a[i] = 0
    }
    bits.forEachOneBit { _, index ->
        loopInvariants {
            a.size == 32
            forAll<Int> { k -> (0 <= k && k < a.size) implies (a[k] >= 0) }
        }
        if (0 <= index && index < 32) a[index] = 5
    }
}

fun <!VIPER_TEXT!>arrayInitializer<!>(n: Int) {
    preconditions { n >= 0 }
    var count = 0
    val a: @Unique IntArray = IntArray(n) {
        loopInvariants { count >= 0 }
        if (count < 100) count++
        count
    }
    verify(count >= 0, a.size == n)
}

fun <!VERIFICATION_SKIPPED!>lambdaParameter<!>(bits: Int) {
    bits.forEachOneBit { _, index ->
        loopInvariants { <!UNSUPPORTED_FEATURE!>index<!> >= 0 }
    }
}

fun <!VERIFICATION_SKIPPED!>iterationPrefix<!>(n: Int) {
    each(n) {
        loopInvariants<Int> <!UNSUPPORTED_FEATURE!>{ prefix -> prefix.size >= 0 }<!>
    }
}

fun <!VERIFICATION_SKIPPED!>variant<!>(n: Int) {
    each(n) {
        loopInvariants { <!UNSUPPORTED_FEATURE!>decreases(n)<!> }
    }
}

fun <!VERIFICATION_SKIPPED!>noLoop<!>() {
    once {
        <!UNSUPPORTED_FEATURE!>loopInvariants { true }<!>
    }
}
