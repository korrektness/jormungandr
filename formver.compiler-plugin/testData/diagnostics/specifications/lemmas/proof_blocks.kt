import org.jetbrains.kotlin.formver.plugin.*

@Pure
fun <!VIPER_TEXT!>double<!>(n: Int): Int {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    return if (n == 0) 0 else 2 + double(n - 1)
}

@Lemma
fun <!VIPER_TEXT!>doubleIsSum<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000; decreases(n) }
    postconditions<Unit> { double(n) == n + n }
    if (n > 0) doubleIsSum(n - 1)
}

fun <!VIPER_TEXT!>usesLemma<!>(n: Int): Int {
    preconditions { 0 <= n && n <= 1000 }
    postconditions<Int> { it == double(n) }
    proof { doubleIsSum(n) }
    return n + n
}

fun <!VIPER_TEXT!>severalSteps<!>(flag: Boolean): Int {
    postconditions<Int> { it == 1000 }
    val n = if (flag) 500 else 500
    if (flag) {
        proof {
            verify(n == 500)
            doubleIsSum(n)
            verify(double(n) == 1000)
        }
    }
    return n + n
}

fun <!VIPER_TEXT!>falseStep<!>(n: Int) {
    proof { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>n > 0<!>) }
}

fun <!VIPER_TEXT!>failsPrecondition<!>() {
    proof { <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>doubleIsSum(-1)<!> }
}

fun <!VIPER_TEXT!>keepsLemmaFact<!>() {
    proof { doubleIsSum(7) }
    verify(double(7) == 14)
    refute(false)
}

fun <!VIPER_TEXT!>ownedValue<!>(items: @Unique @Borrowed IntArray) {
    preconditions { items.size > 0 }
    items[0] = 3
    proof { verify(items[0] == 3) }
    items[0] = 4
}

fun <!VERIFICATION_SKIPPED!>effect<!>(items: @Unique @Borrowed IntArray) {
    preconditions { items.size > 0 }
    proof { <!UNSUPPORTED_FEATURE!>items[0] = 3<!> }
}

fun <!VERIFICATION_SKIPPED!>ordinaryCall<!>(n: Int) {
    preconditions { 0 <= n && n <= 1000 }
    proof { <!UNSUPPORTED_FEATURE!>usesLemma(n)<!> }
}

fun <!VERIFICATION_SKIPPED!>passedBlock<!>(block: () -> Unit) {
    <!UNSUPPORTED_FEATURE!>proof(block)<!>
}

fun <!VIPER_TEXT!>namedArgument<!>() {
    proof(body = { doubleIsSum(3) })
    verify(double(3) == 6)
}

fun <!VERIFICATION_SKIPPED!>explicitReturn<!>() {
    proof {
        <!UNSUPPORTED_FEATURE!>return@proof verify(true)<!>
        verify(false)
    }
}
