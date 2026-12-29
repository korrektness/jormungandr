// DIAGNOSTIC_KINDS
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Sized<!>(var n: Int, var a: Array<Any?>) {
    init { preconditions { a.size == n } }
    @Law @Pure fun ok(): Boolean = a.size == n
}

fun <!VIPER_TEXT!>establishes<!>(a: Array<Any?>) {
    val sized = Sized(a.size, a)
    verify(sized.a.size == sized.n)
}

fun <!VIPER_TEXT!>violates<!>(a: Array<Any?>) {
    val sized = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Sized(a.size + 1, a)<!>
}

fun <!VIPER_TEXT!>violatesByName<!>(a: Array<Any?>) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>val sized = Sized(a = a, n = -1)<!>
}

fun <!VIPER_TEXT!>reference<!>(): (Int, Array<Any?>) -> Sized = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>::Sized<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class Unestablished<!>(var n: Int, var a: Array<Any?>) {
    init { preconditions { n >= 0 } }
    @Law @Pure fun ok(): Boolean = a.size == n
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class Late<!>(var n: Int) {
    init { verify(n == n) }
    init { preconditions { n > 0 } }
    @Law @Pure fun positive(): Boolean = n > 0
}<!>

<!VIPER_TEXT!>class Divides<!>(val divisor: Int) {
    val quotient = 100 / divisor
    init {
        preconditions { divisor > 0 }
        verify(quotient <= 100)
    }
    val doubled = quotient * 2
}

data <!VIPER_TEXT!>class Positive<!>(val n: Int, val label: String) {
    init { preconditions { n > 0 } }
    @Law @Pure fun positive(): Boolean = n > 0
}

fun <!VIPER_TEXT!>copies<!>(p: Positive): Positive {
    preconditions { p.n > 0 }
    return p.copy(label = "copy")
}

fun <!VIPER_TEXT!>copiesInvalid<!>(p: Positive): Positive = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.copy(n = 0)<!>

data <!VIPER_TEXT!>class Labelled<!><T>(val item: T, val n: Int) {
    init { preconditions { n > 0 } }
}

fun <!VIPER_TEXT!>copiesGeneric<!>(l: Labelled<String>): Labelled<String> = l.copy(n = 1)

fun <!VIPER_TEXT!>copiesGenericInvalid<!>(l: Labelled<String>): Labelled<String> = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>l.copy(n = -1)<!>

<!VIPER_TEXT!>class Buffer<!>(data: @Unique Array<Any?>) {
    init { preconditions { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>data.size <= 8<!> } }
    private val data: @Unique Array<Any?> = data
    @Law @Pure @Unique fun bounded(): Boolean = data.size <= 8
    constructor(size: Int, small: Boolean) : this(arrayOfNulls<Any?>(if (small) 8 else 9))
}

<!VIPER_TEXT!>class Node<!>(val buffer: @Unique Array<Any?>) {
    init { preconditions { buffer.size == 1 && buffer[0] != null } }
    @Law @Pure fun filled(): Boolean = buffer.size == 1 && buffer[0] != null
}

fun <!VIPER_TEXT!>node<!>(buffer: @Unique Array<Any?>, x: Any) {
    preconditions { buffer.size == 1 }
    buffer[0] = x
    val node = Node(buffer)
}

fun <!VIPER_TEXT!>emptyNode<!>(buffer: @Unique Array<Any?>) {
    preconditions { buffer.size == 1 }
    buffer[0] = null
    val node = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Node(buffer)<!>
}

<!VIPER_TEXT!>class Kept<!>(data: @Unique Array<Any?>) {
    private val kept: @Unique Array<Any?> = data
    init { preconditions { data.size == 1 && data[0] == null } }
}

fun <!VIPER_TEXT!>kept<!>(data: @Unique Array<Any?>) {
    preconditions { data.size == 1 }
    data[0] = null
    val kept = Kept(data)
}

abstract <!VIPER_TEXT!>class Parent<!>(val capacity: Int) {
    init { preconditions { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>capacity > 0<!> } }
}

<!VIPER_TEXT!>class GoodChild<!> : Parent(1)

<!VIPER_TEXT!>class BadChild<!>(n: Int) : Parent(n)

fun <!VIPER_TEXT!>goodAnonymous<!>(): Parent = object : Parent(2) {}

fun <!VIPER_TEXT!>badAnonymous<!>(): Parent = object : Parent(0) {}

<!VIPER_TEXT!>object Singleton<!> : Parent(0)

@JvmInline
value <!VIPER_TEXT!>class Percent<!>(val value: Int) {
    init { preconditions { 0 <= value && value <= 100 } }
}

fun <!VIPER_TEXT!>percent<!>() {
    val valid = Percent(50)
    val invalid = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Percent(101)<!>
}

class ReadsThis(val n: Int) {
    private val limit = 10
    init { preconditions { n < <!UNSUPPORTED_FEATURE!>limit<!> } }
}

object Uncalled {
    init { preconditions { <!UNSUPPORTED_FEATURE!>false<!> } }
}

enum class Level(val n: Int) {
    LOW(-1);
    init { preconditions { <!UNSUPPORTED_FEATURE!>n > 0<!> } }
}

fun <!VIPER_TEXT!>marker<!>() {}

enum class ReferencedBlock(val n: Int) {
    ONE(1);
    init { preconditions(<!UNSUPPORTED_FEATURE!>::marker<!>) }
}

class OtherBlock(val n: Int) {
    init { throwsOnlyIf <!UNSUPPORTED_FEATURE!>{ false }<!> }
}

open <!VIPER_TEXT!>class Measured<!>(val n: Int) {
    init {
        preconditions {
            decreases(n)
            <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n > 0<!>
        }
    }
    constructor(first: Int, second: Int) : this(1)
}

<!VIPER_TEXT!>class GoodMeasured<!> : Measured(1)

<!VIPER_TEXT!>class BadMeasured<!> : Measured(0)
