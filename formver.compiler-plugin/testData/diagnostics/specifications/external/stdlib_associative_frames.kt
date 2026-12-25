// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Iterable.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Collections.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/AssociativeCollections.kt
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Inventory<!>(val stock: @Unique MutableMap<Int, Int>) {
    @Unique @Borrowed fun <!VIPER_TEXT!>restock<!>(item: Int, qty: Int) {
        postconditions<Unit> { stock[item] == qty }
        stock.put(item, qty)
    }

    @Unique @Borrowed fun <!VIPER_TEXT!>restockKeepsOthers<!>(item: Int, other: Int, qty: Int) {
        preconditions { item != other }
        postconditions<Unit> { stock[other] == old(stock[other]) }
        stock.put(item, qty)
    }

    @Unique @Borrowed fun <!VIPER_TEXT!>restockChangesAnother<!>(item: Int, other: Int, qty: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
        preconditions { item != other }
        postconditions<Unit> { stock[other] == old(stock[other]) }
        stock.put(other, qty)
    }<!>
}

fun <!VIPER_TEXT!>setKeepsOthers<!>(s: @Unique @Borrowed MutableSet<Int>, a: Int, b: Int) {
    preconditions { a != b && s.contains(b) }
    postconditions<Unit> { s.contains(b) }
    s.add(a)
    s.remove(a)
}

fun <!VIPER_TEXT!>setRemovesAnother<!>(s: @Unique @Borrowed MutableSet<Int>, a: Int, b: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { a != b && s.contains(b) }
    postconditions<Unit> { s.contains(b) }
    s.add(a)
    s.remove(b)
}<!>

fun <!VIPER_TEXT!>mapSetRemove<!>(m: @Unique @Borrowed MutableMap<String, Int?>, a: String, b: String) {
    preconditions { a != b }
    postconditions<Unit> { m[b] == old(m[b]); m.containsKey(b) == old(m.containsKey(b)) }
    m[a] = null
    m.remove(a)
    refute(false)
}

fun <!VIPER_TEXT!>nullIsNotAbsent<!>(m: @Unique @Borrowed MutableMap<Int?, Int?>, k: Int) {
    m.put(null, null)
    m.put(k, 1)
    verify(m.containsKey(null) && m[null] == null)
    m.remove(null)
    verify(!m.containsKey(null) && m[k] == 1)
    refute(false)
}

fun <!VIPER_TEXT!>sameKeyMayChange<!>(m: @Unique @Borrowed MutableMap<Int, Int>, a: Int, b: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}<!>

<!VIPER_TEXT!>enum class Color<!> { RED, GREEN }
<!VIPER_TEXT!>class Node<!>(var weight: Int)
data <!VIPER_TEXT!>class Point<!>(val x: Int, val y: Int)
data <!VIPER_TEXT!>class Edge<!>(val from: Point?, val color: Color, val node: Node)

fun <!VIPER_TEXT!>enumKeys<!>(m: @Unique @Borrowed MutableMap<Color, Int>, a: Color, b: Color) {
    preconditions { a != b }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}

fun <!VIPER_TEXT!>identityKeys<!>(m: @Unique @Borrowed MutableMap<Node, Int>, a: Node, b: Node) {
    preconditions { a !== b }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}

fun <!VIPER_TEXT!>dataKeys<!>(m: @Unique @Borrowed MutableMap<Point, Int>, a: Point, b: Point) {
    preconditions { a != b }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}

fun <!VIPER_TEXT!>distinctDataMayBeEqual<!>(m: @Unique @Borrowed MutableMap<Point, Int>, a: Point, b: Point) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { a !== b }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}<!>

fun <!VIPER_TEXT!>nestedDataKeys<!>(s: @Unique @Borrowed MutableSet<Edge>, a: Edge, b: Edge) {
    preconditions { a.color != b.color && s.contains(b) }
    postconditions<Unit> { s.contains(b) }
    s.add(a)
}

fun <!VIPER_TEXT!>unsignedKeys<!>(m: @Unique @Borrowed MutableMap<UInt, Int>, a: UInt, b: UInt) {
    preconditions { a != b }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}

data <!VIPER_TEXT!>class Cell<!>(var x: Int)
data <!VIPER_TEXT!>class Holder<!>(val cell: Cell)
data <!VIPER_TEXT!>class Tagged<!>(val tag: Any)
<!VIPER_TEXT!>class ByRemainder<!>(val v: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is ByRemainder && other.v % 2 == v % 2
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = v % 2
}

fun <!VIPER_TEXT!>keysOfTwoTypes<!>(m: @Unique @Borrowed MutableMap<Any, Int>, a: Node, b: Int, key: Any) {
    preconditions { b != key && key === a }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}

fun <!VIPER_TEXT!>changingKeys<!>(m: @Unique @Borrowed MutableMap<Any, Int>, a: Cell, b: Int, key: Any) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { b != key && key === a }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}<!>

fun <!VIPER_TEXT!>nestedChangingKeys<!>(m: @Unique @Borrowed MutableMap<Any, Int>, a: Holder, b: Int, key: Any) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { b != key && key === a }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}<!>

fun <!VIPER_TEXT!>openComponentKeys<!>(m: @Unique @Borrowed MutableMap<Any, Int>, a: Tagged, b: Int, key: Any) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { b != key && key === a }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}<!>

fun <!VIPER_TEXT!>declaredEqualsKeys<!>(m: @Unique @Borrowed MutableMap<Any, Int>, a: ByRemainder, b: Int, key: Any) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { b != key && key === a }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}<!>

fun <K> <!VIPER_TEXT!>genericKeys<!>(m: @Unique @Borrowed MutableMap<Any?, Int>, a: K, b: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { b != a }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}<!>

fun <!VIPER_TEXT!>cleared<!>(m: @Unique @Borrowed MutableMap<Int, Int>, s: @Unique @Borrowed MutableSet<Int>, k: Int) {
    m.clear()
    s.clear()
    verify(m.size == 0 && !m.containsKey(k) && m[k] == null)
    verify(s.size == 0 && !s.contains(k))
    refute(false)
}

interface Tag
<!VIPER_TEXT!>enum class Suit<!> : Tag { CLUBS, HEARTS }
data <!VIPER_TEXT!>class Slot<!>(var x: Int) : Tag

fun <K> <!VIPER_TEXT!>secondBoundHasIdentity<!>(
    s: @Unique @Borrowed MutableSet<K>, k: K, tags: @Unique @Borrowed MutableSet<Tag>, a: Slot, b: Suit, tag: Tag,
) where K : Tag, K : Suit <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { b != tag && tag === a }
    postconditions<Unit> { tags.contains(b) == old(tags.contains(b)) }
    s.add(k)
    tags.add(a)
}<!>

typealias Grid = MutableMap<Point, Int>
interface PointIndex : MutableMap<Point, Int>

fun <!VIPER_TEXT!>aliasedMap<!>(m: @Unique @Borrowed Grid, a: Point, b: Point) {
    preconditions { a != b }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}

fun <!VIPER_TEXT!>mapSubtype<!>(m: @Unique @Borrowed PointIndex, a: Point, b: Point) {
    preconditions { a != b }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}

fun <!VIPER_TEXT!>openKeyType<!>(m: @Unique @Borrowed MutableMap<Any, Int>, a: Point, b: Point) {
    preconditions { a != b }
    postconditions<Unit> { m[b] == old(m[b]) }
    m.put(a, 1)
}
