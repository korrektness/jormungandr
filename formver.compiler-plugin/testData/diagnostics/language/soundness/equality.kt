// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// LANGUAGE: +MultiPlatformProjects

// MODULE: common
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Iterable.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Collections.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/AssociativeCollections.kt
// FILE: equality.kt

import org.jetbrains.kotlin.formver.plugin.*

// Kotlin `==` calls `equals` (SPECIFICATIONS.md, equality section).

<!VIPER_TEXT!>class AlwaysEq<!>(val v: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?) = true
    override fun <!VIPER_TEXT!>hashCode<!>() = 0
}

fun <!VIPER_TEXT!>alwaysEq<!>(a: AlwaysEq, b: AlwaysEq) {
    val r = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == (a === b)<!>)
}

fun <!VIPER_TEXT!>alwaysNotEq<!>(a: AlwaysEq, b: AlwaysEq) {
    val r = a != b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == (a !== b)<!>)
}

fun <!VIPER_TEXT!>alwaysEqWhen<!>(a: AlwaysEq, b: AlwaysEq) {
    val r = when (a) {
        b -> 1
        else -> 0
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == if (a === b) 1 else 0<!>)
}

data <!VIPER_TEXT!>class D<!>(val v: Int)

fun <!VIPER_TEXT!>dataEq<!>(a: D, b: D) {
    val r = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == (a === b)<!>)
}

fun <!VIPER_TEXT!>dataEqStructural<!>(a: D, b: D) {
    val r = a == b
    verify(r == (a.v == b.v))
}

<!VIPER_TEXT!>class Plain<!>(val v: Int)

fun <!VIPER_TEXT!>plainEqIsIdentity<!>(a: Plain, b: Plain) {
    val r = a == b
    verify(r == (a === b))
}

fun <!VIPER_TEXT!>listEq<!>() {
    val a = listOf(1)
    val b = listOf(1)
    val r = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!r<!>)
}

fun <!VIPER_TEXT!>listEqShared<!>(a: List<Int>, b: List<Int>) {
    val r = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == (a === b)<!>)
}

<!VIPER_TEXT!>class Entity<!>(val id: Int, val name: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?) = other is Entity && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>() = id
}

fun <!VIPER_TEXT!>setAddById<!>() {
    val s = mutableSetOf<Entity>()
    s.add(Entity(1, 0))
    val added = s.add(Entity(1, 1))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>added && s.size == 2<!>)
}

fun <!VIPER_TEXT!>listContainsById<!>() {
    val l = mutableListOf<Entity>()
    l.add(Entity(1, 0))
    val sameId = Entity(1, 1)
    val found = <!OPAQUE_CALL!>l.contains(sameId)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!found<!>)
}

<!VIPER_TEXT!>class Eq<!>(val v: Int) {
    // VACUOUS: Eq.equals equals EXIT
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean { error("eq") }
    override fun <!VIPER_TEXT!>hashCode<!>() = 0
}

fun <!VIPER_TEXT!>equalsCatch<!>(a: Eq, b: Eq): Int {
    postconditions<Int> { it == 0 || it == 2 }
    var x = 0
    try { x = 1; val r = a == b; x = 2 } catch (e: Exception) { }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return x<!>
}

fun <!VIPER_TEXT!>boxedInts<!>(a: Int) {
    if (a == 1000) { val x: Any = a; val y: Any = a; val same = <!UNSUPPORTED_FEATURE!>x === y<!> }
}

fun <!VIPER_TEXT!>boxedGeneric<!>(a: Any, b: Int) = <!IMPLICIT_BOXING_IN_IDENTITY_EQUALS, UNSUPPORTED_FEATURE!>a === b<!>

// The `actual` class may override `equals`, so `==` on an `expect` class is not identity.
expect <!VIPER_TEXT!>class Key<!>(v: Int)

fun <!VIPER_TEXT!>expectEq<!>(a: Key, b: Key) {
    val r = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == (a === b)<!>)
}

expect object Single

fun <!VIPER_TEXT!>expectObjectEq<!>(a: Single, b: Any) {
    val r = a == b
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == (a === b)<!>)
}

<!VIPER_TEXT!>class Alternating<!> {
    var next = false
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean {
        next = !next
        return next
    }
    override fun <!VIPER_TEXT!>hashCode<!>() = 0
}

fun <@LawfulEquality E> <!VIPER_TEXT!>comparesTwice<!>(a: E, b: E): Boolean {
    postconditions<Boolean> { it }
    return (a == b) == (a == b)
}

fun <!VERIFICATION_SKIPPED!>alternatingComparesTwice<!>(a: Alternating) {
    val same = <!UNSUPPORTED_FEATURE!>comparesTwice(a, a)<!>
    verify(same)
}

expect fun <E> <!VIPER_TEXT!>actualDeclares<!>(a: E, b: E): Boolean

expect class Aliased {
    fun <E> <!VIPER_TEXT!>compares<!>(a: E, b: E): Boolean
    fun <E> <!VIPER_TEXT!>compares<!>(a: E, b: Int): Boolean
}

expect class Inheriting {
    fun <E> <!VIPER_TEXT!>compares<!>(a: E, b: E): Boolean
}

expect class Declaring {
    fun <E> <!VIPER_TEXT!>compares<!>(a: E, b: E): Boolean
}

// MODULE: jvm()()(common)
// FILE: equality_actual.kt

actual <!VIPER_TEXT!>class Key<!> actual constructor(val v: Int) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Key && other.v == v
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = v
}

actual <!VIPER_TEXT!>object Single<!> {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = true
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

<!INVALID_LAW!>actual fun <@org.jetbrains.kotlin.formver.plugin.LawfulEquality E> <!VIPER_TEXT!>actualDeclares<!>(a: E, b: E): Boolean = a == b<!>

<!VIPER_TEXT!>class Target<!> {
    fun <@org.jetbrains.kotlin.formver.plugin.LawfulEquality E> <!VIPER_TEXT!>compares<!>(a: E, b: E): Boolean = a == b
    fun <E> <!VIPER_TEXT!>compares<!>(a: E, b: Int): Boolean = b == 0
}

<!INVALID_LAW!>actual typealias Aliased = Target<!>

open <!VIPER_TEXT!>class Comparing<!> {
    fun <@org.jetbrains.kotlin.formver.plugin.LawfulEquality E> <!VIPER_TEXT!>compares<!>(a: E, b: E): Boolean = a == b
}

<!INVALID_LAW!>actual <!VIPER_TEXT!>class Inheriting<!> : Comparing()<!>

actual <!VIPER_TEXT!>class Declaring<!> {
    <!INVALID_LAW!>actual fun <@org.jetbrains.kotlin.formver.plugin.LawfulEquality E> <!VIPER_TEXT!>compares<!>(a: E, b: E): Boolean = a == b<!>
}
