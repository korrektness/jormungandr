// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Builder<!>(var count: Int) : AbstractMutableList<Int>() {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = count >= 0

    override val size: Int <!VIPER_TEXT!>get<!>() = count
    override fun <!VIPER_TEXT!>get<!>(index: Int): Int {
        verify(count >= 0)
        return index
    }
    override fun <!VIPER_TEXT!>set<!>(index: Int, element: Int): Int {
        count = -1
        throw <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>IllegalStateException()<!>
    }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>override fun <!VIPER_TEXT!>removeAt<!>(index: Int): Int {
        count = -1
        return index
    }<!>
    override fun <!VIPER_TEXT!>add<!>(index: Int, element: Int) {}

    fun <!VIPER_TEXT!>countModification<!>() {
        count = 3
        <!OPAQUE_CALL!>modCount<!>++
        verify(count == 3)
    }

    <!PURITY_VIOLATION!>@Pure fun <!VERIFICATION_SKIPPED!>modifications<!>(): Int = <!OPAQUE_CALL!>modCount<!><!>

    fun <!VIPER_TEXT!>reset<!>() {
        count = 0
        <!OPAQUE_CALL!>clear()<!>
        verify(count >= 0)
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count == 0<!>)
    }

    fun <!VIPER_TEXT!>breakBeforeLibraryCall<!>() {
        count = -1
        <!OPAQUE_CALL, VERIFICATION_CONDITION_NOT_ESTABLISHED!>super.clear()<!>
        count = 0
    }

    fun <!VIPER_TEXT!>breakBeforeEquals<!>(other: Any): Boolean {
        count = -1
        val equal = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>this == other<!>
        count = 0
        return equal
    }
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class Unproved<!>(var count: Int) : AbstractList<Int>() {
    var copy = count
    @Law @Pure fun counted(): Boolean = count >= 0

    override val size: Int <!VIPER_TEXT!>get<!>() = count
    override fun <!VIPER_TEXT!>get<!>(index: Int): Int = index
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class Failure<!>(var count: Int) : Exception() {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = count >= 0

    override fun <!VIPER_TEXT!>fillInStackTrace<!>(): Throwable {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count >= 0<!>)
        return this
    }
}<!>
