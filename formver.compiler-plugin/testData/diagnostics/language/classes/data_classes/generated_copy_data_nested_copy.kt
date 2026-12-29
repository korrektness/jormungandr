// DIAGNOSTIC_KINDS
// Nested data classes: a nested copy changes one field and keeps the others.
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Address<!>(val street: String, val city: String)
data <!VIPER_TEXT!>class Order<!>(val id: Int, val address: Address, val express: Boolean)

fun <!VIPER_TEXT!>redirect<!>(order: Order, city: String): Order {
    postconditions<Order> { result ->
        result.id == order.id
        result.express == order.express
        result.address.street == order.address.street
        result.address.city == city
    }
    return order.copy(address = order.address.copy(city = city))
}

fun <!VIPER_TEXT!>redirectWrong<!>(order: Order, city: String): Order {
    postconditions<Order> { result ->
        result.id == order.id
        result.express == order.express
        result.address.street == order.address.street
        result.address.city == city
    }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED, VERIFICATION_CONDITION_NOT_ESTABLISHED!>return order.copy(address = order.address.copy(street = city))<!>
}
