// FULL_JDK
// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>effect<!>() {}

@LawfulEquality
<!VIPER_TEXT!>class Entity<!>(val id: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Entity && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = id
}

@LawfulEquality
<!VIPER_TEXT!>class Wrapped<!><@LawfulEquality E>(val value: E) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Wrapped<*> && value == other.value
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = value.hashCode()
}

@LawfulEquality
<!VIPER_TEXT!>class Disagreeing<!><@LawfulEquality E>(val value: E, val tag: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Disagreeing<*> && value == other.value
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!VIPER_TEXT!>hashCode<!>(): Int = value.hashCode() + tag<!>
}

<!VIPER_TEXT!>class Token<!>

<!VIPER_TEXT!>class Cell<!>(var value: Int)

<!VIPER_TEXT!>class Undeclared<!>(val id: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Undeclared && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = id
}

<!VIPER_TEXT!>class Owner<!>(var token: Token?)

@LawfulEquality
class Retiring<!VERIFICATION_SKIPPED!>(val owner: Owner)<!> {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Retiring
    <!PURITY_VIOLATION, PURITY_VIOLATION!>override fun <!VERIFICATION_SKIPPED!>hashCode<!>(): Int {
        owner.token = null
        return 0
    }<!>
}

fun <@LawfulEquality E> <!VIPER_TEXT!>equalValuesShareHash<!>(a: E, b: E?) {
    preconditions { a == b }
    verify(a.hashCode() == b.hashCode())
}

