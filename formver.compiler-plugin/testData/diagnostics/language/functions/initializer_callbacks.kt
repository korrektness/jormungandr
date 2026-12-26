// FULL_JDK
// BUNDLED_SPECS
import java.util.function.Consumer
import org.jetbrains.kotlin.formver.plugin.*

val <!VIPER_TEXT!>topLevelBad<!>: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }

val <!VIPER_TEXT!>topLevelGood<!>: (Int) -> Int = { n -> if (n > 0) n - 1 else 0 }

val <!VIPER_TEXT!>nestedBad<!>: () -> () -> Unit = { { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) } }

val <!VIPER_TEXT!>topLevelSamBad<!> = Consumer<Int> { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }

val <!VIPER_TEXT!>inPlaceBad<!>: () -> Unit = run {
    val bound = 3
    { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>bound == 4<!>) }
}

val <!VIPER_TEXT, VIPER_TEXT!>topLevelDelegatedBad<!>: Int by <!OPAQUE_CALL, OPAQUE_CALL!>lazy {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
    1
}<!>

fun interface OwningCallback {
    fun <!VIPER_TEXT!>use<!>(box: @Unique Any)
}

val <!VERIFICATION_SKIPPED!>topLevelUnsupported<!> = <!UNSUPPORTED_FEATURE!>OwningCallback { }<!>

val <!VIPER_TEXT!>sharedAction<!>: (Int) -> Unit = { }

val <!VERIFICATION_SKIPPED!>topLevelReferenceSam<!> = <!UNSUPPORTED_FEATURE!>Consumer(sharedAction)<!>

<!VIPER_TEXT!>class MemberInitializer<!>(limit: Int) {
    val member: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>limit == 0<!>) }
    val sam = Consumer<Int> { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }
}

<!VERIFICATION_SKIPPED, VIPER_TEXT!>class MemberDelegate<!> {
    val <!VIPER_TEXT!>member<!>: Int by <!OPAQUE_CALL!>lazy {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
        1
    }<!>
}

<!VIPER_TEXT!>class InitBlock<!> {
    val stored: () -> Unit

    init {
        stored = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }
    }
}

<!VIPER_TEXT!>object Singleton<!> {
    val action: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }
}

<!VIPER_TEXT!>class Companioned<!> {
    companion <!VIPER_TEXT!>object<!> {
        val action: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }
    }
}

abstract <!VIPER_TEXT!>class AbstractInitializer<!> {
    val action: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }

    init {
        Thread { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }
    }
}

<!VIPER_TEXT!>enum class EnumInitializer<!>(val action: () -> Unit) {
    ENTRY({ verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }),
}

interface Action {
    fun <!VIPER_TEXT!>act<!>()
}

class SuperDelegate : Action by <!UNSUPPORTED_FEATURE!>object : Action<!> {
    val stored: () -> Unit = { verify(false) }

    override fun <!VIPER_TEXT!>act<!>() {}
}

<!VIPER_TEXT!>class ConstructorCode<!>(val action: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }) {
    constructor(n: Int) : this({ verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n == 0<!>) })
}

@NeverVerify
class Trusted {
    val action: () -> Unit = { verify(false) }
}

<!VIPER_TEXT!>class Box<!>(val number: Int)

<!VERIFICATION_SKIPPED!>class OwnedCapture<!>(box: @Unique Box) {
    val <!VIPER_TEXT!>number<!>: Int by <!OPAQUE_CALL!>lazy <!UNSUPPORTED_FEATURE, VERIFICATION_SKIPPED!>{ box.number }<!><!>
}

<!VERIFICATION_SKIPPED, VIPER_TEXT!>class SharedCapture<!>(box: Box) {
    val <!VIPER_TEXT!>number<!>: Int by <!OPAQUE_CALL!>lazy {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
        box.number
    }<!>
}

fun <!VIPER_TEXT!>defaultValue<!>(limit: Int, action: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>limit == 0<!>) }) { action() }

fun <!VIPER_TEXT!>defaultValueGood<!>(limit: Int, action: () -> Int = { if (limit > 0) limit - 1 else 0 }): Int = action()

fun <!VIPER_TEXT!>defaultValueNested<!>(action: () -> Unit = run {
    val bound = 3
    { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>bound == 4<!>) }
}) { action() }

fun <!VIPER_TEXT!>defaultValueSam<!>(action: Consumer<Int> = Consumer { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }) {}

inline fun <!VIPER_TEXT!>defaultValueInline<!>(action: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }) { action() }

interface DefaultValueMember {
    fun <!VIPER_TEXT!>member<!>(action: () -> Unit = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) })
}

@NeverVerify
fun <!VIPER_TEXT!>defaultValueTrusted<!>(action: () -> Unit = { verify(false) }) { action() }

fun <!VIPER_TEXT!>positiveSeed<!>(n: Int): Int {
    preconditions { n > 0 }
    return n
}

val <!VIPER_TEXT!>topLevelBrokenPrecondition<!>: Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>positiveSeed(-1)<!>
