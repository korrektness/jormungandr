// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Spec<!>(val items: @Immutable Set<Int>, val total: Int)

fun <!VIPER_TEXT!>readTwice<!>(spec: Spec) {
    val n = spec.items.size
    verify(n == spec.items.size, n >= 0)
    verify(spec.items.isEmpty() == (n == 0))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n > 0<!>)
}

fun <!VIPER_TEXT!>unchangedByUnknownCall<!>(spec: Spec, run: () -> Unit) {
    val n = spec.items.size
    val had = spec.items.contains(3)
    run()
    verify(spec.items.size == n, spec.items.contains(3) == had)
}

fun <!VIPER_TEXT!>second<!>(items: @Immutable List<Int>): Int {
    preconditions { items.size > 2; items[1] == 7 }
    postconditions<Int> { it == 7 }
    return items[1]
}

fun <!VIPER_TEXT!>outOfBounds<!>(items: @Immutable List<Int>): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>items[0]<!>

fun <!VIPER_TEXT!>reorderedSlice<!>(items: @Immutable List<Int>) {
    preconditions { items.size > 0 }
    var i = 1
    items.subList(toIndex = i--, fromIndex = i)
    verify(i == 0)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>items.subList(toIndex = i, fromIndex = 1)<!>
}

fun <!VIPER_TEXT!>callsSecond<!>(items: @Immutable List<Int>) {
    if (items.size > 2 && items[1] == 7) {
        val value = second(items)
        verify(value == 7)
    }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>second(items)<!>
}

fun <!VIPER_TEXT!>freshResult<!>(spec: Spec): @Immutable Set<Int> {
    postconditions<Set<Int>> { it.contains(4); spec.items.contains(5) implies it.contains(5) }
    return spec.items + 4
}

fun <!VIPER_TEXT!>add<!>(spec: Spec, item: Int): Spec {
    preconditions { !spec.items.contains(item) }
    postconditions<Spec> { it.items.size.toLong() == spec.items.size.toLong() + 1L; it.total == spec.total }
    return spec.copy(items = spec.items + item)
}

fun <!VIPER_TEXT!>addMaybePresent<!>(spec: Spec, item: Int): Spec {
    postconditions<Spec> { it.items.size.toLong() == spec.items.size.toLong() + 1L }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return spec.copy(items = spec.items + item)<!>
}

fun <!VIPER_TEXT!>remove<!>(spec: Spec, item: Int): Spec {
    postconditions<Spec> { !it.items.contains(item); it.total == spec.total }
    return Spec(spec.items - item, spec.total)
}

fun <!VIPER_TEXT!>search<!>(spec: Spec): Int {
    postconditions<Int> { it >= 10 }
    return spec.items.find { it >= 10 } ?: 10
}

fun <!VIPER_TEXT!>loops<!>(items: @Immutable List<Int>): Int {
    postconditions<Int> { it == items.size }
    var visited = 0
    items.forEach {
        loopInvariants<Int> { prefix -> visited == prefix.size }
        visited++
    }
    return visited
}

fun <!VIPER_TEXT!>lookup<!>(map: @Immutable Map<Int, String>) {
    if (map.containsKey(1)) verify(map.size > 0)
    val value = map[1]
    verify(value == map[1])
}

@Pure
fun <!VIPER_TEXT!>countBelow<!>(items: @Immutable List<Int>, bound: Int, n: Int): Int {
    preconditions { n >= 0 && n <= items.size; decreases(n) }
    postconditions<Int> { it >= 0 && it <= n }
    return if (n == 0) 0 else countBelow(items, bound, n - 1) + if (iterationSequence(items)[n - 1] < bound) 1 else 0
}

fun <!VIPER_TEXT!>locals<!>(spec: Spec) {
    val alias = spec.items
    val grown: @Immutable Set<Int> = alias + 1
    var current: @Immutable Set<Int> = grown
    verify(current.contains(1))
    current = alias
    verify(current.size == spec.items.size)
}

fun <!VIPER_TEXT!>wider<!>(items: @Immutable Collection<Int>): Int {
    postconditions<Int> { it == items.size }
    return items.size
}

fun <!VIPER_TEXT!>asCollection<!>(items: @Immutable List<Int>) {
    val n = wider(items)
    verify(n == items.size)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedArgument<!>(plain: Set<Int>) {
    readTwice(Spec(<!IMMUTABILITY_MISMATCH!>plain<!>, 0))
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>ownedPath<!>(owned: @Unique Set<Int>) {
    readTwice(Spec(<!IMMUTABILITY_MISMATCH!>owned<!>, 0))
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedInitializer<!>(plain: List<Int>) {
    val items: @Immutable List<Int> = <!IMMUTABILITY_MISMATCH!>plain<!>
    second(items)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedAssignment<!>(items: @Immutable List<Int>, plain: List<Int>) {
    var current: @Immutable List<Int> = items
    current = <!IMMUTABILITY_MISMATCH!>plain<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedReturn<!>(plain: List<Int>): @Immutable List<Int> = <!IMMUTABILITY_MISMATCH!>plain<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedDefault<!>(plain: List<Int>, items: @Immutable List<Int> = <!IMMUTABILITY_MISMATCH!>plain<!>): Int = items.size

fun (@Immutable List<Int>).<!VIPER_TEXT!>total<!>(): Int = size

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedReceiver<!>(plain: List<Int>): Int = <!IMMUTABILITY_MISMATCH!>plain<!>.total()

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>oneOfTwo<!>(spec: Spec, plain: Set<Int>, choose: Boolean): Spec = Spec(<!IMMUTABILITY_MISMATCH!>if (choose) spec.items else plain<!>, 0)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inferredFromPlain<!>(plain: List<Int>) {
    val alias = plain
    second(<!IMMUTABILITY_MISMATCH!>alias<!>)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inferredVariable<!>(items: @Immutable List<Int>, plain: List<Int>) {
    var current = items
    current = plain
    second(<!IMMUTABILITY_MISMATCH!>current<!>)
}

fun <!VERIFICATION_SKIPPED!>castToMutable<!>(items: @Immutable List<Int>) {
    <!UNCHECKED_LIBRARY_CALL!>(<!UNSUPPORTED_FEATURE!>items as MutableList<Int><!>).add(1)<!>
}

fun <!VIPER_TEXT!>chosenBranch<!>(flag: Boolean) {
    val items: @Immutable Set<Int> = if (flag) setOf(1) else setOf(2)
    verify(items.size == 1)
    verify(items.contains(1) == flag)
}

fun <!VIPER_TEXT!>keptOrFresh<!>(spec: Spec, flag: Boolean): @Immutable Set<Int> {
    postconditions<Set<Int>> { flag implies it.contains(4) }
    return if (flag) spec.items + 4 else spec.items
}

<!VIPER_TEXT!>class Factory<!> {
    @NeverVerify
    fun <!VIPER_TEXT!>make<!>(): @Unique Set<Int> {
        postconditions<Set<Int>> { it.size == 3 }
        return setOf(1, 2, 3)
    }
}

fun <!VIPER_TEXT!>safeCallOrFresh<!>(factory: Factory?) {
    val items: @Immutable Set<Int> = factory?.make() ?: setOf(1)
    verify(items.size == 3 || items.size == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>items.size == 3<!>)
}
