// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>mutable<!>(items: <!INVALID_IMMUTABLE_DECLARATION!>@Immutable MutableList<Int><!>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>notACollection<!>(value: <!INVALID_IMMUTABLE_DECLARATION!>@Immutable Any<!>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>value<!>(n: <!INVALID_IMMUTABLE_DECLARATION!>@Immutable Int<!>) {}

fun <T> <!VERIFICATION_SKIPPED, VIPER_TEXT!>parameter<!>(value: <!INVALID_IMMUTABLE_DECLARATION!>@Immutable T<!>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>ownedToo<!>(items: <!INVALID_IMMUTABLE_DECLARATION!>@Unique @Immutable List<Int><!>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedToo<!>(items: <!INVALID_IMMUTABLE_DECLARATION!>@Borrowed @Immutable List<Int><!>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>nested<!>(items: List<<!INVALID_IMMUTABILITY_TYPE_TARGET!>@Immutable List<Int><!>>) {}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inLambda<!>() {
    val f = <!VERIFICATION_SKIPPED!>{ items: <!INVALID_IMMUTABLE_DECLARATION!>@Immutable List<Int><!> -> items.size }<!>
}

<!VERIFICATION_SKIPPED!>class Delegated<!>(items: Lazy<List<Int>>) {
    val <!VERIFICATION_SKIPPED, VIPER_TEXT!>items<!>: <!INVALID_IMMUTABLE_DECLARATION!>@Immutable List<Int><!> by <!IMMUTABILITY_MISMATCH, OPAQUE_CALL!>items<!>
}

typealias Numbers = List<Int>

fun <!VIPER_TEXT!>alias<!>(items: @Immutable Numbers?): Boolean = items == null

interface Source {
    fun <!VIPER_TEXT!>next<!>(): @Immutable List<Int>
    fun <!VIPER_TEXT!>accept<!>(items: @Immutable List<Int>)
}

<!VIPER_TEXT!>class DropsResult<!> : Source {
    override fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>next<!>(): <!OVERRIDE_UNIQUENESS_MISMATCH!>List<Int><!> = <!OPAQUE_CALL!>listOf()<!>
    override fun <!VIPER_TEXT!>accept<!>(items: @Immutable List<Int>) {}
}

<!VIPER_TEXT!>class DropsParameter<!> : Source {
    override fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>next<!>(): @Immutable List<Int> = <!IMMUTABILITY_MISMATCH, OPAQUE_CALL!>listOf()<!>
    override fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>accept<!>(items: <!OVERRIDE_UNIQUENESS_MISMATCH!>List<Int><!>) {}
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>anonymousFunctionReceiver<!>() {
    val f = <!VERIFICATION_SKIPPED!>fun <!INVALID_IMMUTABLE_DECLARATION!>@Immutable List<Int><!>.(): Int<!> = 0
}
