import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.ExperimentalExtendedContracts
import kotlin.contracts.contract

fun <!VIPER_TEXT!>lockedValue<!>(lock: Any): Int = <!OPAQUE_CALL!>synchronized(lock) { 1 }<!>

@OptIn(ExperimentalContracts::class, ExperimentalExtendedContracts::class)
fun <T> <!VIPER_TEXT!>whenTrue<!>(condition: Boolean, block: () -> T): T? {
    contract {
        condition holdsIn block
    }
    return if (condition) block() else null
}

fun <!VIPER_TEXT!>usesHoldsIn<!>(x: Int): Int? = whenTrue(x > 0) { x }

@OptIn(ExperimentalContracts::class, ExperimentalExtendedContracts::class)
fun <!VIPER_TEXT!>identity<!>(x: Any): Any {
    contract {
        returnsParameter(x)
    }
    return x
}

@OptIn(ExperimentalContracts::class, ExperimentalExtendedContracts::class)
fun <!VIPER_TEXT!>nonNullFor<!>(x: Any?): Any? {
    contract {
        (x != null) implies (returnsNotNull())
    }
    return x
}
