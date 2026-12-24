// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import kotlin.reflect.KProperty
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>effect<!>() {}

fun <@LawfulEquality E> <!VIPER_TEXT!>lawfulIndexOf<!>(arr: @Unique @Borrowed Array<E>, element: E): Int {
    postconditions<Int> { result ->
        result >= -1 && result < arr.size
        (result == -1) == !exists<Int> { i -> (0 <= i && i < arr.size) && element == arr[i] }
        (result >= 0) implies (element == arr[result])
        forAll<Int> { i -> (0 <= i && i < result) implies (element != arr[i]) }
        forAll<Int> { i -> (0 <= i && i < arr.size) implies (arr[i] === old(arr[i])) }
    }
    var i = 0
    while (i < arr.size) {
        loopInvariants {
            0 <= i && i <= arr.size
            forAll<Int> { k -> (0 <= k && k < i) implies (element != arr[k]) }
            forAll<Int> { k -> (0 <= k && k < arr.size) implies (arr[k] === old(arr[k])) }
        }
        if (element == arr[i]) return i
        i++
    }
    return -1
}

fun <E> <!VERIFICATION_SKIPPED!>undeclaredIndexOf<!>(arr: @Unique @Borrowed Array<E>, element: E): Int {
    var i = 0
    while (i < arr.size) {
        loopInvariants {
            0 <= i && i <= arr.size
            forAll<Int> { k -> (0 <= k && k < i) implies (<!UNSUPPORTED_FEATURE!>element != arr[k]<!>) }
        }
        if (element == arr[i]) return i
        i++
    }
    return -1
}

fun <@LawfulEquality E> <!VIPER_TEXT!>laws<!>(a: E, b: E, c: E) {
    verify(a == a)
    verify((a == b) == (b == a))
    verify((a == b && b == c) implies (a == c))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>doesNotIdentify<!>(a: E, b: E) {
    preconditions { a == b }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a === b<!>)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>comparisonKept<!>(a: E?, b: E?) {
    val before = a == b
    effect()
    val after = when (a) { b -> true; else -> false }
    verify(before == after && before == (a == b))
}

fun <@LawfulEquality E> <!VIPER_TEXT!>nullIsEqualToNull<!>(a: E?, b: E) {
    preconditions { a == null }
    verify((a == b) == (b == null))
}

fun <@LawfulEquality E> <!VIPER_TEXT!>doesNotThrow<!>(a: E, b: E): Int {
    postconditions<Int> { it == 2 }
    try { val r = a == b } catch (e: Exception) { return 1 }
    return 2
}

fun <@LawfulEquality E> <!VIPER_TEXT!>searchKept<!>(list: @Unique @Borrowed List<E>, e: E) {
    val before = list.contains(e)
    effect()
    verify(before == list.contains(e))
}

@Pure
fun <@LawfulEquality E> <!VIPER_TEXT!>same<!>(a: E, b: E): Boolean = a == b

<!NOTHING_TO_INLINE!>inline<!> fun <@LawfulEquality E> <!VIPER_TEXT!>inlineSame<!>(a: E, b: E): Boolean = a == b

@LawfulEquality
<!VIPER_TEXT!>class Entity<!>(val id: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Entity && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = id
}

data <!VIPER_TEXT!>class Tagged<!>(val entity: Entity, val tag: Int)

data <!VIPER_TEXT!>class Cell<!>(var value: Int)

<!VIPER_TEXT!>class Undeclared<!>(val id: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Undeclared && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = id
}

<!VIPER_TEXT!>class Token<!>

fun <!VIPER_TEXT!>entitySearch<!>(arr: @Unique @Borrowed Array<Entity>, e: Entity) {
    val found = lawfulIndexOf(arr, e)
    if (found >= 0) {
        verify(arr[found].id == e.id)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>arr[found] === e<!>)
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>found >= 0<!>)
}

fun <!VIPER_TEXT!>intSearch<!>(arr: @Unique @Borrowed Array<Int>) {
    preconditions { arr.size == 2 && arr[0] == 5 && arr[1] == 7 }
    val found = lawfulIndexOf(arr, 7)
    if (found >= 0) {
        verify(found == 1)
    }
}

