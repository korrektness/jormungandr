// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Sink<!> {
    var last: Int = 0
    @Unique @Borrowed fun <!VIPER_TEXT!>put<!>(n: Int) {
        postconditions<Unit> { last == n }
        last = n
    }
}

<!VIPER_TEXT!>class Writer<!>(private val out: @Unique Sink) {
    private var count: Int = 0

    @Unique @Borrowed fun <!VIPER_TEXT!>writeInt<!>(n: Int) {
        postconditions<Unit> {
            out.last == n
            count == old(count)
        }
        out.encode(n)
    }

    @Unique @Borrowed private fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encode<!>(n: Int) {
        postconditions<Unit> { last == n }
        put(n)
    }

    @Unique @Borrowed fun <!VIPER_TEXT!>writeIntPlain<!>(n: Int) {
        postconditions<Unit> { out.last == n }
        out.encodePlain(n)
    }

    private fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encodePlain<!>(n: Int) {
        postconditions<Unit> { last == n }
        put(n)
    }

    @Unique @Borrowed fun <!VIPER_TEXT!>writeIntInline<!>(n: Int) {
        postconditions<Unit> {
            out.last == n
            count == old(count)
        }
        out.encodeInline(n)
        verify(count == old(count))
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encodeInline<!>(n: Int) {
        put(n)
    }

    @Unique @Borrowed fun <!VIPER_TEXT!>wrongValue<!>(n: Int) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
        postconditions<Unit> { out.last != n }
        out.encode(n)
    }<!>

    @Unique @Borrowed fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>aliased<!>(n: Int) {
        <!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!><!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!>out<!>.encodeTwice(n)<!>
    }

    @Unique @Borrowed private fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encodeTwice<!>(n: Int) {
        postconditions<Unit> { last == n }
        put(n)
        out.put(n + 1)
    }

    @Unique @Borrowed fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>aliasedInLambda<!>(n: Int) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
        <!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!><!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!>out<!>.encodeInLambda(n)<!>
    }<!>

    private fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encodeInLambda<!>(n: Int) {
        val touch = { this@Writer.count = n }
        put(n)
        touch()
    }

    @Unique @Borrowed fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>aliasedInContract<!>(n: Int) {
        <!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!><!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!>out<!>.encodeContract(n)<!>
    }

    @Unique @Borrowed private fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encodeContract<!>(n: Int) {
        preconditions { count >= 0 }
        put(n)
    }

    @Unique @Borrowed fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>aliasedInDefault<!>(n: Int) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
        <!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!><!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!>out<!>.encodeDefault(n)<!>
    }<!>

    private fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encodeDefault<!>(n: Int, bound: Int = count) {
        put(n + bound)
    }

    @Unique @Borrowed fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>aliasedInObject<!>(n: Int) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
        <!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!><!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!>out<!>.encodeInObject(n)<!>
    }<!>

    private fun (@Unique @Borrowed Sink).<!VERIFICATION_SKIPPED!>encodeInObject<!>(n: Int) {
        val writer = <!UNSUPPORTED_FEATURE!>object<!> { fun <!VIPER_TEXT!>touch<!>() { count = n } }
        put(n)
        writer.touch()
    }

    @Unique @Borrowed fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>lentTwice<!>(n: Int) {
        <!INVALID_DUPLICATE_UNIQUE_ARGUMENT!>out<!>.encodeBoth(<!INVALID_DUPLICATE_UNIQUE_ARGUMENT!>out<!>, n)
    }

    private fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encodeBoth<!>(other: @Unique @Borrowed Sink, n: Int) {
        put(n)
        other.put(n + 1)
    }
}

open <!VIPER_TEXT!>class Base<!>(protected val out: @Unique Sink) {
    @Unique @Borrowed fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>writeOpen<!>(n: Int) {
        <!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!><!INVALID_OVERLAPPING_UNIQUE_ARGUMENTS!>out<!>.encodeOpen(n)<!>
    }

    @Unique @Borrowed protected open fun (@Unique @Borrowed Sink).<!VIPER_TEXT!>encodeOpen<!>(n: Int) {
        put(n)
    }
}
