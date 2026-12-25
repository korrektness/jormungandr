// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Source<!><T>(val v: Any)

inline val <reified T> Source<T>.read: T? <!VIPER_TEXT!>get<!>() = v as? T

<!VIPER_TEXT!>class Reader<!>(val w: Any) {
    inline val <reified T> T.memberRead: T? <!VIPER_TEXT!>get<!>() = w as? T

    fun <!VIPER_TEXT!>readInt<!>(): Int? = 1.memberRead
}

fun <!VIPER_TEXT!>extensionRead<!>(source: Source<Int>): Int? = source.read

fun <!VIPER_TEXT!>extensionReadNotKnownNonNull<!>(source: Source<Int>) {
    val result = source.read
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>result != null<!>)
}
