// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Registry<!> { var last: Any? = null }

<!VIPER_TEXT!>class Counted<!>(val registry: Registry) {
    var n = 0
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean { registry.last = this; n = n + 1; return false }
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

<!VIPER_TEXT!>class HashCounted<!> {
    var n = 0
    override fun <!VIPER_TEXT!>hashCode<!>(): Int { n = n + 1; return 0 }
}

<!VIPER_TEXT!>class Pinned<!> {
    var n = 0
    <!INVALID_OBSERVER, UNSUPPORTED_FEATURE!>@Pure override fun <!VERIFICATION_SKIPPED!>equals<!>(other: Any?): Boolean = false<!>
    <!INVALID_OBSERVER, UNSUPPORTED_FEATURE!>@Pure override fun <!VERIFICATION_SKIPPED!>hashCode<!>(): Int = 0<!>
}

<!VIPER_TEXT!>class Plain<!> { var n = 0 }

data <!VIPER_TEXT!>class Wrapped<!>(var n: Int, val key: Counted)

data <!VIPER_TEXT!>class Point<!>(var n: Int)

sealed <!VIPER_TEXT!>class Shape<!> { var n = 0 }
<!VIPER_TEXT!>class Round<!> : Shape() { override fun <!VIPER_TEXT!>hashCode<!>(): Int { n = 1; return 0 } }

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedList<!>(list: List<Counted>, q: @Unique Counted) {
    <!UNCHECKED_LIBRARY_CALL!>list.contains(q)<!>
    verify(<!INVALID_MOVED_ACCESS!>q<!>.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>ownedMap<!>(map: @Unique MutableMap<Counted, Int>, q: @Unique Counted) {
    q.n = 0
    val found = <!UNCHECKED_LIBRARY_CALL!>map[q]<!>
    verify(<!INVALID_MOVED_ACCESS!>q<!>.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedQuery<!>(list: List<Counted>, q: @Unique @Borrowed Counted) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
    <!UNCHECKED_LIBRARY_CALL!>list.indexOf(<!LOCALITY_MISMATCH!>q<!>)<!>
}<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>hashedQuery<!>(set: Set<HashCounted>, q: @Unique HashCounted) {
    q.n = 0
    val found = <!UNCHECKED_LIBRARY_CALL!>q in set<!>
    verify(<!INVALID_MOVED_ACCESS!>q<!>.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>componentQuery<!>(map: Map<Int, Wrapped>, q: @Unique Wrapped) {
    <!UNCHECKED_LIBRARY_CALL!>map.containsValue(q)<!>
    verify(<!INVALID_MOVED_ACCESS!>q<!>.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sealedQuery<!>(map: Map<Shape, Int>, q: @Unique Shape) {
    <!UNCHECKED_LIBRARY_CALL!>map.containsKey(q)<!>
    verify(<!INVALID_MOVED_ACCESS!>q<!>.n == 0)
}

fun <!VIPER_TEXT!>inferredQuery<!>(list: @Unique MutableList<Counted>) {
    val q = Counted(Registry())
    q.n = 0
    <!OPAQUE_CALL!>list.contains(q)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>q.n == 0<!>)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>insertsMissing<!>(map: @Unique MutableMap<Counted, Int>, q: @Unique Counted) {
    q.n = 0
    <!UNCHECKED_LIBRARY_CALL!>map.getOrPut(q) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!INVALID_MOVED_ACCESS!>q.n<!> == 0<!>); 1 }<!>
}

fun <!VIPER_TEXT!>insertsMissingUnread<!>(map: @Unique MutableMap<Counted, Int>, q: @Unique Counted): Int = <!OPAQUE_CALL!>map.getOrPut(q) { 1 }<!>

fun <!VIPER_TEXT!>keepsReceiver<!>(list: @Unique MutableList<Counted>, q: @Unique Counted) {
    val size = list.size
    <!OPAQUE_CALL!>list.contains(q)<!>
    verify(list.size == size)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>list.size == 0<!>)
}

fun <!VIPER_TEXT!>identityQuery<!>(map: Map<Plain, Int>, q: @Unique Plain) {
    q.n = 0
    <!UNCHECKED_LIBRARY_CALL!>map.containsKey(q)<!>
    verify(q.n == 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>q.n == 1<!>)
}

fun <!VIPER_TEXT!>pureQuery<!>(list: List<Pinned>, q: @Unique Pinned) {
    q.n = 0
    <!UNCHECKED_LIBRARY_CALL!>list.contains(q)<!>
    verify(q.n == 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>q.n == 1<!>)
}

fun <!VIPER_TEXT!>generatedQuery<!>(set: Set<Point>, q: @Unique Point) {
    q.n = 0
    <!UNCHECKED_LIBRARY_CALL!>set.contains(q)<!>
    verify(q.n == 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>q.n == 1<!>)
}
