// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

@LawfulEquality
<!VIPER_TEXT!>class Entity<!>(val id: Int, val label: String) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Entity && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = id
}

@LawfulEquality
<!VIPER_TEXT!>class Address<!>(val street: String, val number: Int, val owner: Entity?) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean =
        this === other || other is Address && other.street == street && other.number == number && other.owner == owner
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 31 * (31 * street.hashCode() + number) + (owner?.hashCode() ?: 0)
}

<!VIPER_TEXT!>class Token<!>

@LawfulEquality
<!VIPER_TEXT!>class ByToken<!>(val token: Token) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is ByToken && other.token == token
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = token.hashCode()
}

@LawfulEquality
<!VIPER_TEXT!>class NotReflexive<!>(val v: Int) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is NotReflexive && v != 0 && other.v == v<!>
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

@LawfulEquality
<!VIPER_TEXT!>class NotSymmetric<!>(val v: Int) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is NotSymmetric && other.v <= v<!>
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

@LawfulEquality
<!VIPER_TEXT!>class NotTransitive<!>(val v: Int) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is NotTransitive && (other.v == v || other.v == 0 || v == 0)<!>
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

@LawfulEquality
<!VIPER_TEXT!>class EqualsAll<!> {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = true<!>
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

@LawfulEquality
<!VIPER_TEXT!>class HashDisagrees<!>(val v: Int, val w: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is HashDisagrees && other.v == v
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!VIPER_TEXT!>hashCode<!>(): Int = w<!>
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>@LawfulEquality
<!VIPER_TEXT!>class PartialEquals<!>(val v: Int) {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>equals<!>(other: Any?): Boolean {
        preconditions { other != null }
        return other is PartialEquals && other.v == v
    }
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = v
}<!>

@LawfulEquality
<!VIPER_TEXT!>class Mutable<!>(var v: Int) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED, VIPER_VERIFICATION_ERROR!>override fun <!VERIFICATION_SKIPPED!>equals<!>(other: Any?): Boolean = other is Mutable && <!UNSUPPORTED_OWNERSHIP!>other.v<!> == <!UNSUPPORTED_OWNERSHIP!>v<!><!>
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

<!INVALID_LAW!>@LawfulEquality
<!VIPER_TEXT!>class NoHashCode<!>(val v: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is NoHashCode && other.v == v
}<!>

<!INVALID_LAW!>@LawfulEquality
open <!VIPER_TEXT!>class Open<!>(val v: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Open && other.v == v
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = v
}<!>

@LawfulEquality
<!VIPER_TEXT!>class Contradictory<!>(val v: Int) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!MISSING_TERMINATION_MEASURE, VERIFICATION_SKIPPED, VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Contradictory && !(this == other)<!>
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

fun <!VIPER_TEXT!>usesContradictory<!>(a: Contradictory) {
    val same = a == a
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}

@LawfulEquality
<!VIPER_TEXT!>class Chain<!>(val v: Int, val next: Chain?) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!MISSING_TERMINATION_MEASURE, VERIFICATION_SKIPPED, VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Chain && other.v == v && other.next == next<!>
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!MISSING_TERMINATION_MEASURE, VERIFICATION_SKIPPED, VIPER_TEXT!>hashCode<!>(): Int = v + (next?.hashCode() ?: 0)<!>
}

<!VIPER_TEXT!>class Undeclared<!>(val id: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Undeclared && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = id
}

fun <!VIPER_TEXT!>equalById<!>(a: Entity, b: Entity) {
    preconditions { a.id == b.id }
    verify(a == b)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a === b<!>)
}

fun <!VIPER_TEXT!>differentIds<!>(a: Entity, b: Entity) {
    preconditions { a.id != b.id }
    verify(a != b)
}

fun <!VIPER_TEXT!>searchesAgree<!>(list: @Unique @Borrowed List<Entity>, e: Entity) {
    val first = list.contains(e)
    val second = list.contains(e)
    verify(first == second)
}

fun <!VIPER_TEXT!>undeclaredSearches<!>(list: @Unique @Borrowed List<Undeclared>, e: Undeclared) {
    val first = <!OPAQUE_CALL!>list.contains(e)<!>
    val second = <!OPAQUE_CALL!>list.contains(e)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
}

fun <!VIPER_TEXT!>otherKeyKept<!>(map: @Unique MutableMap<Entity, Int>, a: Entity, b: Entity) {
    preconditions { a.id != b.id }
    val before = map.containsKey(b)
    map.put(a, 1)
    verify(map.containsKey(b) == before)
}

fun <!VIPER_TEXT!>equalKeyMayChange<!>(map: @Unique MutableMap<Entity, Int>, a: Entity, b: Entity) {
    preconditions { a.id == b.id }
    val before = map.containsKey(b)
    map.put(a, 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>map.containsKey(b) == before<!>)
}

data <!VIPER_TEXT!>class Tagged<!>(val entity: Entity, val tag: Int)

fun <!VIPER_TEXT!>otherTaggedKept<!>(set: @Unique MutableSet<Tagged>, a: Tagged, b: Tagged) {
    preconditions { a.entity.id != b.entity.id }
    val before = set.contains(b)
    set.add(a)
    verify(set.contains(b) == before)
}

fun <!VIPER_TEXT!>equalTaggedMayChange<!>(set: @Unique MutableSet<Tagged>, a: Tagged, b: Tagged) {
    preconditions { a.entity.id == b.entity.id && a.tag == b.tag }
    val before = set.contains(b)
    set.add(a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>set.contains(b) == before<!>)
}

<!VIPER_TEXT!>class OnlyHashCode<!>(var v: Int) {
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = v
}

fun <!VIPER_TEXT!>changedHashCode<!>(set: @Unique @Borrowed Set<OnlyHashCode>, e: OnlyHashCode) {
    val before = <!OPAQUE_CALL!>set.contains(e)<!>
    e.v = e.v + 1
    val after = <!OPAQUE_CALL!>set.contains(e)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>after == before<!>)
}
