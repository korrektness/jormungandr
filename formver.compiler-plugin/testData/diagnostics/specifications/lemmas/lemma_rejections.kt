// DIAGNOSTIC_KINDS
// FULL_JDK
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

// Invalid lemma proofs, invalid calls of lemmas and of verify, and invalid lemma declarations. Compiled code does not
// run a lemma, so one that diverges, throws or has an effect could prove something false.

// VACUOUS: unmeasured unmeasured EXIT
@Lemma
fun <!VIPER_TEXT!>unmeasured<!>(n: Int) {
    postconditions<Unit> { false }
    <!TERMINATION_NOT_ESTABLISHED!>unmeasured(n)<!>
}

@Lemma
fun <!VIPER_TEXT!>notDecreasing<!>(n: Int) {
    preconditions { decreases(n) }
    postconditions<Unit> { false }
    <!TERMINATION_NOT_ESTABLISHED!>notDecreasing(n)<!>
}

// VACUOUS: unmeasuredPing unmeasuredPing EXIT
@Lemma
fun <!VIPER_TEXT!>unmeasuredPing<!>(n: Int) {
    postconditions<Unit> { false }
    <!TERMINATION_NOT_ESTABLISHED!>unmeasuredPong(n)<!>
}

// VACUOUS: unmeasuredPong unmeasuredPong EXIT
@Lemma
fun <!VIPER_TEXT!>unmeasuredPong<!>(n: Int) {
    preconditions { decreases(n) }
    postconditions<Unit> { false }
    <!TERMINATION_NOT_ESTABLISHED!>unmeasuredPing(n)<!>
}

