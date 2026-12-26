// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Custom<!> {
    var n = 0
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = true
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

<!VIPER_TEXT!>class Plain<!>(var n: Int)

data <!VIPER_TEXT!>class Point<!>(var x: Int)

data <!VIPER_TEXT!>class Fixed<!>(val x: Int)

data <!VIPER_TEXT!>class Line<!>(var start: Point)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>moved<!>(o: Any) {
    val a: @Unique Custom = Custom()
    val r = a == o
    verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>movedOnTheRight<!>(o: Any) {
    val a: @Unique Custom = Custom()
    val r = o == a
    verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 0)
}

fun <!VIPER_TEXT!>reassigned<!>(o: Any) {
    var a: @Unique Custom = Custom()
    val r = a == o
    a = Custom()
    a.n = 1
    verify(a.n == 1)
}

fun <!VIPER_TEXT!>reassignedFalse<!>(o: Any) {
    var a: @Unique Custom = Custom()
    val r = a == o
    a = Custom()
    a.n = 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 0<!>)
}

fun <!VIPER_TEXT!>otherKept<!>(o: Any) {
    val a: @Unique Custom = Custom()
    val p: @Unique Plain = Plain(1)
    val r = a == o
    verify(p.n == 1)
}

fun <!VIPER_TEXT!>otherKeptFalse<!>(o: Any) {
    val a: @Unique Custom = Custom()
    val p: @Unique Plain = Plain(1)
    val r = a == o
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.n == 2<!>)
}

fun <!VIPER_TEXT!>dataKeepsOwnership<!>(q: Point) {
    val p: @Unique Point = Point(1)
    val r = p == q
    verify(p.x == 1)
}

fun <!VIPER_TEXT!>dataVarUnknown<!>() {
    val p: @Unique Point = Point(1)
    val q: @Unique Point = Point(1)
    val r = p == q
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r<!>)
}

fun <!VIPER_TEXT!>dataVarUnequal<!>() {
    val p: @Unique Point = Point(1)
    p.x = 2
    val q: @Unique Point = Point(1)
    val r = p == q
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r<!>)
}

fun <!VIPER_TEXT!>dataValKnown<!>() {
    val p: @Unique Fixed = Fixed(1)
    val q: @Unique Fixed = Fixed(1)
    val r = p == q
    verify(r)
}

fun <!VIPER_TEXT!>dataValUnequal<!>() {
    val p: @Unique Fixed = Fixed(1)
    val q: @Unique Fixed = Fixed(2)
    val r = p == q
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r<!>)
}

fun <!VIPER_TEXT!>nestedWritten<!>(l: Line) {
    val m: @Unique Line = Line(Point(1))
    m.start.x = 2
    val r = m == l
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!r<!>)
}

@LawfulEquality
<!VIPER_TEXT!>class Entity<!>(val id: Int, var note: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Entity && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = id
}

fun <!VIPER_TEXT!>lawfulKeepsOwnership<!>(o: Any) {
    val a: @Unique Entity = Entity(1, 2)
    val r = a == o
    a.note = 3
    verify(a.note == 3)
}

fun <!VIPER_TEXT!>lawfulRightOperand<!>(b: Entity) {
    val a: @Unique Entity = Entity(1, 2)
    val r = b == a
    verify(a.note == 2)
}

fun <!VIPER_TEXT!>lawfulFalse<!>(b: Entity) {
    val a: @Unique Entity = Entity(1, 2)
    val r = b == a
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r<!>)
}
