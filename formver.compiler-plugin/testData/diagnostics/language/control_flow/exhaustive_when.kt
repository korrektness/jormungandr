// FULL_JDK
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/choice.kt

import choices.LibraryChoice
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>enum class Kind<!> { FIRST, SECOND }

open <!VIPER_TEXT!>class Base<!>
<!VIPER_TEXT!>class A<!> : Base()
<!VIPER_TEXT!>class B<!> : Base()

sealed <!VIPER_TEXT!>class Shape<!>
<!VIPER_TEXT!>class Circle<!> : Shape()
sealed <!VIPER_TEXT!>class Polygon<!> : Shape()
<!VIPER_TEXT!>class Square<!> : Polygon()
<!VIPER_TEXT!>class Triangle<!> : Polygon()

fun <!VIPER_TEXT!>exhaustiveEnumWhen<!>(k: Kind): Base = when (k) {
    Kind.FIRST -> A()
    Kind.SECOND -> B()
}

fun <!VIPER_TEXT!>exhaustiveNullableEnumWhen<!>(k: Kind?): Base = when (k) {
    Kind.FIRST -> A()
    Kind.SECOND -> B()
    null -> Base()
}

fun <!VIPER_TEXT!>exhaustiveSealedWhen<!>(s: Shape): Base = when (s) {
    is Circle -> A()
    is Polygon -> B()
}

fun <!VIPER_TEXT!>exhaustiveNestedSealedWhen<!>(s: Shape): Base = when (s) {
    is Circle -> A()
    is Square -> B()
    is Triangle -> Base()
}

fun <!VIPER_TEXT!>exhaustiveBooleanWhen<!>(b: Boolean): Base = when (b) {
    true -> A()
    false -> B()
}

fun <!VIPER_TEXT!>nullableBooleanWhen<!>(b: Boolean?): Int {
    postconditions<Int> { (it == 0) == (b == null) }
    return when (b) {
        true -> 1
        false -> -1
        null -> {
            refute(false)
            0
        }
    }
}

fun <!VIPER_TEXT!>exhaustiveStatementWhen<!>(k: Kind): Int {
    var result = 0
    when (k) {
        Kind.FIRST -> result = 1
        Kind.SECOND -> result = 2
    }
    verify(result != 0)
    return result
}

@Pure
fun <!VIPER_TEXT!>pureEnumWhen<!>(k: Kind): Int = when (k) {
    Kind.FIRST -> 1
    Kind.SECOND -> 2
}

fun <!VIPER_TEXT!>callPureEnumWhen<!>(): Int {
    postconditions<Int> { it == 1 }
    return pureEnumWhen(Kind.FIRST)
}

// A `when` over an Int is not exhaustive, so its fall-through stays reachable.
fun <!VIPER_TEXT!>nonExhaustiveWhen<!>(x: Int): Int {
    var result = 0
    when (x) {
        1 -> result = 1
        2 -> result = 2
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result != 0<!>)
    return result
}

sealed interface Signal
<!VIPER_TEXT!>object On<!> : Signal
<!VIPER_TEXT!>object Off<!> : Signal

fun <!VIPER_TEXT!>objectWhen<!>(s: Signal): Int = when (s) {
    On -> 1
    Off -> 0
}

fun <!VIPER_TEXT!>libraryChoice<!>(c: LibraryChoice?): Int = when (c) {
    LibraryChoice.Match -> 1
    is LibraryChoice.Miss -> 2
    null -> 0
}

fun <!VIPER_TEXT!>libraryChoiceByEquality<!>(c: LibraryChoice): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>when (c) {
    LibraryChoice.Match -> 1
    LibraryChoice.Miss -> 2
}<!>

private sealed interface Choice {
    data <!VIPER_TEXT!>object First<!> : Choice
    data <!VIPER_TEXT!>object Second<!> : Choice
    <!VIPER_TEXT!>class Other<!> : Choice {
        override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is First
        override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
    }
}

private fun <!VIPER_TEXT!>classifyChoice<!>(c: Choice): Int = when (c) {
    Choice.First, Choice.Second -> {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c !is Choice.Other<!>)
        1
    }
    is Choice.Other -> 2
}

sealed interface Part
data <!VIPER_TEXT!>class Basic<!>(val name: String) : Part
data <!VIPER_TEXT!>class Dependent<!>(val inner: Basic) : Part
<!VIPER_TEXT!>object Separator<!> : Part

fun <!VIPER_TEXT!>partWhen<!>(p: Part): Int = when (p) {
    is Dependent -> 1
    is Basic -> 2
    Separator -> 0
}

sealed interface Scope
data <!VIPER_TEXT!>object Bad<!> : Scope
data <!VIPER_TEXT!>class Pkg<!>(val level: Int) : Scope
data <!VIPER_TEXT!>object Fake<!> : Scope

fun <!VIPER_TEXT!>smartCastScopeWhen<!>(p: Any): Int = when (p) {
    is Scope -> when (p) {
        Bad -> 1
        is Pkg -> 2
        Fake -> 3
    }
    else -> 0
}
