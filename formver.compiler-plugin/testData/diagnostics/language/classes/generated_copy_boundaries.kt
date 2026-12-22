// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

data <!VIPER_TEXT!>class Record<!>(val value: Int, var changed: Int) {
    val initial = changed

    init {
        changed = 0
    }

    fun <!VIPER_TEXT!>copy<!>(value: Int, ignored: Boolean): Record = Record(this.value, 0)
}

fun <!VIPER_TEXT!>generated<!>(record: Record, value: Int): Record {
    postconditions<Record> { it.value == value }
    return record.copy(value = value)
}

fun <!VIPER_TEXT!>overload<!>(record: Record): Record {
    preconditions { record.value != 42 }
    postconditions<Record> { it.value == 42 }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return record.copy(42, true)<!>
}

fun <!VIPER_TEXT!>mutableField<!>(record: Record): Record {
    postconditions<Record> { it.changed == 42 }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return record.copy(changed = 42)<!>
}

fun <!VIPER_TEXT!>bodyProperty<!>(record: Record): Record {
    postconditions<Record> { it.initial == record.initial }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return record.copy(changed = record.initial + 1)<!>
}

data <!VIPER_TEXT!>class Labelled<!><T>(val value: T, val label: Int)

fun <!VIPER_TEXT!>relabel<!>(item: Labelled<String>, label: Int): Labelled<String> {
    postconditions<Labelled<String>> {
        it.value == item.value
        it.label == label
    }
    return item.copy(label = label)
}

data <!VIPER_TEXT!>class Settings<!>(val level: Int, @Manual val limit: Int)

fun <!VIPER_TEXT!>manualField<!>(settings: Settings): Settings {
    postconditions<Settings> { it.level == 1 }
    return settings.copy(level = 1, limit = 2)
}
