// FULL_JDK
// WITH_STDLIB
// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Account<!>(var balance: Int)
open <!VIPER_TEXT!>class WithdrawalFailure<!> : RuntimeException()
<!VIPER_TEXT!>class Declined<!> : WithdrawalFailure()
<!VIPER_TEXT!>class Closed<!> : RuntimeException()

fun <!VIPER_TEXT!>withdraw<!>(account: @Unique @Borrowed Account, amount: Int, declined: Declined, closed: Closed) {
    exceptionalPostconditions<Declined> { e ->
        e === declined
        account.balance == old(account.balance)
    }
    exceptionalPostconditions<Closed> { e -> e === closed; amount == 0 }
    if (amount < 0) throw declined
    if (amount == 0) throw closed
    account.balance = 0
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>badWithdraw<!>(account: @Unique @Borrowed Account, declined: Declined) {
    exceptionalPostconditions<Declined> { account.balance == old(account.balance) }
    account.balance = 0
    throw declined
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>wrongExceptionParameter<!>(first: Declined, second: Declined) {
    exceptionalPostconditions<Declined> { it === first }
    throw second
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>contravariantExceptionParameter<!>(ex: Declined) {
    exceptionalPostconditions<Declined> { _: Throwable -> false }
    throw ex
}<!>

fun <!VERIFICATION_SKIPPED!>captureInLocalContract<!>(outer: Int, ex: Declined) {
    <!UNSUPPORTED_FEATURE!>fun <!VERIFICATION_SKIPPED!>local<!>(e: Declined) {
        exceptionalPostconditions<Declined> { outer == 0 }
        throw e
    }<!>
    <!UNSUPPORTED_FEATURE!>local(ex)<!>
}

fun <!VIPER_TEXT!>uncheckedThrow<!>(ex: RuntimeException) {
    exceptionalPostconditions<Declined> { false }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>throw ex<!>
}

@NeverVerify
fun <!VIPER_TEXT!>opaqueThrow<!>(ex: Declined) { throw ex }

fun <!VIPER_TEXT!>uncheckedCall<!>(ex: Declined) {
    exceptionalPostconditions<Declined> { false }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>opaqueThrow(ex)<!>
}

fun <!VIPER_TEXT!>normalReturn<!>() {
    exceptionalPostconditions<Declined> { false }
}

// VACUOUS: unmentionedSubclass unmentionedSubclass EXIT
fun <!VIPER_TEXT!>unmentionedSubclass<!>(ex: Declined) {
    exceptionalPostconditions<WithdrawalFailure> { false }
    throw ex
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>readsUnownedBalance<!>(account: Account, ex: Declined) {
    exceptionalPostconditions<Declined> { account.balance == old(account.balance) }
    account.balance = 0
    throw ex
}<!>

fun <!VERIFICATION_SKIPPED!>oldException<!>(ex: Declined) {
    exceptionalPostconditions<Declined> { e -> <!UNSUPPORTED_FEATURE!>old(e)<!> === ex }
    throw ex
}

fun <!VERIFICATION_SKIPPED!>finallyMutates<!>(account: @Unique @Borrowed Account, ex: Declined) {
    exceptionalPostconditions<Declined> { account.balance == old(account.balance) }
    <!UNSUPPORTED_FEATURE!>try {
        throw ex
    } finally {
        account.balance = 0
    }<!>
}

fun <!VERIFICATION_SKIPPED!>misplaced<!>(account: @Unique @Borrowed Account, ex: Declined) {
    account.balance = 0
    <!UNSUPPORTED_FEATURE!>exceptionalPostconditions<Declined> { account.balance == old(account.balance) }<!>
    throw ex
}
