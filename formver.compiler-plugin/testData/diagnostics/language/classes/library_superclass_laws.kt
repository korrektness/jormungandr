// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Builder<!>(var count: Int) : AbstractMutableList<Int>() {
    init { require(count >= 0) }
    @Law @Pure fun counted(): Boolean = count >= 0

    override val size: Int <!VIPER_TEXT!>get<!>() = count
    override fun <!VIPER_TEXT!>get<!>(index: Int): Int = index
    override fun <!VIPER_TEXT!>set<!>(index: Int, element: Int): Int = element
    override fun <!VIPER_TEXT!>removeAt<!>(index: Int): Int = index
    override fun <!VIPER_TEXT!>add<!>(index: Int, element: Int) {}
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!VIPER_TEXT!>class Unproved<!>(var count: Int) : AbstractList<Int>() {
    var copy = count
    @Law @Pure fun counted(): Boolean = count >= 0

    override val size: Int <!VIPER_TEXT!>get<!>() = count
    override fun <!VIPER_TEXT!>get<!>(index: Int): Int = index
}<!>
