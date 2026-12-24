// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Box<!>(var content: Int)

<!VIPER_TEXT!>class Outer<!>(val box: Box)

// Each caller's program embeds this body; its well-formedness error is reported once, not once per caller.
<!VIPER_VERIFICATION_ERROR!>@Pure
fun <!VERIFICATION_SKIPPED!>readShared<!>(b: Outer): Int = <!UNSUPPORTED_OWNERSHIP!>b.box.content<!><!>

fun <!VIPER_TEXT!>firstCaller<!>(b: Outer): Int = readShared(b)

fun <!VIPER_TEXT!>secondCaller<!>(b: Outer): Int = readShared(b)

fun <!VIPER_TEXT!>thirdCaller<!>(b: Outer): Int = readShared(b)
