import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Item<!>

fun <!VIPER_TEXT!>later<!>(f: () -> Unit) {}
fun <!VIPER_TEXT!>needsItem<!>(item: Item): Int = 1

fun <!VIPER_TEXT!>onlyItemsWritten<!>(item: Item): Int {
    var x: Item? = null
    later { x = item }
    if (x == null) return 0
    return needsItem(x)
}

fun <!VIPER_TEXT!>distinctReads<!>(item: Item) {
    var x: Item? = null
    later { x = item }
    if (x == null) return
    val first = x
    val second = x
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first == second<!>)
}

fun <!VIPER_TEXT!>nullWritten<!>(item: Item) {
    var x: Item? = item
    later { x = null }
    if (x == null) return
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x != null<!>)
}

fun <!VIPER_TEXT!>nullWrittenLater<!>(item: Item?) {
    var x: Item? = item
    if (x != null) {
        later { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x != null<!>) }
        x = null
    }
}

fun <!VIPER_TEXT!>readInLambda<!>(item: Item?) {
    var x: Item? = null
    x = item
    later { if (x != null) needsItem(x) }
}

fun <!VIPER_TEXT!>nullWrittenByEarlierLambda<!>(item: Item?) {
    var x: Item? = item
    later { x = null }
    later { if (x != null) <!VIPER_VERIFICATION_ERROR!>needsItem(<!SMARTCAST_IMPOSSIBLE!>x<!>)<!> }
}

fun <!VIPER_TEXT!>nullWrittenByLaterLambda<!>(item: Item?) {
    var x: Item? = item
    later { if (x != null) <!VIPER_VERIFICATION_ERROR!>needsItem(<!SMARTCAST_IMPOSSIBLE!>x<!>)<!> }
    later { x = null }
}

fun <!VIPER_TEXT!>nullWrittenInLambda<!>(item: Item?): () -> Unit {
    var x: Item? = item
    return {
        if (x != null) <!VIPER_VERIFICATION_ERROR!>needsItem(<!SMARTCAST_IMPOSSIBLE!>x<!>)<!>
        x = null
    }
}
