// FULL_JDK
// WITH_STDLIB
import org.jetbrains.kotlin.formver.plugin.*

sealed <!VIPER_TEXT!>class BoolExpr<!>
<!VIPER_TEXT!>class Lit<!>(val b: Boolean) : BoolExpr()
<!VIPER_TEXT!>class Not<!>(val e: BoolExpr) : BoolExpr()
<!VIPER_TEXT!>class And<!>(val l: BoolExpr, val r: BoolExpr) : BoolExpr()
@Pure fun <!VIPER_TEXT!>eval<!>(e: BoolExpr, depth: Int): Boolean {
    preconditions { depth >= 0; decreases(depth) }
    if (depth == 0) return false
    return when (e) {
        is Lit -> e.b
        is Not -> !eval(e.e, depth - 1)
        is And -> eval(e.l, depth - 1) && eval(e.r, depth - 1)
    }
}
fun <!VIPER_TEXT!>swapAnds<!>(e: BoolExpr, depth: Int): BoolExpr {
    preconditions { depth >= 0 }
    postconditions<BoolExpr> { r -> eval(r, depth) == eval(e, depth) }
    if (depth == 0) return e
    return when (e) {
        is Lit -> e
        is Not -> Not(swapAnds(e.e, depth - 1))
        is And -> And(swapAnds(e.r, depth - 1), swapAnds(e.l, depth - 1))
    }
}
