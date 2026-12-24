// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int, var other: Int) {
    @Pure fun <!VIPER_TEXT!>twice<!>(): Int = if (n in 0..100) n + n else 0
    @Pure val next: Int <!VIPER_TEXT!>get<!>() = if (n < 100) n + 1 else n
}

@Pure fun <!VIPER_TEXT!>value<!>(c: @Borrowed Counter): Int = c.n

@Pure fun Counter.<!VIPER_TEXT!>viaReceiver<!>(): Int = value(this) + value(this)

@Pure fun <!VIPER_TEXT!>valueOr<!>(c: Counter?, default: Int): Int = if (c == null) default else c.n

@Pure fun <!VIPER_TEXT!>sum<!>(a: Counter, b: Counter): Int {
    preconditions { 0 <= a.n && a.n <= 100 && 0 <= value(b) && value(b) <= 100 }
    postconditions<Int> { r -> r >= a.n }
    return a.n + b.n
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>@Pure fun <!VIPER_TEXT!>wrongPost<!>(c: Counter): Int {
    postconditions<Int> { r -> r > 0 }
    return c.n
}<!>

@Pure fun <!VIPER_TEXT!>times<!>(c: Counter, k: Int): Int {
    preconditions { 0 <= k && k <= 100; decreases(k) }
    return if (k == 0) 0 else times(c, k - 1) + (if (c.n > 0) 1 else 0)
}

@Pure fun <!VIPER_TEXT!>notDecreasing<!>(c: Counter, k: Int): Int {
    preconditions { decreases(k) }
    return if (k <= 0) c.n else <!TERMINATION_NOT_ESTABLISHED!>notDecreasing(c, k)<!> + 1
}

fun <!VIPER_TEXT!>unknown<!>() {}

fun <!VIPER_TEXT!>reads<!>(c: Counter) {
    preconditions { 0 <= c.n && c.n < 50 }
    verify(value(c) == c.n)
    verify(c.twice() == 2 * c.n)
    verify(c.next == c.n + 1)
    verify(valueOr(null, 3) == 3)
    val seen = value(c)
    verify(seen == c.n)
    refute(false)
}

fun <!VIPER_TEXT!>set<!>(c: Counter, k: Int) {
    postconditions<Unit> { value(c) == k }
    c.n = k
}

fun <!VIPER_TEXT!>callerOfSet<!>(c: Counter) {
    set(c, 3)
    verify(c.n == 3 && value(c) == 3)
}

fun <!VIPER_TEXT!>wrongSet<!>(c: Counter, k: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { value(c) == k }
    c.other = k
}<!>

fun <!VIPER_TEXT!>writeSeen<!>(c: Counter) {
    val before = value(c)
    c.n = 7
    verify(value(c) == 7)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value(c) == before<!>)
}

fun <!VIPER_TEXT!>writeAlias<!>(c: Counter, d: Counter) {
    val before = value(c)
    d.n = 7
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value(c) == before<!>)
}

fun <!VIPER_TEXT!>writeOther<!>(c: Counter, d: Counter, k: Int) {
    preconditions { c !== d; 0 <= k && k <= 100 }
    val before = value(c)
    val beforeTimes = times(c, k)
    d.n = 7
    verify(value(c) == before)
    verify(times(c, k) == beforeTimes)
}

fun <!VIPER_TEXT!>unknownCall<!>(c: Counter) {
    val before = value(c)
    unknown()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value(c) == before<!>)
}

fun <!VIPER_TEXT!>unknownEquals<!>(c: Counter, a: Any, b: Any) {
    val before = value(c)
    val same = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value(c) == before<!>)
}

fun <!VIPER_TEXT!>operandOrder<!>(c: Counter) {
    c.n = 1
    val r = value(c) + (if (true) { c.n = 5; 1 } else 0)
    verify(r == 2)
}

fun <!VIPER_TEXT!>argumentOrder<!>(c: Counter) {
    c.n = 1
    val r = valueOr(c, if (true) { c.n = 5; 1 } else 0)
    verify(r == 5)
}

fun <!VIPER_TEXT!>loop<!>(c: Counter, k: Int) {
    preconditions { 0 <= k }
    c.n = 0
    var i = 0
    while (i < k) {
        loopInvariants { 0 <= i && i <= k; value(c) == i }
        i++
        c.n = i
    }
    verify(c.n == k)
}

