// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

open <!VIPER_TEXT!>class Shape<!>
<!VIPER_TEXT!>class Circle<!> : Shape()

fun <!VIPER_TEXT!>storeInTry<!>(a: Array<Any>) {
    preconditions { a.size == 1 }
    var stored = false
    try { a[0] = 1; stored = true } catch (e: ArrayStoreException) { }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>stored<!>)
}

fun <!VIPER_TEXT!>storeNeverThrows<!>(a: Array<Shape>, s: Shape) {
    preconditions { a.size == 1 }
    throwsOnlyIf { false }
    <!THROWS_CONDITION_NOT_ESTABLISHED!>a.set(0, s)<!>
}

fun <!VIPER_TEXT!>nestedArrayStore<!>(a: Array<Array<Any>>, row: Array<Any>) {
    preconditions { a.size == 1 }
    throwsOnlyIf { false }
    <!THROWS_CONDITION_NOT_ESTABLISHED!>a[0] = row<!>
}

fun <T> <!VIPER_TEXT!>typeParameterStore<!>(a: Array<T>, x: T) {
    preconditions { a.size == 1 }
    throwsOnlyIf { false }
    <!THROWS_CONDITION_NOT_ESTABLISHED!>a[0] = x<!>
}

fun <!VIPER_TEXT!>fillNeverThrows<!>(a: Array<Any>) {
    throwsOnlyIf { false }
    <!THROWS_CONDITION_NOT_ESTABLISHED!>a.fill(1)<!>
}

fun <!VIPER_TEXT!>copyNeverThrows<!>(source: Array<Any>, a: Array<Any>) {
    preconditions { a.size == 1 && source.size == 1 }
    throwsOnlyIf { false }
    <!THROWS_CONDITION_NOT_ESTABLISHED!>source.copyInto(a)<!>
}

fun <!VIPER_TEXT!>copyStopsHalfway<!>(source: Array<Any?>, a: Array<Any?>) {
    preconditions { a !== source && a.size == 2 && source.size == 2 && a[0] == null && source[0] != null }
    var copied = false
    try { source.copyInto(a); copied = true } catch (e: ArrayStoreException) { }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>copied || a[0] == null<!>)
}

fun <!VIPER_TEXT!>finalComponent<!>(a: Array<Circle>, c: Circle, names: Array<Array<String>>, row: Array<String>) {
    preconditions { a.size == 1 && names.size == 1 }
    throwsOnlyIf { false }
    a[0] = c
    names[0] = row
    a.fill(c)
}

fun <!VIPER_TEXT!>nullStore<!>(a: Array<Any?>) {
    preconditions { a.size == 1 }
    throwsOnlyIf { false }
    a[0] = null
}

<!VIPER_TEXT!>class Stack<!> {
    private val items = arrayOfNulls<Any>(4)

    fun <!VIPER_TEXT!>put<!>(x: Any) {
        preconditions { items.size == 4 }
        throwsOnlyIf { false }
        items[0] = x
    }
}

fun <!VIPER_TEXT!>createdHere<!>(x: Any) {
    throwsOnlyIf { false }
    val a = arrayOf<Any>("a")
    a[0] = x
}

fun <!VIPER_TEXT!>castCreation<!>() {
    throwsOnlyIf { false }
    val a = arrayOf("a")
    <!THROWS_CONDITION_NOT_ESTABLISHED!>a <!UNCHECKED_CAST!>as Array<Any><!><!>
    <!THROWS_CONDITION_NOT_ESTABLISHED!>a[0] = 1<!>
}
