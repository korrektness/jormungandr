// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
// VACUOUS: ClampedCollection.iterator iterator EXIT
// VACUOUS: InheritedSizeCollection.iterator iterator EXIT
// VACUOUS: NegativeCollection.iterator iterator EXIT
// VACUOUS: NegativeMap.entries.get entries EXIT
// VACUOUS: PureSizeCollection.iterator iterator EXIT
// VACUOUS: StoredSizeCollection.iterator iterator EXIT
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class NegativeCollection<!> : AbstractCollection<Int>() {
    override val size: Int <!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>get<!>() = -1<!>
    override fun <!VIPER_TEXT!>iterator<!>(): Iterator<Int> = throw IllegalStateException()
}

<!VIPER_TEXT!>class ClampedCollection<!>(val n: Int) : AbstractCollection<Int>() {
    override val size: Int <!VIPER_TEXT!>get<!>() = if (n >= 0) n else 0
    override fun <!VIPER_TEXT!>iterator<!>(): Iterator<Int> = throw IllegalStateException()
}

<!UNSUPPORTED_FEATURE!>class StoredSizeCollection(override val size: Int) : AbstractCollection<Int>() {
    override fun <!VIPER_TEXT!>iterator<!>(): Iterator<Int> = throw IllegalStateException()
}<!>

<!VIPER_TEXT!>class NegativeMap<!> : AbstractMap<Int, Int>() {
    override val size: Int <!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>get<!>() = -1<!>
    override val entries: Set<Map.Entry<Int, Int>> <!VIPER_TEXT!>get<!>() = throw IllegalStateException()
}

<!UNSUPPORTED_FEATURE!>class PureSizeCollection : Collection<Int> {
    @Pure override val size: Int <!VIPER_TEXT!>get<!>() = -1
    override fun <!VIPER_TEXT!>isEmpty<!>(): Boolean = false
    override fun <!VIPER_TEXT!>contains<!>(element: Int): Boolean = false
    override fun <!VIPER_TEXT!>containsAll<!>(elements: Collection<Int>): Boolean = false
    override fun <!VIPER_TEXT!>iterator<!>(): Iterator<Int> = throw IllegalStateException()
}<!>

open <!VIPER_TEXT!>class Sized<!> { open val size: Int <!VIPER_TEXT!>get<!>() = -1 }

<!UNSUPPORTED_FEATURE!>class InheritedSizeCollection : Sized(), Collection<Int> {
    override fun <!VIPER_TEXT!>isEmpty<!>(): Boolean = false
    override fun <!VIPER_TEXT!>contains<!>(element: Int): Boolean = false
    override fun <!VIPER_TEXT!>containsAll<!>(elements: Collection<Int>): Boolean = false
    override fun <!VIPER_TEXT!>iterator<!>(): Iterator<Int> = throw IllegalStateException()
}<!>

fun <!VIPER_TEXT!>sizeOfCollection<!>(c: Collection<Int>) { val n = <!UNCHECKED_LIBRARY_CALL!>c.size<!>; verify(n >= 0) }
fun <!VIPER_TEXT!>sizeOfMap<!>(m: Map<Int, Int>) { val n = <!UNCHECKED_LIBRARY_CALL!>m.size<!>; verify(n >= 0) }