fun <!VIPER_TEXT!>callsThrows<!>(c: Counter) {
    throwsOnlyIf { false }
    c.n = 0
    throwsWhenPositive(c)
    c.n = 1
    <!THROWS_CONDITION_NOT_ESTABLISHED!>throwsWhenPositive(c)<!>
}

fun <!VIPER_TEXT!>throwsWhenPositive<!>(c: Counter) {
    throwsOnlyIf { value(c) > 0 }
    if (c.n > 0) throw IllegalStateException()
}

fun <!VIPER_TEXT!>reference<!>(c: Counter) {
    val read = ::next
    c.n = 1
    verify(read(c) == 2)
    val before = read(c)
    c.n = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>read(c) == before<!>)
}

@Pure fun <!VIPER_TEXT!>next<!>(c: Counter): Int = c.next

fun <!VIPER_TEXT!>oldState<!>(c: Counter) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { value(c) == old(value(c)) }
    c.n = 3
}<!>

fun <!VIPER_TEXT!>quantified<!>(c: Counter) {
    postconditions<Unit> {
        forAll<Int> { (0 <= it && it <= 100) implies (times(c, it) == old(times(c, it))) }
        forAll<Any> { y -> (y === c) implies (value(c) == old(value(c))) }
    }
    c.other = 3
}

fun <!VIPER_TEXT!>quantifiedWrite<!>(c: Counter) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { forAll<Int> { (0 <= it && it <= 100) implies (times(c, it) == old(times(c, it))) } }
    c.n = 3
}<!>

fun <!VIPER_TEXT!>owned<!>(c: @Unique @Borrowed Counter) {
    postconditions<Unit> { value(c) == 5 && c.n == 5 }
    c.n = 4
    verify(value(c) == 4)
    c.n = 5
}

fun <!VIPER_TEXT!>ownedWrite<!>(c: @Unique @Borrowed Counter) {
    val before = value(c)
    c.n = 4
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value(c) == before<!>)
}

fun <!VIPER_TEXT!>ownedOrShared<!>(c: @Unique @Borrowed Counter, d: Counter, first: Boolean) {
    val before = value(if (first) c else d)
    c.n = 4
    val after = value(if (first) c else d)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>after == before<!>)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>makeInline<!>(n: Int): @Unique Counter {
    val made: @Unique Counter = Counter(n, 0)
    return made
}

fun <!VIPER_TEXT!>inlineArgument<!>() {
    val r = value(makeInline(1))
    verify(r == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 2<!>)
}

@Pure fun <!VIPER_TEXT!>borrowedOr<!>(c: @Borrowed Counter?, default: Int): Int = if (c == null) default else c.n

fun <!VIPER_TEXT!>ownedNullable<!>(c: @Unique @Borrowed Counter?) {
    postconditions<Unit> { c == null || borrowedOr(c, 3) == 4 }
    val before = borrowedOr(c, 3)
    verify(c != null || before == 3)
    if (c != null) c.n = 4
    verify(borrowedOr(c, 4) == 4)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>borrowedOr(c, 3) == before<!>)
}

@Pure fun <!VIPER_TEXT!>offsetBy<!>(c: @Borrowed Counter, offset: Int = 0): Int = if (c.n in 0..100 && offset in 0..100) c.n + offset else 0

<!VIPER_TEXT!>object Readings<!> {
    @Pure val (@Borrowed Counter).reading: Int <!VIPER_TEXT!>get<!>() = n

    fun <!VIPER_TEXT!>set<!>(c: @Unique @Borrowed Counter, d: Counter) {
        postconditions<Unit> { offsetBy(c) == 6 && offsetBy(offset = 1, c = d) == 8; c.reading == 6 }
        c.n = 6
        d.n = 7
    }
}

@Pure fun <!VIPER_TEXT!>orZero<!>(c: Counter? = null): Int = if (c == null) 0 else c.n

@Pure fun <!VIPER_TEXT!>second<!>(a: Counter, b: Counter = a): Int = b.n

fun <!VIPER_TEXT!>omittedArguments<!>(c: @Unique Counter, d: Counter) {
    postconditions<Unit> { orZero() == 0 && second(d) == 4 }
    d.n = 4
    c.n = 4
    val before = second(c)
    c.n = 5
    verify(second(c) == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>second(c) == before<!>)
}
