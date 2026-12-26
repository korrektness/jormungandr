// DIAGNOSTIC_KINDS
// FULL_JDK
// TRUST_REPORT
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

@Pure
fun <!VIPER_TEXT!>double<!>(n: Int): Int {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    return if (n == 0) 0 else 2 + double(n - 1)
}

@Lemma
fun <!VIPER_TEXT!>doubleIsSum<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    postconditions<Unit> { double(n) == n + n }
    if (n > 0) doubleIsSum(n - 1)
}

fun <!VIPER_TEXT!>usesLemma<!>(): Int {
    postconditions<Int> { it == 1000 }
    doubleIsSum(500)
    verify(double(500) == 1000)
    return double(500)
}

fun <!VIPER_TEXT!>withoutLemma<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>double(n) == n + n<!>)
}

@Lemma
fun <!VIPER_TEXT!>doubleIsEven<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000 }
    postconditions<Unit> { double(n) % 2 == 0 }
    doubleIsSum(n)
}

@Lemma
fun <!VIPER_TEXT!>doubleIsSumByLoop<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000 }
    postconditions<Unit> { double(n) == n + n }
    var i = 0
    while (i < n) {
        loopInvariants {
            0 <= i && i <= n
            double(i) == i + i
            decreases(n - i)
        }
        i++
        verify(double(i) == 2 + double(i - 1))
    }
}

@Lemma
fun <!VIPER_TEXT!>evenStep<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    postconditions<Unit> { double(n) == n + n }
    if (n > 0) oddStep(n - 1)
}

@Lemma
fun <!VIPER_TEXT!>oddStep<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    postconditions<Unit> { double(n) == n + n }
    if (n > 0) evenStep(n - 1)
}

<!VIPER_TEXT!>class Scale<!><T>(val factor: Int, val tag: T) {
    @Lemma
    fun <!VIPER_TEXT!>nonNegative<!>(n: Int, other: T) {
        preconditions { 0 <= n && n <= 1000; 0 <= factor && factor <= 1000 }
        postconditions<Unit> { factor * n >= 0 }
    }
}

fun <!VIPER_TEXT!>usesMember<!>(s: Scale<String>, n: Int) {
    preconditions { 0 <= n && n <= 1000; 0 <= s.factor && s.factor <= 1000 }
    s.nonNegative(n, "tag")
    verify(s.factor * n >= 0)
}

@Lemma
fun <!VIPER_TEXT!>unionCommutes<!>(a: Multiset<Int>, b: Multiset<Int>) {
    postconditions<Unit> { a + b == b + a }
}

fun <!VIPER_TEXT!>usesMultisets<!>(m: Int, n: Int) {
    unionCommutes(multisetOf(m), multisetOf(n))
    verify(multisetOf(m) + multisetOf(n) == multisetOf(n) + multisetOf(m))
}

<!VIPER_TEXT!>class Cell<!>(var value: Int)

@Lemma
fun <!VIPER_TEXT!>cellDouble<!>(c: @Borrowed @Unique Cell) {
    preconditions { 0 <= c.value && c.value <= 1000 }
    postconditions<Unit> { c.value == old(c.value); double(c.value) == c.value + c.value }
    doubleIsSum(c.value)
}

fun <!VIPER_TEXT!>usesOwned<!>(c: @Unique Cell) {
    c.value = 7
    cellDouble(c)
    verify(double(c.value) == 14)
    c.value = 8
}

@Lemma
fun <!VIPER_TEXT!>lengthsAdd<!>(s: String, t: String, bound: Int = 10) {
    preconditions { s.length < bound && t.length < bound && bound <= 10 }
    postconditions<Unit> { (s + t).length == s.length + t.length }
}

fun <!VIPER_TEXT!>usesStrings<!>(s: String, x: Any) {
    preconditions { s.length == 3 }
    lengthsAdd(t = "ab", s = s)
    if (x is String && x.length < 5) lengthsAdd(x <!USELESS_CAST!>as String<!>, s + "a")
}

@Lemma
fun <!VIPER_TEXT!>unreachableThrow<!>(n: Int) {
    preconditions { n > 0 }
    require(n > 0)
    val m: Int? = n
    verify(m!! > 0)
}

fun <!VIPER_TEXT!>insideTry<!>(n: Int): Int {
    preconditions { 0 <= n && n <= 1000 }
    try {
        doubleIsSum(n)
        verify(double(n) == n + n)
    } catch (e: Exception) {
        return 0
    }
    return 1
}

@NeverVerify
@Lemma
fun <!VIPER_TEXT!>assumed<!>(n: Int) {
    postconditions<Unit> { n * 0 == 0 }
}

fun <!VIPER_TEXT!>usesAssumed<!>(n: Int) {
    assumed(n)
}

fun <!VIPER_TEXT!>terminatesWithLemma<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    doubleIsSum(n)
    if (n > 0) terminatesWithLemma(n - 1)
}

<!VIPER_TEXT!>class Item<!>(val weight: Int)

val <!VIPER_TEXT!>initializedAtLoad<!> = Item(0)

@Lemma
fun <!VIPER_TEXT!>sizeNonNegative<!>(items: @Borrowed @Unique List<Item>, n: Int) {
    preconditions { 0 <= n && n <= items.size; decreases(n) }
    postconditions<Unit> { items.size == old(items.size); items.size >= n }
    if (n > 0 && items.size > 0) sizeNonNegative(items, n - 1)
}

@Pure
fun <!VIPER_TEXT!>sameText<!>(s: String): String = s

@Lemma
fun <!VIPER_TEXT!>executesProvenOperations<!>(x: Any, a: Item, b: Item) {
    preconditions { x is String }
    postconditions<Unit> { sameText(x as String).length >= 0 }
    var length = 0
    length = sameText(x as String).length
    val equal = a == b
    verify(length >= 0)
}

<!VIPER_TEXT!>enum class Side<!> { LEFT, RIGHT }

@Lemma
fun <!VIPER_TEXT!>twoSides<!>(s: Side) {
    postconditions<Unit> { s == Side.LEFT || s == Side.RIGHT }
    when (s) {
        Side.LEFT -> verify(s == Side.LEFT)
        Side.RIGHT -> verify(s == Side.RIGHT)
    }
}