fun <@LawfulEquality E> <!VIPER_TEXT!>sharedHashIsNotEquality<!>(a: E, b: E) {
    preconditions { a.hashCode() == b.hashCode() }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>nullHash<!>(a: E?) {
    preconditions { a == null }
    verify(a.hashCode() == 0)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>executedHash<!>(a: E): Int {
    postconditions<Int> { it == a.hashCode() }
    return a.hashCode()
}

fun <@LawfulEquality E> <!VIPER_TEXT!>lawfulHashKeepsOwner<!>(owner: Owner, token: Token, e: E): Int {
    preconditions { owner.token === token }
    val hash = try { e.hashCode() } catch (x: Exception) { return -1 }
    verify(owner.token === token)
    return hash
}

fun <E> <!VIPER_TEXT!>unknownHashMayRetireToken<!>(owner: Owner, token: Token, e: E): Int {
    preconditions { owner.token === token }
    val hash = <!OPAQUE_CALL!>e.hashCode()<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>owner.token === token<!>)
    return hash
}

fun <E> <!VERIFICATION_SKIPPED!>unknownHashInContract<!>(a: E) {
    preconditions { <!OPAQUE_CALL, UNSUPPORTED_FEATURE!>a.hashCode()<!> == 0 }
}

fun <@LawfulEquality E : <!FINAL_UPPER_BOUND!>Entity<!>> <!VIPER_TEXT!>boundedHash<!>(a: E, b: E) {
    preconditions { a == b }
    verify(a.hashCode() == b.hashCode() && a.hashCode() == a.id)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>takesHash<!>(hash: Int, e: E) {
    preconditions { hash == e.hashCode() }
}

fun <!VIPER_TEXT!>passesHashes<!>(e: Entity, s: String?, i: Int) {
    preconditions { i == s.hashCode() }
    takesHash(e.hashCode(), e)
    takesHash(e.id, e)
    takesHash(i, s)
    takesHash(0, null as String?)
}

fun <!VIPER_TEXT!>passesWrongHash<!>(e: Entity, f: Entity) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>takesHash(e.id, f)<!>
}

fun <!VERIFICATION_SKIPPED!>undeclaredHash<!>(u: Undeclared) {
    <!UNSUPPORTED_FEATURE!>takesHash(u.id, u)<!>
}

fun <@LawfulEquality E> <!VIPER_TEXT!>searchOwned<!>(arr: @Unique @Borrowed Array<E>, e: E): Int {
    postconditions<Int> { r ->
        r == arr.indexOf(e)
        (r >= 0) == (e in arr)
        r >= -1 && r < arr.size
        (r >= 0) implies (arr[r] == e)
        forAll<Int> { (0 <= it && it < r) implies (arr[it] != e) }
        (r == -1) implies forAll<Int> { (0 <= it && it < arr.size) implies (arr[it] != e) }
        forAll<Int> { (0 <= it && it < arr.size) implies (arr[it] === old(arr[it])) }
    }
    return arr.indexOf(e)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>findsPresent<!>(arr: @Unique @Borrowed Array<E>, e: E, f: E, i: Int) {
    preconditions { 0 <= i && i < arr.size && arr[i] == e && e == f }
    val found = f in arr
    verify(found && arr.indexOf(f) <= i)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>arr.indexOf(f) == i<!>)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>foundIsNotIdentical<!>(arr: @Unique @Borrowed Array<E>, e: E) {
    preconditions { e in arr }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>arr[arr.indexOf(e)] === e<!>)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>searchFollowsWrite<!>(arr: @Unique @Borrowed Array<E>, e: E) {
    preconditions { arr.size > 0 && e !in arr }
    arr[0] = e
    verify(arr.contains(e) && arr.indexOf(e) == 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>e !in arr<!>)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>sharedSearchKept<!>(arr: Array<Any?>, e: E): Boolean {
    postconditions<Boolean> { it == (e in arr) }
    val found = e in arr
    val again = arr.contains(e)
    verify(found == again)
    return again
}

fun <@LawfulEquality E> <!VIPER_TEXT!>sharedSearchAfterCall<!>(arr: Array<Any?>, e: E) {
    val before = arr.indexOf(e)
    effect()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before == arr.indexOf(e)<!>)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>sharedSearchAfterAliasWrite<!>(arr: Array<Any?>, other: Array<Any?>, e: E) {
    preconditions { other.size > 0 }
    val before = e in arr
    other[0] = null
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>before == (e in arr)<!>)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>sharedSearchAfterDistinctWrite<!>(arr: Array<Any?>, other: Array<Any?>, e: E) {
    preconditions { other.size > 0 && arr !== other }
    val before = e in arr
    other[0] = null
    verify(before == (e in arr))
}

fun <@LawfulEquality E> <!VIPER_TEXT!>searchKeepsState<!>(arr: Array<Any?>, e: E, cell: Cell): Int {
    val before = cell.value
    val index = try { arr.indexOf(e) } catch (x: Exception) { return -2 }
    verify(cell.value == before && index >= -1)
    return index
}

fun <E> <!VIPER_TEXT!>unknownSearch<!>(arr: Array<Any?>, e: E, cell: Cell) {
    val before = cell.value
    val found = <!OPAQUE_CALL!>e in arr<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>cell.value == before<!>)
}

fun <E> <!VERIFICATION_SKIPPED!>unknownSearchInContract<!>(arr: @Unique @Borrowed Array<E>, e: E) {
    preconditions { <!UNSUPPORTED_FEATURE!>e in arr<!> }
}

fun <E> <!VIPER_TEXT!>unknownIndexBounds<!>(arr: @Unique @Borrowed Array<E>, shared: Array<E>, e: E) {
    val i = <!OPAQUE_CALL!>arr.indexOf(e)<!>
    if (i != -1) arr[i] = e
    val j = <!OPAQUE_CALL!>shared.indexOf(e)<!>
    if (j != -1) shared[j]
    verify(-1 <= i && i < arr.size && -1 <= j && j < shared.size)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>i >= 0<!>)
}

fun <E> <!VIPER_TEXT!>unknownIndexReassigned<!>(
    ref: java.util.concurrent.atomic.AtomicReference<Array<E>>, empty: Array<E>, e: E,
) {
    preconditions { empty.size == 0 }
    var arr = <!OPAQUE_CALL!>ref.get()<!>
    val i = <!OPAQUE_CALL!>arr.indexOf(run { arr = empty; e })<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>i == -1<!>)
}

