// DIAGNOSTIC_KINDS
// Inline function with a function parameter: the caller knows what the lambda computed.
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Account<!>(val owner: String, val balance: Int)

inline fun Account.<!VIPER_TEXT!>updateBalance<!>(change: (Int) -> Int): Account = copy(balance = change(balance))

fun <!VIPER_TEXT!>addBonus<!>(account: Account, bonus: Int): Account {
    preconditions {
        0 <= bonus
        account.balance <= Int.MAX_VALUE - bonus
    }
    postconditions<Account> { result ->
        result.owner == account.owner
        result.balance == account.balance + bonus
    }
    return account.updateBalance { it + bonus }
}

fun <!VIPER_TEXT!>addBonusWrong<!>(account: Account, bonus: Int): Account {
    preconditions {
        0 <= bonus
        account.balance <= Int.MAX_VALUE - bonus
    }
    postconditions<Account> { result ->
        result.owner == account.owner
        result.balance == account.balance + bonus
    }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return account.updateBalance { bonus }<!>
}
