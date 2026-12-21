// DIAGNOSTIC_KINDS
// FULL_JDK
// WITH_STDLIB
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Iterable.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/Collections.kt
// EXTERNAL_SPEC: formver.compiler-plugin/plugin/resources/external-specs/AssociativeCollections.kt

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Order<!>(val quantity: Int)

@Pure fun <!VIPER_TEXT!>positive<!>(order: Order): Boolean = order.quantity > 0

fun <!VIPER_TEXT!>allPositiveList<!>(orders: @Unique @Borrowed List<Order>): Boolean {
    postconditions<Boolean> { result ->
        orders.size == old(orders.size)
        result implies forAll<Int> { i -> (0 <= i && i < orders.size) implies (orders[i].quantity > 0) }
    }
    var i = 0
    while (i < orders.size) {
        loopInvariants {
            0 <= i && i <= orders.size
            orders.size == old(orders.size)
            forAll<Int> { k -> (0 <= k && k < i) implies positive(orders[k]) }
        }
        if (!positive(orders[i])) return false
        i++
    }
    return true
}

fun <!VIPER_TEXT!>keepPositive<!>(orders: @Unique @Borrowed List<Order>) {
    preconditions { forAll<Int> { i -> (0 <= i && i < orders.size) implies (orders[i].quantity > 0) } }
    postconditions<Unit> { forAll<Int> { i -> (0 <= i && i < orders.size) implies positive(orders[i]) } }
}

fun <!VIPER_TEXT!>allPositiveArray<!>(orders: @Unique @Borrowed Array<Order>): Boolean {
    postconditions<Boolean> { result -> result implies forAll<Int> { i ->
        (0 <= i && i < orders.size) implies (orders[i].quantity > 0)
    } }
    var i = 0
    while (i < orders.size) {
        loopInvariants { 0 <= i && i <= orders.size; forAll<Int> { k -> (0 <= k && k < i) implies (orders[k].quantity > 0) } }
        if (orders[i].quantity <= 0) return false
        i++
    }
    return true
}

fun <!VIPER_TEXT!>wrongArrayValue<!>(orders: @Unique @Borrowed Array<Order>) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { orders.size > 0 }
    postconditions<Unit> { orders[0].quantity > 0 }
}<!>

fun <!VIPER_TEXT!>wrongListValue<!>(orders: @Unique @Borrowed List<Order>) {
    postconditions<Unit> { <!VIPER_VERIFICATION_ERROR!>forAll<Int> { i -> (0 <= i && i < orders.size) implies positive(orders[i]) }<!> }
}

fun <!VIPER_TEXT!>nullableArray<!>(orders: @Unique @Borrowed Array<Order?>) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { orders.size > 0 }
    postconditions<Unit> { orders[0] is Order }
}<!>

fun <!VIPER_TEXT!>nullableList<!>(orders: @Unique @Borrowed List<Order?>) {
    postconditions<Unit> { <!VIPER_VERIFICATION_ERROR!>forAll<Int> { i -> (0 <= i && i < orders.size) implies (orders[i] is Order) }<!> }
}

fun <!VIPER_TEXT!>discardInBounds<!>(array: @Unique @Borrowed Array<Order>, list: @Unique @Borrowed List<Order>, flag: Boolean) {
    preconditions { array.size > 0 }
    postconditions<Unit> {
        if (flag) { array[0]; flag } else true
        if (flag && list.size > 0) { list[0]; flag } else true
    }
}

fun <!VIPER_TEXT!>arrayPastEnd<!>(orders: @Unique @Borrowed Array<Order>, flag: Boolean) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    postconditions<Unit> { if (flag) { orders[orders.size]; flag } else true }
}<!>

fun <!VIPER_TEXT!>listBeforeStart<!>(orders: @Unique @Borrowed List<Order>, flag: Boolean) {
    postconditions<Unit> { if (flag) { <!VIPER_VERIFICATION_ERROR!>orders[-1]<!>; flag } else true }
}

fun <!VIPER_TEXT!>sharedArrayRead<!>(orders: Array<Order>) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { orders.size > 0 }
    postconditions<Unit> { orders[0].quantity == orders[0].quantity }
}<!>

class NeverConstructed @NeverVerify constructor(val quantity: Int) {
    init { error("No instances") }
}

fun <!VIPER_TEXT!>initializerDoesNotSupplyWitness<!>(orders: @Unique @Borrowed Array<NeverConstructed>) {
    preconditions { orders.size > 0; <!VIPER_VERIFICATION_ERROR!>orders[0].quantity<!> > 0 }
}

class Impossible @NeverVerify constructor(val bottom: Nothing, val quantity: Int)

fun <!VIPER_TEXT!>unwitnessedElement<!>(orders: @Unique @Borrowed Array<Impossible>) {
    preconditions { orders.size > 0; <!VIPER_VERIFICATION_ERROR!>orders[0].quantity<!> > 0 }
}

fun <!VIPER_TEXT!>emptyStillReachable<!>(orders: @Unique @Borrowed Array<Impossible>) {
    preconditions { orders.size == 0 }
    postconditions<Unit> { orders.size == 0 || orders[0].quantity > 0 }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}
