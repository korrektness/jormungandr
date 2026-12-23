// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
// EXTERNAL_TEST_LIBRARY: formver.compiler-plugin/testData/support/libraries/hashExtension.kt
import external.hashing.hashCode as importedHashCode
import org.jetbrains.kotlin.formver.plugin.*

<!PURITY_VIOLATION!>@Pure
fun <!VERIFICATION_SKIPPED!>importedHash<!>(name: String?): Int = <!OPAQUE_CALL!>name.importedHashCode()<!><!>

@Pure
fun <!VIPER_TEXT!>standardHash<!>(name: String?): Int = name.hashCode()

<!VIPER_TEXT!>class Token<!> {
    fun String?.<!VIPER_TEXT!>hashCode<!>(): Int = 1
    fun String?.<!VIPER_TEXT!>equals<!>(other: Any?): Boolean = false
}

fun <!VIPER_TEXT!>tokenSearches<!>(tokens: @Unique @Borrowed Set<Token>, token: Token) {
    val first = tokens.contains(token)
    val second = tokens.contains(token)
    verify(first == second)
}

interface Hashing {
    fun String?.<!VIPER_TEXT!>hashCode<!>(): Int
    fun String?.<!VIPER_TEXT!>equals<!>(other: Any?): Boolean
}

@LawfulEquality
<!VIPER_TEXT!>class Entity<!>(val id: Int) : Hashing {
    override fun String?.<!VIPER_TEXT!>hashCode<!>(): Int = 1
    override fun String?.<!VIPER_TEXT!>equals<!>(other: Any?): Boolean = false
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = other is Entity && other.id == id
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = id
}

fun <!VIPER_TEXT!>equalById<!>(a: Entity, b: Entity) {
    preconditions { a.id == b.id }
    verify(a == b)
}
