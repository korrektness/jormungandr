// DIAGNOSTIC_KINDS
// FULL_JDK
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Declined<!> : RuntimeException()

<!VIPER_TEXT!>class Account<!>(var balance: Int) {
    fun <!VIPER_TEXT!>withdraw<!>(amount: Int) {
        preconditions { amount >= 0 }
        postconditions<Unit> {
            amount <= old(balance)
            balance == old(balance) - amount
        }
        throwsOnlyIf { amount > balance }
        if (amount > balance) throw IllegalStateException("insufficient funds")
        balance -= amount
    }

    fun <!VIPER_TEXT!>withdrawTooStrict<!>(amount: Int) {
        preconditions { amount >= 0 }
        throwsOnlyIf { amount > balance }
        if (amount >= balance) <!THROWS_CONDITION_NOT_ESTABLISHED!>throw <!THROWS_CONDITION_NOT_ESTABLISHED!>IllegalStateException("insufficient funds")<!><!>
        balance -= amount
    }
}

fun <!VIPER_TEXT!>writesBeforeThrow<!>(account: Account) {
    throwsOnlyIf { account.balance > 0 }
    val before = account.balance
    account.balance = 0
    if (before > 0) throw IllegalStateException()
}

fun <!VIPER_TEXT!>conditionHoldsOnlyAtThrow<!>(account: Account) {
    throwsOnlyIf { account.balance == 0 }
    account.balance = 0
    <!THROWS_CONDITION_NOT_ESTABLISHED!>throw <!THROWS_CONDITION_NOT_ESTABLISHED!>IllegalStateException()<!><!>
}

fun <!VIPER_TEXT!>writesThroughAlias<!>(account: Account, other: Account) {
    throwsOnlyIf { account === other && account.balance == 1 }
    if (account.balance != 1) return
    other.balance = 2
    if (account.balance == 2) throw IllegalStateException()
}

fun <!VIPER_TEXT!>caller<!>(account: Account) {
    throwsOnlyIf { account.balance < 10 }
    account.withdraw(10)
}

fun <!VIPER_TEXT!>callerWritesFirst<!>(account: Account) {
    throwsOnlyIf { account.balance < 10 }
    account.balance = 0
    <!THROWS_CONDITION_NOT_ESTABLISHED!>account.withdraw(10)<!>
}

fun <!VIPER_TEXT!>catchForgets<!>(account: Account) {
    account.balance = 1
    try {
        writesBeforeThrow(account)
    } catch (e: IllegalStateException) {
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>account.balance == 1<!>)
    }
}

fun <!VIPER_TEXT!>stateAtThrow<!>(account: Account, declined: Declined, fail: Boolean) {
    preconditions { account.balance == 5 }
    exceptionalPostconditions<Declined> {
        account.balance == 4
        old(account.balance) == 5
    }
    account.balance -= 1
    if (fail) throw declined
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>holdsOnlyAtEntry<!>(account: Account, declined: Declined) {
    preconditions { account.balance == 5 }
    exceptionalPostconditions<Declined> { account.balance == 5 }
    account.balance = 4
    throw declined
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>oldHoldsOnlyAtThrow<!>(account: Account, declined: Declined) {
    exceptionalPostconditions<Declined> { old(account.balance) == 4 }
    account.balance = 4
    throw declined
}<!>

open <!VIPER_TEXT!>class Gate<!>(var level: Int) {
    open fun <!VIPER_TEXT!>pass<!>() {
        throwsOnlyIf { level == 0 }
        if (level == 0) throw IllegalStateException()
    }
}

<!VIPER_TEXT!>class SameGate<!>(level: Int) : Gate(level) {
    override fun <!VIPER_TEXT!>pass<!>() {
        throwsOnlyIf { level == 0 }
        if (level == 0) throw IllegalStateException()
    }
}

<!VIPER_TEXT!>class StricterGate<!>(level: Int) : Gate(level) {
    override fun <!OVERRIDE_NOT_REFINING, VIPER_TEXT!>pass<!>() {
        throwsOnlyIf { level <= 1 }
        if (level <= 1) throw IllegalStateException()
    }
}

@Synchronized
fun <!VERIFICATION_SKIPPED!>synchronizedCondition<!>(account: Account) {
    throwsOnlyIf { <!UNSUPPORTED_OWNERSHIP!>account.balance<!> == 0 }
}

@Synchronized
fun <!VERIFICATION_SKIPPED!>synchronizedExceptionalPostcondition<!>(account: Account, declined: Declined) {
    exceptionalPostconditions<Declined> { <!UNSUPPORTED_OWNERSHIP!>account.balance<!> == old(<!UNSUPPORTED_OWNERSHIP!>account.balance<!>) }
    throw declined
}
