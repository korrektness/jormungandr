// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Source<!>(val kept: Cell) {
    fun <!VIPER_TEXT!>fresh<!>(): @Unique Cell = Cell(0)
    fun <!VIPER_TEXT!>shared<!>(): Cell = kept
}

fun <!VIPER_TEXT!>single<!>(c: Source): @Unique Cell {
    val f = c::fresh
    return f()
}

fun <!VIPER_TEXT!>direct<!>(c: Source): @Unique Cell = (c::fresh)()

fun <!VIPER_TEXT!>alias<!>(c: Source): @Unique Cell {
    val f = c::fresh
    val g = f
    return g()
}

fun <!VIPER_TEXT!>explicitInvoke<!>(c: Source): @Unique Cell {
    val f = c::fresh
    return <!OPAQUE_CALL!>f.invoke()<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>reassigned<!>(c: Source): @Unique Cell {
    var f = c::fresh
    f = c::shared
    return <!UNIQUENESS_MISMATCH!>f()<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>branches<!>(c: Source, b: Boolean): @Unique Cell {
    val f = if (b) c::fresh else c::shared
    return <!UNIQUENESS_MISMATCH!>f()<!>
}

fun <!VERIFICATION_SKIPPED!>branchCall<!>(c: Source, b: Boolean): @Unique Cell = <!UNIQUENESS_MISMATCH, UNSUPPORTED_FEATURE!>(if (b) c::fresh else c::shared)()<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inferredLocal<!>(c: Source): @Unique Cell {
    var f = c::fresh
    f = c::shared
    val x = f()
    return <!UNIQUENESS_MISMATCH!>x<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>lambdaVar<!>(c: Source): @Unique Cell {
    var f = { c.fresh() }
    f = <!UNSUPPORTED_OWNERSHIP, VERIFICATION_SKIPPED!>{ <!UNIQUENESS_MISMATCH!>c.shared()<!> }<!>
    return <!UNIQUENESS_MISMATCH!>f()<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>lambdaVal<!>(c: Source): @Unique Cell {
    val f = { c.fresh() }
    return <!UNIQUENESS_MISMATCH!>f()<!>
}

fun <!VERIFICATION_SKIPPED!>lambdaLiteral<!>(c: Source): @Unique Cell = <!UNIQUENESS_MISMATCH, UNSUPPORTED_FEATURE!>{ c.fresh() }()<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>lambdaMixed<!>(c: Source, b: Boolean): @Unique Cell {
    val f = <!UNSUPPORTED_OWNERSHIP, VERIFICATION_SKIPPED!>{ <!UNIQUENESS_MISMATCH!>if (b) c.fresh() else c.shared()<!> }<!>
    return <!UNIQUENESS_MISMATCH!>f()<!>
}

<!VIPER_TEXT!>class Holder<!>(c: Source) {
    val f = c::fresh
    var g = c::fresh
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>property<!>(h: Holder): @Unique Cell = <!UNIQUENESS_MISMATCH!>h.f()<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>mutableProperty<!>(h: Holder, c: Source): @Unique Cell {
    h.g = c::shared
    return <!UNIQUENESS_MISMATCH!>h.g()<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inScope<!>(c: Source): @Unique Cell {
    var f = c::fresh
    f = c::shared
    return run { <!UNIQUENESS_MISMATCH!>f()<!> }
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>inLet<!>(c: Source): @Unique Cell {
    var f = c::fresh
    f = c::shared
    return f.let { <!UNIQUENESS_MISMATCH!>it()<!> }
}

fun <!VERIFICATION_SKIPPED!>inferredResult<!>(c: Source) = <!UNIQUENESS_MISMATCH, UNSUPPORTED_FEATURE!>(if (c.kept.n > 0) c::fresh else c::shared)()<!>
