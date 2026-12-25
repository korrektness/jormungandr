// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var n: Int)

fun <!VERIFICATION_SKIPPED!>twice<!>(c: Counter) {
    postconditions<Unit> { changes(c); <!UNSUPPORTED_FEATURE!>changes()<!> }
}

fun <!VERIFICATION_SKIPPED!>result<!>(c: Counter): Counter {
    postconditions<Counter> { r -> changes(<!UNSUPPORTED_FEATURE!>r<!>) }
    return c
}

fun <!VERIFICATION_SKIPPED!>value<!>(c: Counter) {
    postconditions<Unit> { changes(<!UNSUPPORTED_FEATURE!>c.n<!>) }
}

fun <!VERIFICATION_SKIPPED!>conditionalValue<!>(c: Counter) {
    postconditions<Unit> { changes(<!UNSUPPORTED_FEATURE!>if (c.n == 0) null else c.n<!>) }
}

fun <!VERIFICATION_SKIPPED!>conditionalResult<!>(c: Counter): Counter? {
    postconditions<Counter?> { r -> changes(<!UNSUPPORTED_FEATURE!>if (r == null) null else c<!>) }
    return null
}

fun <!VERIFICATION_SKIPPED!>conditionalOld<!>(c: Counter) {
    postconditions<Unit> { changes(<!UNSUPPORTED_FEATURE!>if (old(c.n) == 0) null else c<!>) }
}

fun <!VERIFICATION_SKIPPED!>conditionalOwned<!>(own: @Unique @Borrowed Counter, c: Counter) {
    postconditions<Unit> { changes(<!UNSUPPORTED_FEATURE!>if (own.n == 0) null else c<!>) }
}

fun <!VIPER_TEXT!>resets<!>(c: Counter): Boolean {
    c.n = 0
    return true
}

fun <!VERIFICATION_SKIPPED!>conditionalEffect<!>(c: Counter) {
    postconditions<Unit> { changes(<!UNSUPPORTED_FEATURE!>if (resets(c)) null else c<!>) }
}

fun <!VERIFICATION_SKIPPED!>misplaced<!>(c: Counter) {
    preconditions { <!UNSUPPORTED_FEATURE!>changes(c)<!> }
}

fun <!VERIFICATION_SKIPPED!>stray<!>(c: Counter) {
    <!UNSUPPORTED_FEATURE!>changes(c)<!>
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VERIFICATION_SKIPPED!>inlined<!>(c: Counter) {
    postconditions<Unit> { <!UNSUPPORTED_FEATURE!>changes(c)<!> }
}

@Synchronized
fun <!VERIFICATION_SKIPPED!>synchronizes<!>(c: Counter) {
    postconditions<Unit> { <!UNSUPPORTED_FEATURE!>changes(c)<!> }
}

open <!VIPER_TEXT!>class Open<!> {
    open fun <!VERIFICATION_SKIPPED!>overridable<!>(c: Counter) {
        postconditions<Unit> { <!UNSUPPORTED_FEATURE!>changes(c)<!> }
    }
}

fun <!VIPER_TEXT!>callsRejected<!>(o: Open, a: Counter, b: Counter) {
    preconditions { a !== b && b.n == 1 }
    o.overridable(a)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.n == 1<!>)
}
