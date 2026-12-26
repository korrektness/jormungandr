// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Tank<!>(var level: Int)

interface Shape {
    @Pure fun <!VIPER_TEXT!>area<!>(): Int
}

fun <!VIPER_TEXT!>ordered<!>(low: Int, high: Int) {
    preconditions { low >= 0 && low <= high }
}

fun <!VIPER_TEXT!>callOrdered<!>() {
    ordered(1, 2)
}

fun <!VIPER_TEXT!>callUnordered<!>() {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ordered(1, 0)<!>
}

fun <!VIPER_TEXT!>fits<!>(tank: @Unique @Borrowed Tank, amount: Int) {
    preconditions { amount >= 0 && amount <= tank.level }
}

fun <!VIPER_TEXT!>callFits<!>(tank: @Unique Tank) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>fits(tank, 1)<!>
}

fun <!VIPER_TEXT!>covers<!>(shape: @Unique @Borrowed Shape, amount: Int) {
    preconditions { amount >= 0 && amount <= shape.area() }
}

fun <!VIPER_TEXT!>callCovers<!>(shape: @Unique Shape) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>covers(shape, 1)<!>
}