// VACUOUS: unmeasuredLoop unmeasuredLoop EXIT
@Lemma
fun <!VIPER_TEXT!>unmeasuredLoop<!>() {
    postconditions<Unit> { false }
    <!MISSING_TERMINATION_MEASURE!>while (true) {
    }<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>throughReference<!>(n: Int) {
    postconditions<Unit> { false }
    (<!TERMINATION_NOT_ESTABLISHED, UNSUPPORTED_FEATURE!>::throughReference<!>)(n)
}

// VACUOUS: callsBack callsBack EXIT
<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>callsBack<!>(n: Int) {
    throughInline(n)
}

// VACUOUS: throughInline throughInline EXIT
@Lemma
fun <!VIPER_TEXT!>throughInline<!>(n: Int) {
    preconditions { decreases(n) }
    postconditions<Unit> { false }
    <!TERMINATION_NOT_ESTABLISHED!>callsBack(n)<!>
}

@Lemma
fun <!VIPER_TEXT!>throwing<!>(n: Int) {
    postconditions<Unit> { n > 0 }
    <!EXCEPTION_FROM_THROW!>require(n > 0)<!>
}

@Lemma
fun <!VIPER_TEXT!>assertsNonNull<!>(n: Int?) {
    postconditions<Unit> { n != null }
    <!EXCEPTION_FROM_THROW!>n!!<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>declaresThrow<!>(n: Int) {
    throwsOnlyIf { <!UNSUPPORTED_FEATURE!>n <= 0<!> }
}

@Lemma
fun <!VERIFICATION_SKIPPED!>exhaustsMemory<!>(s: String, t: String) {
    postconditions<Unit> { s.length <= 2147483647 - t.length }
    val u = <!PURITY_VIOLATION!>s + t<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>assignsConcatenation<!>(s: String, t: String) {
    postconditions<Unit> { s.length <= 2147483647 - t.length }
    var u = ""
    u = <!PURITY_VIOLATION!>s + t<!>
}

@Pure
fun <!VIPER_TEXT!>same<!>(n: Int): Int = n

@Pure
fun <!VIPER_TEXT!>lengthOf<!>(s: String): Int = s.length

@Lemma
fun <!VERIFICATION_SKIPPED!>passesConcatenation<!>(s: String, t: String) {
    postconditions<Unit> { s.length <= 2147483647 - t.length }
    val n = lengthOf(<!PURITY_VIOLATION!>s + t<!>)
}

<!VIPER_TEXT!>class Tag<!>(val id: Int) {
    // VACUOUS: Tag.equals equals EXIT
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean {
        while (true) {
        }
    }
}

@Lemma
fun <!VERIFICATION_SKIPPED!>callsEquals<!>(a: Tag, b: Tag) {
    postconditions<Unit> { false }
    val equal = <!PURITY_VIOLATION!>a == b<!>
}

<!VIPER_TEXT!>class Counter<!>(var count: Int)

@Lemma
fun <!VERIFICATION_SKIPPED!>writesField<!>(c: @Borrowed @Unique Counter) {
    <!PURITY_VIOLATION!>c.count = 1<!>
}

fun <!VIPER_TEXT!>bump<!>(c: @Borrowed @Unique Counter) {
    c.count = 1
}

@Lemma
fun <!VERIFICATION_SKIPPED!>callsImpure<!>(c: @Borrowed @Unique Counter) {
    <!PURITY_VIOLATION!>bump(c)<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>printsResult<!>(n: Int) {
    <!OPAQUE_CALL, PURITY_VIOLATION!>println(n)<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>writesArray<!>(a: IntArray) {
    preconditions { a.size > 0 }
    <!PURITY_VIOLATION!>a[0] = 1<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>invokesFunction<!>(f: () -> Unit) {
    <!PURITY_VIOLATION!><!TERMINATION_NOT_ESTABLISHED!>f<!>()<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>createsObject<!>() {
    val c = <!PURITY_VIOLATION!>Counter(0)<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>catches<!>(n: Int) {
    postconditions<Unit> { n > 0 }
    <!PURITY_VIOLATION!>try {
        require(n > 0)
    } catch (e: IllegalArgumentException) {
    }<!>
}

@Lemma
fun <!VIPER_TEXT!>trivial<!>(n: Any?) {
}

fun <!VIPER_TEXT!>next<!>(c: @Borrowed @Unique Counter): Int {
    c.count = 5
    return 0
}

fun <!VERIFICATION_SKIPPED!>argumentWrites<!>(c: @Unique Counter) {
    <!PURITY_VIOLATION!>trivial(next(c))<!>
}

fun <!VERIFICATION_SKIPPED!>nestedArgumentWrites<!>(c: @Unique Counter) {
    <!PURITY_VIOLATION!>trivial(same(next(c)))<!>
}

fun <!VERIFICATION_SKIPPED!>verifyWrites<!>(c: @Unique Counter) {
    verify(<!PURITY_VIOLATION!>same(next(c)) == 0<!>)
}

<!VIPER_TEXT!>class Positive<!>(val value: Int) {
    init {
        require(value > 0)
    }
}

fun <!VERIFICATION_SKIPPED!>verifyConstructs<!>(n: Int) {
    verify(<!PURITY_VIOLATION!>same(Positive(n).value) == n<!>)
    verify(n > 0)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>positive<!>(n: Int): Int {
    require(n > 0)
    return n
}

fun <!VERIFICATION_SKIPPED!>verifyInlinesThrow<!>(n: Int) {
    verify(<!PURITY_VIOLATION!>positive(n) == n<!>)
    verify(n > 0)
}

@Lemma
fun <!VIPER_TEXT!>withDefault<!>(n: Int, m: Int = positive(n)) {
}

fun <!VERIFICATION_SKIPPED!>defaultArgumentThrows<!>(n: Int) {
    <!PURITY_VIOLATION!>withDefault(n)<!>
    verify(n > 0)
}

fun <!VERIFICATION_SKIPPED!>verifyAddsToShared<!>(xs: MutableList<Int>) {
    verify(<!PURITY_VIOLATION!><!UNCHECKED_LIBRARY_CALL!>xs.add(1)<!> || true<!>)
}

fun <!VERIFICATION_SKIPPED!>argumentRemovesFromShared<!>(xs: MutableList<Int>) {
    <!PURITY_VIOLATION!>trivial(<!OPAQUE_CALL!>xs.removeAt(0)<!>)<!>
}

@Lemma
fun <!VERIFICATION_SKIPPED!>writesJavaField<!>(p: java.awt.Point) {
    <!PURITY_VIOLATION!>p.x = 1<!>
}

fun <!VERIFICATION_SKIPPED!>referencesLemma<!>(n: Int) {
    val f: (Int) -> Unit = <!UNSUPPORTED_FEATURE!>::trivial<!>
    f(n)
}

fun <!VERIFICATION_SKIPPED!>safelyCalls<!>(p: Prover?) {
    <!UNSUPPORTED_FEATURE!>p?.lemma()<!>
}

<!VIPER_TEXT!>class Prover<!> {
    @Lemma
    fun <!VIPER_TEXT!>lemma<!>() {
    }
}

fun <!VERIFICATION_SKIPPED!>argumentIncrements<!>(): Int {
    var i = 0
    <!PURITY_VIOLATION!>trivial(i++)<!>
    return i
}

fun <!VERIFICATION_SKIPPED!>argumentReturns<!>(n: Int?): Int {
    postconditions<Int> { n != null }
    <!PURITY_VIOLATION!>trivial(n ?: return 0)<!>
    return 1
}

fun <!VIPER_TEXT!>argumentThrows<!>(n: Int?) {
    trivial(<!NULL_ASSERTION_NOT_ESTABLISHED!>n!!<!>)
    verify(<!SENSELESS_COMPARISON!>n != null<!>)
}

fun <!VIPER_TEXT!>argumentCasts<!>(x: Any) {
    trivial(<!CAST_NOT_ESTABLISHED!>x as String<!>)
}

fun <!VIPER_TEXT!>argumentConcatenates<!>(s: String, t: String) {
    trivial(s + t)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>s.length <= 2147483647 - t.length<!>)
}

fun <!VIPER_TEXT!>verifyConcatenates<!>(s: String, t: String) {
    verify((s + t).length >= 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>s.length <= 2147483647 - t.length<!>)
}

<!PURITY_VIOLATION!>@Pure
fun <!VERIFICATION_SKIPPED!>pureCallsLemma<!>(n: Int): Int {
    trivial(n)
    return n
}<!>

@Lemma
fun <!INVALID_LEMMA, VIPER_TEXT!>returnsValue<!>(): Int = 0

@Pure
@Lemma
fun <!INVALID_LEMMA, INVALID_LEMMA, VIPER_TEXT!>pureLemma<!>(): Int = 0

open <!VIPER_TEXT!>class Base<!> {
    @Lemma
    open fun <!INVALID_LEMMA, VIPER_TEXT!>overridable<!>() {
    }
}

@Lemma
<!NOTHING_TO_INLINE!>inline<!> fun <!INVALID_LEMMA, VIPER_TEXT!>inlined<!>() {
}

@Lemma
operator fun Counter.<!INVALID_LEMMA, VIPER_TEXT!>invoke<!>(n: Int) {
}

fun <!VIPER_TEXT!>declaresLocal<!>() {
    @Lemma
    fun <!INVALID_LEMMA, VIPER_TEXT!>local<!>() {
    }
}

interface Proof {
    @Lemma
    fun <!INVALID_LEMMA, INVALID_LEMMA, VIPER_TEXT!>bodiless<!>()
}
