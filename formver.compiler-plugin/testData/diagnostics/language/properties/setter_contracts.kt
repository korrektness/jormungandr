// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Buffer<!>(tail0: Array<Any?>) {
    private var cached: Any? = null
    var size = 0
    var tail: Array<Any?> = tail0
        private <!VIPER_TEXT!>set<!>(value) {
            postconditions<Unit> { tail === value; size == old(size) }
            if (value !== field) {
                cached = null
                field = value
            }
        }

    fun <!VIPER_TEXT!>setTail<!>(a: Array<Any?>) {
        postconditions<Unit> { tail === a; size == old(size) }
        tail = a
    }

    fun <!VIPER_TEXT!>forgetsWrite<!>(a: Array<Any?>) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
        postconditions<Unit> { tail === old(tail) }
        tail = a
    }<!>

    fun <!VIPER_TEXT!>shareArray<!>(): Array<Any?> {
        postconditions<Array<Any?>> { size == old(size); tail === old(tail) }
        val fresh = arrayOfNulls<Any?>(3)
        fresh[0] = this
        return fresh
    }

    fun <!VIPER_TEXT!>shareElement<!>(other: Buffer): Array<Any?> {
        val own: @Unique Buffer = Buffer(tail)
        val before = other.size
        val fresh = arrayOfNulls<Any?>(3)
        fresh[0] = own
        verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>other.size == before<!>)
        return fresh
    }
}

<!VIPER_TEXT!>class Level<!>(level0: Int) {
    var level: Int = level0
        <!VIPER_TEXT!>set<!>(v) {
            preconditions { v > 0 }
            postconditions<Unit> { field == v }
            field = v
        }

    var plain: Int = level0
        <!VIPER_TEXT!>set<!>(v) {
            val before = plain
            run { field = v }
            verify(plain == v)
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>plain == before<!>)
        }

    var broken: Int = level0
        <!VIPER_TEXT!>set<!>(v) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
            postconditions<Unit> { broken == v }
            field = 0
        }<!>
}

<!VIPER_TEXT!>class Zeroed<!>(level0: Int) {
    var level: Int = level0
        <!VIPER_TEXT!>set<!>(v) {
            postconditions<Unit> { level == 0 }
            field = 0
        }
}

fun <!VIPER_TEXT!>sameName<!>(a: Level, b: Zeroed) {
    a.level = 5
    b.level = 5
    verify(b.level == 0)
    a.level = 5
    verify(a.level == 5)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.level == 0<!>)
}

fun <!VIPER_TEXT!>needsPositive<!>(a: Level) {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.level = 0<!>
}

fun <!VIPER_TEXT!>readsAgree<!>(a: Level) {
    val first = a.plain
    verify(first == a.plain)
}

fun <!VIPER_TEXT!>writeWithoutContract<!>(a: Level, b: Level) {
    val before = b.level
    a.plain = 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.level == before<!>)
}

fun <!VIPER_TEXT!>writeThroughAlias<!>(a: Level, b: Level) {
    val before = b.level
    a.level = 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.level == before<!>)
}

interface Port {
    var level: Int
}

<!VIPER_TEXT!>class Guarded<!> : Port {
    override var level: Int = 1
        <!UNSUPPORTED_FEATURE!><!VERIFICATION_SKIPPED!>set<!>(v) {
            preconditions { v > 0 }
            field = v
        }<!>
}

open <!VIPER_TEXT!>class Inheritable<!> {
    var level: Int = 1
        <!UNSUPPORTED_FEATURE!><!VERIFICATION_SKIPPED!>set<!>(v) {
            preconditions { v > 0 }
            field = v
        }<!>
}

<!VIPER_TEXT!>class Unguarded<!> : Port {
    override var level: Int = 1
        <!VIPER_TEXT!>set<!>(v) {
            postconditions<Unit> { level == v }
            field = v
        }
}

fun <!VIPER_TEXT!>writeThroughSupertype<!>(a: Unguarded, b: Port) {
    a.level = 3
    verify(a.level == 3)
    b.level = 4
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.level == 3<!>)
}

open <!VIPER_TEXT!>class Overridable<!> {
    open var level: Int = 1
        <!UNSUPPORTED_FEATURE!><!VERIFICATION_SKIPPED!>set<!>(v) {
            postconditions<Unit> { level == v }
            field = v
        }<!>
}

<!VIPER_TEXT!>class Throwing<!>(level0: Int) {
    var level: Int = level0
        <!UNSUPPORTED_FEATURE!><!VERIFICATION_SKIPPED!>set<!>(v) {
            postconditions<Unit> { false }
            throwsOnlyIf { v < 0 }
            field = v
        }<!>
}

<!VIPER_TEXT!>class Measured<!>(level0: Int) {
    var level: Int = level0
        <!UNSUPPORTED_FEATURE!><!VERIFICATION_SKIPPED!>set<!>(v) {
            preconditions { decreases(v) }
            postconditions<Unit> { false }
            field = v
        }<!>
}

<!VIPER_TEXT!>class Nested<!>(level0: Int) {
    var level: Int = level0
        <!VERIFICATION_SKIPPED!>set<!>(v) {
            val writer = <!UNSUPPORTED_FEATURE!>object : Runnable<!> {
                override fun <!VIPER_TEXT!>run<!>() {
                    val before = this@Nested.level
                    field = v
                    verify(this@Nested.level == v)
                    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>this@Nested.level == before<!>)
                }
            }
            fun <!VIPER_TEXT!>local<!>() {
                field = v
            }
        }
}

var Level.extended: Int
    <!VIPER_TEXT!>get<!>() = plain
    <!VIPER_TEXT!>set<!>(v) {
        preconditions { v > 0 }
        postconditions<Unit> { level == v }
        level = v
    }

fun <!VIPER_TEXT!>writeExtension<!>(a: Level) {
    a.extended = 2
    verify(a.level == 2)
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.extended = 0<!>
}

data <!VIPER_TEXT!>class Key<!>(val id: Int)

<!VIPER_TEXT!>class Cell<!><@LawfulEquality T>(item0: T) {
    var item: T = item0
        <!VIPER_TEXT!>set<!>(v) {
            postconditions<Unit> { item == v }
            field = v
        }

    var confirmed: T = item0
        <!VIPER_TEXT!>set<!>(v) {
            preconditions { item == v }
            field = v
        }
}

fun <!VIPER_TEXT!>confirm<!>(c: Cell<Key>, k: Key) {
    val equal = Key(k.id)
    c.item = k
    c.confirmed = equal
}

fun <!VIPER_TEXT!>confirmOther<!>(c: Cell<Key>, k: Key, other: Key) {
    c.item = k
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.confirmed = other<!>
}

fun <!VIPER_TEXT!>writeThrowing<!>(a: Throwing) {
    a.level = 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}

fun <!VIPER_TEXT!>writeMeasured<!>(a: Measured) {
    a.level = 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>)
}

<!VIPER_TEXT!>class ReadContract<!>(var level: Int) {
    val positive: Int
        <!VERIFICATION_SKIPPED!>get<!>() {
            preconditions { <!UNSUPPORTED_FEATURE!>level > 0<!> }
            return level
        }
    val fixed: Int
        <!VERIFICATION_SKIPPED!>get<!>() {
            postconditions<Int> { <!UNSUPPORTED_FEATURE!>it == 5<!> }
            return level
        }
}