fun <!VIPER_TEXT!>unknownSearchKeepsOwned<!>(arr: @Unique @Borrowed Array<Undeclared>, e: Undeclared) {
    preconditions { arr.size > 0 }
    val before = arr[0]
    val first = <!OPAQUE_CALL!>arr.indexOf(e)<!>
    verify(arr[0] === before)
    val second = <!OPAQUE_CALL!>arr.indexOf(e)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
}

fun <!VIPER_TEXT!>entitySearch<!>(arr: @Unique @Borrowed Array<Entity>, e: Entity) {
    preconditions { arr.size == 2 && arr[0].id == 1 && arr[1].id == 2 && e.id == 2 }
    val second = arr[1]
    verify(arr.indexOf(e) == 1)
    val found = searchOwned(arr, e)
    verify(arr[1] === second && found >= 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>arr[0].id == 2<!>)
}

fun <!VIPER_TEXT!>tokenSearch<!>(arr: Array<Token?>, t: Token) {
    val found = arr.indexOf(t)
    if (found >= 0) verify(arr[found] === t)
    if (null in arr) verify(arr[arr.indexOf(null)] === null)
}

fun <!VIPER_TEXT!>intSearch<!>(arr: @Unique @Borrowed IntArray, k: Int) {
    preconditions { arr.size == 3 && arr[0] == 1 && arr[1] == 5 && arr[2] == 5 && k < 100 }
    val found = arr.indexOf(5)
    verify(found == 1 && k + 1 !in arr == (k != 0 && k != 4))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>found == 2<!>)
}

fun <!VIPER_TEXT!>sharedCharSearch<!>(arr: CharArray, other: CharArray, c: Char) {
    preconditions { other.size > 0 }
    val found = arr.indexOf(c)
    if (found >= 0) {
        verify(arr[found] == c && c in arr)
        other[0] = c
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>arr.indexOf(c) == found<!>)
    }
}

fun <!VIPER_TEXT!>floatingSearch<!>(arr: @Unique @Borrowed Array<Double>, d: Double) {
    val found = d in arr
    verify(found == (d in arr))
    if (found) verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d == arr[arr.indexOf(d)]<!>)
}

@Pure
fun <@LawfulEquality E> <!VIPER_TEXT!>holds<!>(arr: @Unique @Borrowed Array<E>, e: E): Boolean = arr.contains(e)

@Pure
fun <@LawfulEquality E> <!VERIFICATION_SKIPPED!>holdsShared<!>(arr: Array<E>, e: E): Boolean = <!UNSUPPORTED_OWNERSHIP!>e in arr<!>

fun <@LawfulEquality E> <!VIPER_TEXT!>usesHolds<!>(arr: @Unique @Borrowed Array<E>, e: E): Boolean {
    postconditions<Boolean> { it == holds(arr, e) }
    return e in arr
}

fun <@LawfulEquality E> <!VIPER_TEXT!>replaceFirst<!>(arr: @Unique @Borrowed Array<E>, e: E) {
    preconditions { arr.size > 0 }
    postconditions<Unit> { forAll<E> { y -> (y in arr) implies (y == e || old(y in arr)) } }
    arr[0] = e
}

fun <@LawfulEquality E> <!VIPER_TEXT!>replaceMayRemove<!>(arr: @Unique @Borrowed Array<E>, e: E) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { arr.size > 0 }
    postconditions<Unit> { forAll<E> { y -> old(y in arr) implies (y in arr) } }
    arr[0] = e
}<!>

fun <@LawfulEquality E> <!VIPER_TEXT!>searchInLoop<!>(arr: @Unique @Borrowed Array<E>, e: E) {
    preconditions { e in arr }
    var i = 0
    while (i < arr.size) {
        if (e in arr) i = arr.size
    }
    verify(e in arr)
}

fun <@LawfulEquality E> <!VIPER_TEXT!>writeInLoop<!>(arr: @Unique @Borrowed Array<E>, e: E, f: E) {
    preconditions { e in arr }
    var i = 0
    while (i < arr.size) {
        loopInvariants { 0 <= i && i <= arr.size }
        arr[i] = f
        i++
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>e in arr<!>)
}