fun <!VIPER_TEXT!>knownArguments<!>(a: Entity, b: Entity, t: Token, u: Token, s: String?) {
    preconditions { a.id == b.id && t !== u && s != null }
    verify(same(a, b))
    verify(!same(t, u))
    verify(!same(s, null))
    val inlined = inlineSame(a, b)
    verify(inlined)
    val first = Tagged(a, 1)
    val equal = same(first, Tagged(b, 1))
    val different = same(first, Tagged(b, 2))
    verify(equal && !different)
}

fun <!VIPER_TEXT!>floatingArgument<!>(x: Double) {
    val r = same(x, x)
    verify(r)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>forwards<!>(a: E, b: E?): Boolean {
    postconditions<Boolean> { it == (a == b) }
    return same<E?>(a, b)
}

fun <!VERIFICATION_SKIPPED!>changingArgument<!>(a: Cell, b: Cell) {
    <!UNSUPPORTED_FEATURE!>same(a, b)<!>
}

fun <!VERIFICATION_SKIPPED!>undeclaredArgument<!>(a: Undeclared, b: Undeclared) {
    <!UNSUPPORTED_FEATURE!>inlineSame(a, b)<!>
}

fun <E> <!VERIFICATION_SKIPPED!>unboundedArgument<!>(a: E, b: E) {
    <!UNSUPPORTED_FEATURE!>same(a, b)<!>
}

fun <!VERIFICATION_SKIPPED!>anyArgument<!>(a: Entity, b: Cell) {
    <!UNSUPPORTED_FEATURE!>same<Any>(a, b)<!>
}

fun <@LawfulEquality E> <!VERIFICATION_SKIPPED!>uncheckedCast<!>(a: E, b: Any): Boolean = a == (<!UNSUPPORTED_FEATURE!>b <!UNCHECKED_CAST!>as E<!><!>)

fun <@LawfulEquality E> <!VERIFICATION_SKIPPED!>uncheckedSafeCast<!>(b: Any): E? = <!UNSUPPORTED_FEATURE!>b <!UNCHECKED_CAST!>as? E<!><!>

fun <@LawfulEquality E, F : E> <!VERIFICATION_SKIPPED!>uncheckedCastToBounded<!>(a: F, b: Any): Boolean = a == (<!UNSUPPORTED_FEATURE!>b <!UNCHECKED_CAST!>as F<!><!>)

fun <@LawfulEquality E> <!VIPER_TEXT!>needlessCast<!>(a: E): Boolean = a == (a as E?)

fun <!VERIFICATION_SKIPPED!>reference<!>(): (Cell, Cell) -> Boolean = <!UNSUPPORTED_FEATURE!>::same<!>

open <!VIPER_TEXT!>class Base<!><T> {
    open fun <E> <!VIPER_TEXT!>undeclared<!>(a: E, b: E, t: T): Boolean = true
    open fun <@LawfulEquality E> <!VIPER_TEXT!>declared<!>(a: E, b: E, t: T): Boolean = a == b
    open fun <@LawfulEquality E> <!VIPER_TEXT!>kept<!>(a: E, b: E, t: T): Boolean = a == b
}

<!VIPER_TEXT!>class Derived<!> : Base<Int>() {
    <!INVALID_LAW!>override fun <@LawfulEquality E> <!VIPER_TEXT!>undeclared<!>(a: E, b: E, t: Int): Boolean = a == b<!>
    <!INVALID_LAW!>override fun <E> <!VIPER_TEXT!>declared<!>(a: E, b: E, t: Int): Boolean = true<!>
    override fun <@LawfulEquality E> <!VIPER_TEXT!>kept<!>(a: E, b: E, t: Int): Boolean = b == a
}

interface Declares {
    fun <E> <!VIPER_TEXT!>undeclared<!>(a: E, b: E, t: Int): Boolean
    fun <E> <!VIPER_TEXT!>kept<!>(a: E, b: E, t: Int): Boolean
}

<!INVALID_LAW!><!VIPER_TEXT!>class Inherits<!> : Base<Int>(), Declares<!>

fun <!VERIFICATION_SKIPPED!>memberCall<!>(base: Base<Int>, c: Cell, e: Entity) {
    base.kept(e, e, 1)
    <!UNSUPPORTED_FEATURE!>base.kept(c, c, 1)<!>
}

<!VIPER_TEXT!>class Delegate<!> {
    operator fun <@LawfulEquality E> <!VIPER_TEXT!>getValue<!>(thisRef: E, property: KProperty<*>): Boolean = thisRef == thisRef
}

val Cell.<!VERIFICATION_SKIPPED!>delegated<!>: Boolean by <!UNSUPPORTED_FEATURE, UNSUPPORTED_FEATURE!>Delegate()<!>

fun <!VERIFICATION_SKIPPED!>delegateRead<!>(c: Cell): Boolean = c.delegated

<!VIPER_TEXT!>class Specified<!> {
    fun <@LawfulEquality E> <!VIPER_TEXT!>compare<!>(a: E, b: E): Boolean = a == b

    <!INVALID_SPEC_OF!>@SpecOf("compare")
    fun <E> compareSpec(a: E, b: E) {
        postconditions<Boolean> { it }
    }<!>

    fun <@LawfulEquality E> <!VIPER_TEXT!>reflexive<!>(a: E): Boolean = a == a

    @SpecOf("reflexive")
    fun <@LawfulEquality E> reflexiveSpec(a: E) {
        postconditions<Boolean> { it == (a == a) }
    }
}

val <<!INVALID_LAW!>@LawfulEquality T<!>> T.itself: T <!VIPER_TEXT!>get<!>() = this

<!VIPER_TEXT!>class Box<!><@LawfulEquality E>(val a: E, val b: E) {
    fun <!VIPER_TEXT!>has<!>(e: E): Boolean {
        postconditions<Boolean> { it == (e == a || e == b) }
        return e == a || e == b
    }

    fun <!VIPER_TEXT!>hasKeepingState<!>(e: E, cell: Cell): Boolean {
        val before = cell.value
        val result = e == a || e == b
        verify(cell.value == before)
        return result
    }
}

fun <!VIPER_TEXT!>usesBox<!>(a: Entity, b: Entity, e: Entity) {
    val box = Box(a, b)
    val found = box.has(e)
    verify(found == (e.id == a.id || e.id == b.id))
}

fun <@LawfulEquality E> <!VIPER_TEXT!>forwardsToBox<!>(a: E, b: E) {
    val box = Box(a, b)
    val found = box.has(b)
    verify(found)
}

fun <!VIPER_TEXT!>projectsBox<!>(value: Any): Box<*>? = value as? Box<*>

fun <!VIPER_TEXT!>constructsUnlawfulBox<!>(a: Cell) {
    <!INVALID_LAW!>Box(a, a)<!>
}

fun <!VIPER_TEXT!>namesUnlawfulBox<!>(box: <!INVALID_LAW!>Box<Cell>?<!>) {}

fun <!VIPER_TEXT!>castsBox<!>(value: Any): Box<Int>? = <!INVALID_LAW!>value <!UNCHECKED_CAST!>as? Box<Int><!><!>

open <!VIPER_TEXT!>class OpenBox<!><<!INVALID_LAW!>@LawfulEquality T<!>>(val value: T)

interface Projected<T>

<!INVALID_LAW!><!VIPER_TEXT!>class ExposedBox<!><@LawfulEquality E> : Projected<E><!>

inline fun <reified T> <!VIPER_TEXT!>safeCast<!>(value: Any): T? = value as? T

inline fun <reified T> <!VIPER_TEXT!>isInstance<!>(value: Any): Boolean = value is T

inline fun <reified T : Box<Int>> <!VIPER_TEXT!>forwardsBounded<!>(value: Any): T? = <!INVALID_LAW!>safeCast<T>(value)<!>

inline fun <@LawfulEquality reified T> <!VIPER_TEXT!>forwardsArgument<!>(value: Any): Box<T>? = <!INVALID_LAW!>safeCast<Box<T>>(value)<!>

fun <!VIPER_TEXT!>reifiedCast<!>(): Int {
    val value: Any = Box("a", "b")
    val box = <!INVALID_LAW!>safeCast<Box<Int>>(value)<!>
    return if (box != null) box.a else 0
}

fun <!VIPER_TEXT!>reifiedTypeTest<!>(value: Any): Boolean = <!INVALID_LAW!>isInstance<Box<Int>>(value)<!>

fun <!VIPER_TEXT!>nestedReifiedCast<!>(value: Any): List<Box<Int>>? = <!INVALID_LAW!>safeCast(value)<!>

fun <!VERIFICATION_SKIPPED!>reifiedReference<!>(): (Any) -> Box<Int>? = <!INVALID_LAW, UNSUPPORTED_FEATURE!>::safeCast<!>

<!VIPER_TEXT!>class Source<!>(val value: Any)

inline operator fun <reified T> Source.<!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: KProperty<*>): T = value as T

