// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

sealed <!VIPER_TEXT!>class Shape<!> { abstract val sides: Int }
data <!VIPER_TEXT!>class Triangle<!>(override val sides: Int) : Shape()
<!VIPER_TEXT!>class Square<!> : Shape() { override val sides: Int = 4 }

fun <!VIPER_TEXT!>stableRead<!>(shape: Shape, run: () -> Unit) {
    val before = shape.sides
    run()
    verify(shape.sides == before)
}

fun <!VIPER_TEXT!>readOfSubclass<!>(triangle: Triangle) {
    preconditions { triangle.sides == 3 }
    val shape: Shape = triangle
    verify(shape.sides == 3)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape.sides == 4<!>)
}

@Pure
fun <!VIPER_TEXT!>sidesOf<!>(shape: Shape): Int = shape.sides

sealed interface Node { val weight: Int }
<!VIPER_TEXT!>class Leaf<!>(override val weight: Int) : Node
sealed <!VIPER_TEXT!>class Inner<!> : Node
<!VIPER_TEXT!>class Pair2<!>(override val weight: Int) : Inner()

fun <!VIPER_TEXT!>throughNestedSealed<!>(node: Node) {
    val weight = node.weight
    verify(weight == node.weight)
}

sealed <!VIPER_TEXT!>class Computed<!> { abstract val value: Int }
<!VIPER_TEXT!>class Stored<!>(override val value: Int) : Computed()
<!VIPER_TEXT!>class Counting<!>(private var reads: Int) : Computed() {
    override val value: Int <!VIPER_TEXT!>get<!>() { reads++; return reads }
}

fun <!VERIFICATION_SKIPPED!>getterIsNotStable<!>(computed: Computed) {
    val before = computed.value
    verify(<!PURITY_VIOLATION!>computed.value == before<!>)
}

sealed <!VIPER_TEXT!>class Reopened<!> { abstract val value: Int }
open <!VIPER_TEXT!>class Middle<!>(override val value: Int) : Reopened()

fun <!VERIFICATION_SKIPPED!>openSubclassIsNotStable<!>(reopened: Reopened) {
    val before = reopened.value
    verify(<!PURITY_VIOLATION!>reopened.value == before<!>)
}

abstract class Open { <!UNSUPPORTED_FEATURE!>@Pure abstract val value: Int<!> }

<!UNSUPPORTED_FEATURE!>fun <!VERIFICATION_SKIPPED!>pureAbstractMember<!>(open: Open): Int = open.value<!>

sealed <!VIPER_TEXT!>class Guarded<!> { abstract val value: Int }
<!VIPER_TEXT!>class Monitor<!>(@get:Synchronized override val value: Int) : Guarded()
<!VIPER_TEXT!>class Shared<!>(var count: Int)

fun <!VIPER_TEXT!>synchronizedGetterForgets<!>(guarded: Guarded, shared: Shared) {
    shared.count = 1
    val value = guarded.value
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shared.count == 1<!>)
}

fun <!VIPER_TEXT!>storedGetterKeeps<!>(shape: Shape, shared: Shared) {
    shared.count = 1
    val sides = shape.sides
    verify(shared.count == 1)
}
