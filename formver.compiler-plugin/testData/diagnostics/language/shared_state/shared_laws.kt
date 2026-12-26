// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Range<!>(var low: Int, var high: Int) {
    init { require(low <= high) }
    @Law @Pure fun ordered(): Boolean = low <= high
}

fun <!VIPER_TEXT!>setRange<!>(r: Range, low: Int, high: Int) {
    preconditions { low <= high }
    postconditions<Unit> { r.low == low && r.high == high }
    r.low = low
    r.high = high
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>setBroken<!>(r: Range, low: Int) {
    r.low = low
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>writeAlias<!>(r: Range, other: Range, low: Int, high: Int) {
    preconditions { low <= high }
    r.low = low
    other.high = high
}<!>

fun <!VIPER_TEXT!>writeKnownAlias<!>(r: Range, other: Range, low: Int, high: Int) {
    preconditions { low <= high && r === other }
    r.low = low
    other.high = high
}

fun <!VIPER_TEXT!>readLaw<!>(r: Range) {
    verify(r.low <= r.high)
    refute(false)
}

fun <!VIPER_TEXT!>readBetween<!>(r: Range, other: Range, low: Int, high: Int) {
    preconditions { low <= high && r !== other }
    r.low = low
    verify(other.low <= other.high)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r.low <= r.high<!>)
    r.high = high
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>equalsBetween<!>(r: Range, a: Any, b: Any, low: Int, high: Int): Boolean {
    preconditions { low <= high }
    r.low = low
    val same = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a == b<!>
    r.high = high
    return same
}<!>

fun <!VIPER_TEXT!>unknown<!>() {}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>callBetween<!>(r: Range, low: Int, high: Int) {
    preconditions { low <= high }
    r.low = low
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>unknown()<!>
    r.high = high
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>lambdaBetween<!>(r: Range, low: Int, high: Int, action: () -> Unit) {
    preconditions { low <= high }
    r.low = low
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>action()<!>
    r.high = high
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>throwingCallBetween<!>(r: Range, text: String, low: Int, high: Int) {
    preconditions { low <= high }
    r.low = low
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>text.toInt()<!>
    r.high = high
}<!>

fun <!VIPER_TEXT!>throwBetween<!>(r: Range, failure: Exception, low: Int, high: Int) {
    preconditions { low <= high }
    r.low = low
    if (low < 0) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>throw failure<!>
    r.high = high
}

fun <!VIPER_TEXT!>throwBefore<!>(r: Range, failure: Exception, low: Int, high: Int) {
    preconditions { low <= high }
    if (low < 0) throw failure
    r.low = low
    r.high = high
}

fun <!VIPER_TEXT!>castBetween<!>(r: Range, value: Any, low: Int, high: Int) {
    preconditions { low <= high }
    r.low = low
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value as String<!>
    r.high = high
}

fun <!VIPER_TEXT!>catchBetween<!>(r: Range, value: Any, low: Int, high: Int) {
    preconditions { low <= high }
    try {
        r.low = low
        <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value as String<!>
        r.high = high
    } catch (e: ClassCastException) {
        verify(r.low <= r.high)
    }
}

<!VERIFICATION_SKIPPED!>class Late<!> {
    lateinit var text: String
}

fun <!VIPER_TEXT!>lateinitBetween<!>(r: Range, first: Late, second: Late, low: Int, high: Int) {
    preconditions { low <= high }
    val text = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>(if (low < high) { r.low = low; first } else { r.low = low; second }).text<!>
    r.high = high
}

inline fun <reified T> <!VIPER_TEXT!>reifiedCastBetween<!>(r: Range, value: Any, low: Int, high: Int): T {
    preconditions { low <= high }
    r.low = low
    val cast = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>value as T<!>
    r.high = high
    return cast
}

fun <!VIPER_TEXT!>loopKeepsLaw<!>(r: Range, n: Int) {
    var i = 0
    while (i < n) {
        loopInvariants { r.low <= r.high }
        r.low = i
        r.high = i
        i++
    }
    verify(r.low <= r.high)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>loopEntry<!>(r: Range, n: Int) {
    r.low = n
    var i = 0
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>while (i < n) i++<!>
    r.high = n
}<!>

fun <!VIPER_TEXT!>loopContinue<!>(r: Range, n: Int) {
    var i = 0
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>while (i < n) {
        i++
        r.low = i
        if (i == 3) continue
        r.high = i
    }<!>
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>returnBetween<!>(r: Range, low: Int, high: Int) {
    preconditions { low <= high }
    r.low = low
    if (low == 3) return
    r.high = high
}<!>

<!VIPER_TEXT!>class Flag<!>(@Volatile var raised: Boolean)

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>volatileBetween<!>(r: Range, flag: Flag, low: Int, high: Int) {
    preconditions { low <= high }
    r.low = low
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>flag.raised = true<!>
    r.high = high
}<!>

fun <!VIPER_TEXT!>clientKnowsLaw<!>(r: Range) {
    unknown()
    verify(r.low <= r.high)
    r.low = r.high
    verify(r.low == r.high)
}

fun <!VIPER_TEXT!>storeInLambda<!>(r: Range, low: Int): () -> Unit = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{ r.low = low }<!>

fun <!VIPER_TEXT!>lend<!>(r: Range) {
    verify(r.low <= r.high)
}

fun <!VIPER_TEXT!>lendOwned<!>() {
    val r: @Unique Range = Range(1, 2)
    r.low = 2
    lend(r)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>lendBroken<!>() {
    val r: @Unique Range = Range(1, 2)
    r.low = 3
    lend(r)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>lendBrokenChoice<!>(first: Boolean) {
    val r: @Unique Range = Range(1, 2)
    val s: @Unique Range = Range(1, 2)
    r.low = 3
    lend(if (first) r else s)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>returnBroken<!>(): Range {
    val r: @Unique Range = Range(1, 2)
    r.low = 3
    return r
}<!>

<!VIPER_TEXT!>class Holder<!>(var range: Range)

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>storeBroken<!>(h: Holder) {
    val r: @Unique Range = Range(1, 2)
    r.low = 3
    h.range = r
}<!>

<!VIPER_TEXT!>class RangeOwner<!>(val range: @Unique Range)

fun <!VIPER_TEXT!>lendOwner<!>(o: RangeOwner) {}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>lendBrokenPart<!>() {
    val o: @Unique RangeOwner = RangeOwner(Range(1, 2))
    o.range.low = 3
    lendOwner(o)
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>printBroken<!>() {
    val r: @Unique Range = Range(1, 2)
    r.low = 3
    <!OPAQUE_CALL!>println(r)<!>
}<!>

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>describeBroken<!>(): String {
    val r: @Unique Range = Range(1, 2)
    r.low = 3
    return "$r"
}<!>

fun <!VIPER_TEXT!>fresh<!>(): Range {
    postconditions<Range> { result -> result.low <= result.high }
    return Range(0, 1)
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fun <!VIPER_TEXT!>storesBroken<!>(r: @Unique Range, xs: MutableList<Range>) {
    r.low = 1
    r.high = 0
    <!UNCHECKED_LIBRARY_CALL!>xs.add(r)<!>
}<!>

fun <!VIPER_TEXT!>storesLawful<!>(r: @Unique Range, xs: MutableList<Range>) {
    r.low = 0
    r.high = 1
    <!UNCHECKED_LIBRARY_CALL!>xs.add(r)<!>
}
