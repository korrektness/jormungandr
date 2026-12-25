// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

@OwnerToken <!VIPER_TEXT!>class Ownership<!>

<!VIPER_TEXT!>class Counter<!> {
    var ownership: @Unique Ownership = Ownership()
    @Manual var level: Int = 0
        <!VIPER_TEXT!>set<!>(value) {
            preconditions { value >= 0 }
            postconditions<Unit> { level == value }
            field = value
        }
}

<!VIPER_TEXT!>class Resetting<!> {
    var ownership: @Unique Ownership = Ownership()
    @Manual var level: Int = 0
        <!VIPER_TEXT!>set<!>(value) { field = 0 }
}

fun <!VIPER_TEXT!>setLevel<!>() {
    val counter = Counter()
    counter.level = 1
    verify(counter.level == 1)
}

fun <!VIPER_TEXT!>setNegativeLevel<!>() {
    val counter = Counter()
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>counter.level = -1<!>
}

fun <!VIPER_TEXT!>readAfterReset<!>() {
    val resetting = Resetting()
    resetting.level = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>resetting.level == 5<!>)
}
