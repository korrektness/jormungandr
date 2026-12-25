// DIAGNOSTIC_KINDS
// FULL_JDK
// TRUST_REPORT
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Cell<!>(var value: Int)

<!VIPER_TEXT!>class Box<!><@LawfulEquality E>(val content: E)

<!VIPER_TEXT!>class Tree<!><@LawfulEquality E>(val element: E, val cells: Array<Any?>) {
    fun <!VIPER_TEXT!>childHas<!>(i: Int, e: E): Boolean {
        preconditions { 0 <= i && i < cells.size }
        val child = cells[i] as Tree<E>
        val found = child.element == e
        verify(found == (e == child.element))
        return found
    }

    fun <!VIPER_TEXT!>childMayDiffer<!>(i: Int, e: E) {
        preconditions { 0 <= i && i < cells.size }
        val found = (cells[i] as Tree<E>).element == e
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>found<!>)
    }

    fun <!VIPER_TEXT!>childOrNull<!>(cell: Any?): Tree<E>? = cell as?
        Tree<E>
}

fun <@LawfulEquality E> <!VIPER_TEXT!>castsToParameter<!>(a: E, b: Any): Boolean = a == (b <!UNCHECKED_CAST!>as E<!>)

fun <@LawfulEquality E> <!VIPER_TEXT!>safelyCastsToParameter<!>(b: Any): E? = b <!UNCHECKED_CAST!>as? E<!>

fun <@LawfulEquality E, F : E> <!VIPER_TEXT!>castsToBounded<!>(a: F, b: Any): Boolean = a == (b <!UNCHECKED_CAST!>as F<!>)

@Pure
fun <@LawfulEquality E> <!VIPER_TEXT!>pureCast<!>(a: E, b: Box<*>): Boolean = a == (b <!UNCHECKED_CAST!>as Box<E><!>).content

<!NOTHING_TO_INLINE!>inline<!> fun <@LawfulEquality E> <!VIPER_TEXT!>inlineCast<!>(b: Any): Box<E> = b <!UNCHECKED_CAST!>as Box<E><!>

fun <@LawfulEquality E> <!VIPER_TEXT!>callsInline<!>(b: Any): Box<E> = inlineCast<E>(b)

fun <@LawfulEquality E> <!VIPER_TEXT!>establishedCast<!>(box: Box<E>?): Box<E>? = box <!USELESS_CAST!>as? Box<E><!>

// UNSOUND: `Cell.equals` changes when `a` does, so the claim is false for some arguments.
fun <@LawfulEquality E> <!VIPER_TEXT!>wrongCast<!>(like: E, a: Cell, b: Cell) {
    val x = a <!UNCHECKED_CAST!>as E<!>
    val y = b <!UNCHECKED_CAST!>as E<!>
    val before = x == y
    a.value += 1
    val after = x == y
    verify(before == after)
}

fun <@LawfulEquality E> <!VERIFICATION_SKIPPED!>castsConcreteArgument<!>(value: Any, like: E): Pair<Box<E>, Box<Int>> = <!INVALID_LAW, UNSUPPORTED_FEATURE!>value <!UNCHECKED_CAST!>as Pair<Box<E>, Box<Int>><!><!>

fun <@LawfulEquality E> <!VERIFICATION_SKIPPED!>checkedCast<!>(boxes: List<Box<E>>): ArrayList<Box<E>> = <!INVALID_LAW, UNSUPPORTED_FEATURE!>boxes as ArrayList<Box<E>><!>

inline fun <@LawfulEquality reified E> <!VERIFICATION_SKIPPED!>castsToReified<!>(value: Any): E = <!UNSUPPORTED_FEATURE!>value as E<!>

fun <@LawfulEquality T : List<Box<Int>>> <!VERIFICATION_SKIPPED!>castsToConcreteBound<!>(value: Any): T = <!INVALID_LAW, UNSUPPORTED_FEATURE!>value <!UNCHECKED_CAST!>as T<!><!>

fun <@LawfulEquality T : List<Box<Int>>, F : T> <!VERIFICATION_SKIPPED!>castsToNestedBound<!>(value: Any): Box<F> = <!INVALID_LAW, UNSUPPORTED_FEATURE!>value <!UNCHECKED_CAST!>as Box<F><!><!>

fun <@LawfulEquality E, @LawfulEquality F : List<Box<E>>> <!VIPER_TEXT!>castsToLawfulBound<!>(value: Any, like: E): F = value <!UNCHECKED_CAST!>as F<!>
