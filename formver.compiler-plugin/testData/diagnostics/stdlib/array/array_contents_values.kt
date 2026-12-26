import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Holder<!>(val values: @Unique IntArray)

@Pure
fun <!VIPER_TEXT!>sumFirst<!>(values: @Unique @Borrowed IntArray, end: Int): Long {
    preconditions {
        0 <= end && end <= values.size
        decreases(end)
    }
    return if (end == 0) 0L else sumFirst(values, end - 1) + values[end - 1]
}

@Pure
fun <!VIPER_TEXT!>firstIsSame<!>(names: @Unique @Borrowed Array<String>, name: String): Boolean {
    preconditions { names.size > 0 }
    return names[0] == name
}

@Pure
fun <!VIPER_TEXT!>sizeOrZero<!>(values: @Unique @Borrowed IntArray?): Int = if (values == null) 0 else values.size

@Pure
fun <!VIPER_TEXT!>sizeThroughNullable<!>(values: @Unique @Borrowed IntArray): Int {
    postconditions<Int> { r -> r == values.size }
    return sizeOrZero(values)
}

fun <!VIPER_TEXT!>sumsFollowWrites<!>(values: @Unique @Borrowed IntArray) {
    preconditions { values.size == 2 }
    values[0] = 1
    values[1] = 2
    verify(sumFirst(values, 0) == 0L)
    verify(sumFirst(values, 1) == 1L)
    verify(sumFirst(values, 2) == 3L)
    values[1] = 5
    verify(sumFirst(values, 0) == 0L)
    verify(sumFirst(values, 1) == 1L)
    verify(sumFirst(values, 2) == 6L)
    refute(false)
}

fun <!VIPER_TEXT!>sumsUniqueProperty<!>(holder: @Unique Holder) {
    preconditions { holder.values.size > 0 }
    holder.values[0] = 4
    verify(sumFirst(holder.values, 0) == 0L)
    verify(sumFirst(holder.values, 1) == 4L)
    refute(false)
}

fun <!VIPER_TEXT!>readsReferenceContents<!>(names: @Unique @Borrowed Array<String>) {
    preconditions { names.size == 1 }
    names[0] = "a"
    verify(firstIsSame(names, "a"))
    refute(false)
}

fun <!VIPER_TEXT!>loopKeepsSum<!>(values: @Unique @Borrowed IntArray) {
    preconditions {
        forAll<Int> { k -> (0 <= k && k <= values.size) implies (sumFirst(values, k) >= 0L) }
    }
    postconditions<Unit> {
        sumFirst(values, values.size) == old(sumFirst(values, values.size))
    }
    var i = 0
    while (i < values.size) {
        loopInvariants {
            0 <= i && i <= values.size
            sumFirst(values, values.size) == old(sumFirst(values, values.size))
        }
        i++
    }
}

fun <!VIPER_TEXT!>staleSumFails<!>(values: @Unique @Borrowed IntArray) {
    preconditions { values.size == 1 }
    values[0] = 1
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>sumFirst(values, 1) == 2L<!>)
}

@Pure
fun <!VIPER_TEXT!>first<!>(values: @Unique @Borrowed IntArray): Int {
    preconditions { values.size > 0 }
    return values[0]
}

@Pure
fun <!VIPER_TEXT!>firstThroughCall<!>(values: @Unique @Borrowed IntArray): Int {
    preconditions { values.size > 0 }
    return first(values)
}

// Each of the following fails if an application reads the contents from before a write.
fun <!VIPER_TEXT!>afterWrite<!>(values: @Unique @Borrowed IntArray) {
    preconditions { values.size == 1 && values[0] == 1 }
    values[0] = 2
    verify(first(values) == 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first(values) == 1<!>)
}

fun <!VIPER_TEXT!>underOld<!>(values: @Unique @Borrowed IntArray) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { values.size == 1 && values[0] == 1 }
    postconditions<Unit> {
        old(first(values)) == 1
        first(values) == 2
        first(values) == old(first(values))
    }
    values[0] = 2
}<!>

fun <!VIPER_TEXT!>writingLoop<!>(values: @Unique @Borrowed IntArray) {
    preconditions { values.size == 1 && values[0] == 1 }
    var i = 0
    while (i < 3) {
        loopInvariants {
            0 <= i && i <= 3
            <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>first(values) == 1<!>
        }
        values[0] = 2
        i++
    }
}

fun <!VIPER_TEXT!>nestedAfterWrite<!>(values: @Unique @Borrowed IntArray) {
    preconditions { values.size == 1 && values[0] == 1 }
    values[0] = 2
    verify(firstThroughCall(values) == 2)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>firstThroughCall(values) == 1<!>)
}

fun <!VIPER_TEXT!>sumUnrollsThroughNestedApplications<!>(values: @Unique @Borrowed IntArray): Long {
    preconditions { values.size >= 3 }
    postconditions<Long> { r -> r == sumFirst(values, 3) }
    return values[0].toLong() + values[1] + values[2]
}

fun <!VIPER_TEXT!>wrongNestedSumFails<!>(values: @Unique @Borrowed IntArray): Long {
    preconditions { values.size >= 3 }
    postconditions<Long> { r -> r == sumFirst(values, 3) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return values[0].toLong() + values[1] + values[1]<!>
}