val <!VIPER_TEXT!>delegatedBox<!>: Box<Int> by <!INVALID_LAW!>Source(Box("a", "b"))<!>

fun <!VIPER_TEXT!>reifiedStar<!>(value: Any): Box<*>? = safeCast<Box<*>>(value)

fun <!VIPER_TEXT!>arrayOfBoxes<!>(size: Int): Array<Box<Int>?> {
    preconditions { size >= 0 }
    return arrayOfNulls<Box<Int>>(size)
}

fun <!VIPER_TEXT!>boundReferenceToBox<!>(box: Box<Entity>, e: Entity, f: Entity) {
    preconditions { e.id == f.id }
    val has = box::has
    val first = has(e)
    val second = has(f)
    verify(first == second)
}

fun <!VIPER_TEXT!>unboundReferenceToBox<!>(box: Box<Entity>, e: Entity, f: Entity) {
    preconditions { e.id == f.id }
    val has = Box<Entity>::has
    val first = has(box, e)
    val second = has(box, f)
    verify(first == second)
}

<!VIPER_TEXT!>class Fixed<!><@LawfulEquality E>(val expected: E) {
    operator fun <!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: KProperty<*>): E {
        postconditions<E> { it == expected }
        return expected
    }

    operator fun <!VIPER_TEXT!>setValue<!>(thisRef: Any?, property: KProperty<*>, value: E) {
        postconditions<Unit> { value == expected }
        if (value != expected) throw IllegalStateException()
    }
}

