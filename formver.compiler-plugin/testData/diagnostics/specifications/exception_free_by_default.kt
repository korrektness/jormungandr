// FULL_JDK
// DIAGNOSTIC_KINDS
// EXCEPTION_FREE_BY_DEFAULT
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>plain<!>(x: Int): Int = x

fun <!VIPER_TEXT!>callsExceptionFree<!>(x: Int): Int = plain(x)

fun <!VIPER_TEXT!>throws<!>(x: Int): Int {
    if (x < 0) <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>IllegalArgumentException()<!><!>
    return x
}

fun <!VIPER_TEXT!>requires<!>(x: Int): Int {
    <!EXCEPTION_FROM_THROW!>require(x >= 0)<!>
    return x
}

fun <!VIPER_TEXT!>asserts<!>(x: Int?): Int = <!EXCEPTION_FROM_THROW!>x!!<!>

fun <!VIPER_TEXT!>throwing<!>(x: Int): Int {
    throwsOnlyIf { x < 0 }
    if (x < 0) throw IllegalArgumentException()
    return x
}

fun <!VIPER_TEXT!>callsThrowingSafely<!>(x: Int): Int {
    if (x < 0) return 0
    return throwing(x)
}

fun <!VIPER_TEXT!>callsThrowing<!>(x: Int): Int = <!EXCEPTION_FROM_THROWING_CALL!>throwing(x)<!>

fun <!VIPER_TEXT!>ownConditionKept<!>(x: Int): Int {
    throwsOnlyIf { x == 0 }
    if (x < 0) <!THROWS_CONDITION_NOT_ESTABLISHED!>throw <!THROWS_CONDITION_NOT_ESTABLISHED!>IllegalArgumentException()<!><!>
    return x
}

fun <!VIPER_TEXT!>invokes<!>(f: (Int) -> Int, x: Int): Int = <!EXCEPTION_FROM_FUNCTION_OBJECT!>f(x)<!>

fun <!VIPER_TEXT!>caught<!>(x: Int): Int {
    try {
        if (x < 0) <!EXCEPTION_IN_TRY!>throw <!EXCEPTION_IN_TRY!>IllegalArgumentException()<!><!>
    } catch (e: IllegalArgumentException) {
        return 0
    }
    return x
}

fun <!VIPER_TEXT!>finallyOnce<!>(x: Int): Int {
    try {
        if (x < 0) <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>IllegalArgumentException()<!><!>
    } finally {
        verify(true)
    }
    return x
}

@Pure
fun <!VIPER_TEXT!>pureIdentity<!>(x: Int): Int = x

fun <!VIPER_TEXT!>callsPure<!>(x: Int): Int = pureIdentity(x)

<!VIPER_TEXT!>class Point<!>(val x: Int, val y: Int)

fun <!VIPER_TEXT!>constructs<!>(x: Int): Point = Point(x, x)

<!VIPER_TEXT!>class Positive<!>(val value: Int) {
    init {
        <!EXCEPTION_FROM_THROW!>require(value > 0)<!>
    }
}

fun <!VIPER_TEXT!>constructsChecked<!>(x: Int): Positive = Positive(x)

fun <!VIPER_TEXT!>checkedCapacity<!>(x: Int): Int {
    preconditions { x >= 0 }
    return x
}

<!VIPER_TEXT!>class InvalidLibraryCapacity<!> : java.util.ArrayList<Int>(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>checkedCapacity(-1)<!>)

<!VIPER_TEXT!>class ThrowingLibraryCapacity<!>(x: Int) : <!EXCEPTION_FROM_UNSPECIFIED_CALL!>java.util.ArrayList<Int>(<!EXCEPTION_FROM_THROWING_CALL!>throwing(x)<!>)<!>

<!VIPER_TEXT!>class LibraryMessage<!>(m: String) : RuntimeException(m)

<!VIPER_TEXT!>class LibraryCause<!>(e: Throwable) : <!EXCEPTION_FROM_UNSPECIFIED_CALL!>RuntimeException(e)<!>

<!VIPER_TEXT!>class Named<!>(val name: String) {
    override fun <!VIPER_TEXT!>toString<!>(): String = name
}

<!VIPER_TEXT!>class Broken<!> {
    override fun <!VIPER_TEXT!>toString<!>(): String = <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>UnsupportedOperationException()<!><!>
}

fun <!VIPER_TEXT!>showsNamed<!>(n: Named): String = n.toString()

fun <!VIPER_TEXT!>showsAny<!>(a: Any): String = <!EXCEPTION_FROM_UNSPECIFIED_CALL, OPAQUE_CALL!>a.toString()<!>

open <!VIPER_TEXT!>class Base<!> {
    open fun <!VIPER_TEXT!>get<!>(x: Int): Int = x
}

<!VIPER_TEXT!>class Refined<!> : Base() {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>get<!>(x: Int): Int {
        throwsOnlyIf { x < 0 }
        if (x < 0) throw IllegalArgumentException()
        return x
    }
}

