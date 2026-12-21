// DIAGNOSTIC_KINDS
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Locked<!>(
    @get:Synchronized @set:Synchronized var both: Int,
    @get:Synchronized var getter: Int,
    @set:Synchronized var setter: Int,
    @get:Synchronized val fixed: Int,
) {
    var written: Int = 0
        @Synchronized get
        @Synchronized set
}

fun <!VIPER_TEXT!>repeatedReads<!>(c: Locked) {
    val first = c.both
    val second = c.both
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
}

fun <!VIPER_TEXT!>readKeepsOthers<!>(c: Locked, d: Cell) {
    d.n = 1
    val read = c.both
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

fun <!VIPER_TEXT!>getterOnly<!>(c: Locked, d: Cell) {
    d.n = 1
    val read = c.getter
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

fun <!VIPER_TEXT!>getterOnlyWrite<!>(c: Locked) {
    c.getter = 1
    val read = c.getter
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>read == 1<!>)
}

fun <!VIPER_TEXT!>setterOnly<!>(c: Locked, d: Cell) {
    d.n = 1
    c.setter = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

fun <!VIPER_TEXT!>setterOnlyRead<!>(c: Locked) {
    val first = c.setter
    val second = c.setter
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
}

fun <!VIPER_TEXT!>writtenOnAccessor<!>(c: Locked, d: Cell) {
    d.n = 1
    val read = c.written
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

fun <!VIPER_TEXT!>writtenOnAccessorWrite<!>(c: Locked, d: Cell) {
    d.n = 1
    c.written = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

fun <!VIPER_TEXT!>readOnlyProperty<!>(c: Locked, d: Cell) {
    d.n = 1
    val read = c.fixed
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

fun <!VIPER_TEXT!>readOnlyPropertyValue<!>(c: Locked) {
    preconditions { c.fixed == 1 }
    val read = c.fixed
    verify(read == 1)
}

fun <!VIPER_TEXT!>ownedLock<!>(c: @Unique Locked, d: Cell) {
    d.n = 1
    c.both = 2
    verify(c.both == 2)
    verify(d.n == 1)
}

fun <!VERIFICATION_SKIPPED!>contract<!>(c: Locked) {
    postconditions<Unit> { <!UNSUPPORTED_OWNERSHIP!>c.both<!> == old(<!UNSUPPORTED_OWNERSHIP!>c.both<!>) }
}

@get:Synchronized
var top: Int = 0

fun <!VIPER_TEXT!>topLevelRead<!>(d: Cell) {
    d.n = 1
    val read = <!OPAQUE_CALL!>top<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

data <!VIPER_TEXT!>class Flag<!>(@Volatile var raised: Boolean, var data: Int, @get:Synchronized val locked: Int)

fun <!VIPER_TEXT!>destructured<!>(flag: Flag) {
    flag.data = 1
    val (raised) = flag
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.data == 1<!>)
}

fun <!VIPER_TEXT!>component<!>(flag: Flag) {
    flag.data = 1
    val locked = flag.component3()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.data == 1<!>)
}

fun <!VIPER_TEXT!>generatedEquals<!>(flag: Flag, other: Flag) {
    flag.data = 1
    val same = flag == other
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.data == 1<!>)
}

fun <!VIPER_TEXT!>generatedHashCode<!>(flag: Flag) {
    flag.data = 1
    val hash = flag.hashCode()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.data == 1<!>)
}

fun <!VIPER_TEXT!>generatedToString<!>(flag: Flag) {
    flag.data = 1
    val text = flag.toString()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.data == 1<!>)
}

fun <!VIPER_TEXT!>generatedCopy<!>(flag: Flag) {
    flag.data = 1
    val copy = flag.copy()
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.data == 1<!>)
}

data <!VIPER_TEXT!>class Plain<!>(var data: Int, val name: Int)

fun <!VIPER_TEXT!>plainComponent<!>(plain: Plain) {
    plain.data = 1
    val (data) = plain
    verify(data == 1)
}

fun <!VIPER_TEXT!>javaFieldRead<!>(tokens: java.io.StreamTokenizer, d: Cell) {
    d.n = 1
    val kind = <!OPAQUE_CALL!>tokens.ttype<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

fun <!VIPER_TEXT!>javaFieldWrite<!>(tokens: java.io.StreamTokenizer, d: Cell) {
    d.n = 1
    tokens.ttype = 2
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>d.n == 1<!>)
}

<!VIPER_TEXT!>class VolatileField<!>(val cell: Cell) {
    @Volatile
    var n: Int = 0
        <!VIPER_TEXT!>set<!>(value) {
            cell.n = 1
            val before = field
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>cell.n == 1<!>)
        }
}

fun <!VIPER_TEXT!>acrossFinalStaticField<!>(cell: Cell) {
    cell.n = 1
    val zero = <!OPAQUE_CALL!>java.math.BigInteger.ZERO<!>
    verify(cell.n == 1)
}