fun <!VIPER_TEXT!>readsDelegate<!>(fixed: Fixed<Entity>) {
    val delegated by fixed
    val first = delegated
    val second = delegated
    verify(first.id == second.id)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first === second<!>)
}

fun <!VIPER_TEXT!>writesDelegate<!>(fixed: Fixed<Entity>, e: Entity, f: Entity) {
    var delegated by fixed
    delegated = e
    delegated = f
    verify(e.id == f.id)
}

<!VIPER_TEXT!>class Matching<!><@LawfulEquality E>(val expected: E) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean {
        postconditions<Boolean> { it == (expected == other) }
        return expected == other
    }

    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

fun <!VIPER_TEXT!>comparesMatching<!>(matching: Matching<Entity>, e: Any, f: Any) {
    preconditions { e is Entity && f is Entity && e.id == f.id }
    val first = matching == e
    val second = matching == f
    verify(first == second)
}

fun <!VIPER_TEXT!>dropsNull<!>(box: Box<Int>?): Box<Int> {
    preconditions { box != null }
    return box as Box<Int>
}

fun <!VIPER_TEXT!>changesArgument<!>(box: Box<String>?): Box<Int>? = <!INVALID_LAW!>box <!UNCHECKED_CAST!>as? Box<Int><!><!>

fun <@LawfulEquality E> <!VIPER_TEXT!>dropsNullOfGeneric<!>(box: Box<E>?): Box<E>? = box <!USELESS_CAST!>as? Box<E><!>