fun <!VIPER_TEXT!>callsThroughBase<!>(b: Base, x: Int): Int = b.get(x)

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>checkedInline<!>(x: Int): Int {
    <!EXCEPTION_FROM_THROW, EXCEPTION_FROM_THROW!>require(x >= 0)<!>
    return x
}

fun <!VIPER_TEXT!>inlinesChecked<!>(x: Int): Int = checkedInline(x)

<!VIPER_TEXT!>class Gauge<!>(private val raw: Int) {
    val level: Int
        <!VIPER_TEXT!>get<!>() = raw
    val checkedLevel: Int
        <!VIPER_TEXT!>get<!>() {
            <!EXCEPTION_FROM_THROW!>require(raw >= 0)<!>
            return raw
        }
    var limit: Int = 0
        <!VIPER_TEXT!>set<!>(value) {
            <!EXCEPTION_FROM_THROW!>require(value >= 0)<!>
            field = value
        }
}

fun <!VIPER_TEXT!>readsAccessor<!>(g: Gauge): Int = g.level

fun <!VIPER_TEXT!>readsThrowingAccessor<!>(g: Gauge): Int = g.checkedLevel

fun <!VIPER_TEXT!>writesThrowingAccessor<!>(g: Gauge) {
    g.limit = -1
}

val Gauge.next: Int <!VIPER_TEXT!>get<!>() = level

val brokenTop: Int <!VIPER_TEXT!>get<!>() = <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>IllegalStateException()<!><!>

fun <!VIPER_TEXT!>readsExtensionAndTop<!>(g: Gauge): Int = if (g.next > 0) brokenTop else 0

interface Sized {
    val size: Int
}

<!VIPER_TEXT!>class Fixed<!>(override val size: Int) : Sized

<!VIPER_TEXT!>class Computed<!> : Sized {
    override val size: Int <!VIPER_TEXT!>get<!>() = <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>UnsupportedOperationException()<!><!>
}

<!UNSUPPORTED_FEATURE!><!VERIFICATION_SKIPPED, VIPER_TEXT!>class Deferred<!> : Sized {
    override val <!VIPER_TEXT!>size<!>: Int by <!OPAQUE_CALL!>lazy { 1 }<!>
}<!>

interface Labelled {
    val label: String
}

<!UNSUPPORTED_FEATURE!><!VERIFICATION_SKIPPED!>class Unset<!> : Labelled {
    override lateinit var label: String
}<!>

fun <!VIPER_TEXT!>readsSized<!>(s: Sized): Int = s.size

<!VERIFICATION_SKIPPED, VIPER_TEXT!>class Cached<!> {
    val <!VIPER_TEXT!>value<!>: Int by <!OPAQUE_CALL, OPAQUE_CALL!>lazy { 1 }<!>
}

fun <!VIPER_TEXT!>readsDelegated<!>(c: Cached): Int = <!EXCEPTION_FROM_UNSPECIFIED_CALL!>c.value<!>

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>uncalledInline<!>(x: String?): String = x ?: <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>IllegalArgumentException()<!><!>

inline fun <!VIPER_TEXT!>runsTwice<!>(f: () -> Unit) {
    f()
    f()
}

inline fun <!VIPER_TEXT!>forwards<!>(f: () -> Unit) {
    runsTwice(f)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>runsStored<!>(noinline f: () -> Unit) {
    <!EXCEPTION_FROM_FUNCTION_OBJECT!>f()<!>
}

fun <!VIPER_TEXT!>passesQuiet<!>() {
    runsTwice { }
}

fun <!VIPER_TEXT!>passesThrowing<!>() {
    forwards { <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>IllegalStateException()<!><!> }
}

fun <!VIPER_TEXT!>keeps<!>(f: () -> Int): Int = 0

fun <!VIPER_TEXT!>keepsQuiet<!>(): Int = keeps { 1 }

fun <!VIPER_TEXT!>keepsThrowing<!>(): Int = keeps { <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>IllegalStateException()<!><!> }

fun <!VIPER_TEXT!>keepsThrowingFunction<!>(): Int = keeps(fun(): Int { <!EXCEPTION_FROM_THROW!>throw <!EXCEPTION_FROM_THROW!>IllegalStateException()<!><!> })

fun <!VIPER_TEXT!>parses<!>(s: String): Int = <!EXCEPTION_FROM_UNSPECIFIED_CALL!>s.toInt()<!>

fun <!VIPER_TEXT!>firstOfNonEmpty<!>(list: @Unique @Borrowed List<Int>): Int {
    if (list.isEmpty()) return 0
    return list.first()
}

val <!VIPER_TEXT!>startsQuietly<!>: Int = firstOfNonEmpty(emptyList())

val <!VIPER_TEXT!>startsThrowing<!>: Int = <!EXCEPTION_FROM_THROW!>error("x")<!>
