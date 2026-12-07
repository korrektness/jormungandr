// FULL_JDK

import org.jetbrains.kotlin.formver.plugin.*

@Pure
fun <!VIPER_TEXT!>first<!>(arr: @Unique @Borrowed IntArray): Int {
    preconditions { arr.size > 0 }
    return arr[0]
}

fun <!VIPER_TEXT!>clear<!>(arr: @Unique @Borrowed IntArray) {}

// A loop that only reads an array keeps its contents, both in the body and after the loop.
fun <!VIPER_TEXT!>readOnlyRange<!>(arr: @Unique @Borrowed IntArray) {
    preconditions {
        arr.size > 0 && arr[0] == 5
        forAll<Int> { k -> (0 <= k && k < arr.size) implies (0 <= arr[k] && arr[k] <= 10) }
    }
    var s = 0
    for (i in 0 until arr.size) {
        verify(0 <= arr[i] && arr[i] <= 10)
        s = arr[i]
    }
    verify(arr[0] == 5)
}

fun <!VIPER_TEXT!>readOnlyWhile<!>(arr: @Unique @Borrowed Array<String>) {
    preconditions { arr.size > 1 && arr[1] == "a" }
    var i = 0
    var n = 0
    while (i < arr.size) {
        loopInvariants { 0 <= i && i <= arr.size }
        n += arr[i].length
        i++
    }
    verify(arr[1] == "a")
}

fun <!VIPER_TEXT!>readOnlyThroughPureCall<!>(arr: @Unique @Borrowed IntArray) {
    preconditions { arr.size > 0 && arr[0] == 5 }
    var i = 0
    while (i < 3) {
        loopInvariants { 0 <= i && i <= 3 }
        verify(first(arr) == 5)
        i++
    }
    verify(arr[0] == 5)
}

fun <!VIPER_TEXT!>readOnlyNested<!>(arr: @Unique @Borrowed IntArray) {
    preconditions { arr.size > 0 && arr[0] == 5 }
    for (i in 0 until arr.size) {
        for (j in 0 until i) {
            verify(arr[0] == 5)
        }
    }
    verify(arr[0] == 5)
}

// Loops that write the array, or pass it to a function that may write it, keep only what their invariants say.
fun <!VIPER_TEXT!>writes<!>(arr: @Unique @Borrowed IntArray) {
    preconditions { arr.size > 1 && arr[0] == 5 }
    for (i in 1 until arr.size) {
        arr[i] = 0
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>arr[0] == 5<!>)
}

fun <!VIPER_TEXT!>passesToImpureCall<!>(arr: @Unique @Borrowed IntArray) {
    preconditions { arr.size > 0 && arr[0] == 5 }
    var i = 0
    while (i < 3) {
        loopInvariants { 0 <= i && i <= 3 }
        clear(arr)
        i++
    }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>arr[0] == 5<!>)
}
