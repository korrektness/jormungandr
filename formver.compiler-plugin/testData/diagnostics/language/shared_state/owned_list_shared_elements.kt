// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Iterable.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Collections.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/AssociativeCollections.kt

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Account<!>(var balance: Int)

fun <!VIPER_TEXT!>creditFirst<!>(accounts: @Unique @Borrowed MutableList<Account>) {
    preconditions { accounts.size > 0 }
    accounts[0].balance = 5
    val balance = accounts[0].balance
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>balance == 5<!>)
}
