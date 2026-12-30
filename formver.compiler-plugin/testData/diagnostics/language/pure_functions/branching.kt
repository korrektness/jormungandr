// FULL_JDK
// DIAGNOSTIC_KINDS

import org.jetbrains.kotlin.formver.plugin.Pure
import org.jetbrains.kotlin.formver.plugin.implies
import org.jetbrains.kotlin.formver.plugin.postconditions
import org.jetbrains.kotlin.formver.plugin.preconditions
import org.jetbrains.kotlin.formver.plugin.verify

@Pure
fun <!VIPER_TEXT!>noAssignmentInBlocks<!>(a: Boolean): Int {
    var result = 0
    if (a) {
    } else {
    }
    result = result + 1
    return result
}

@Pure
fun <!VIPER_TEXT!>simpleBranching<!>(a: Boolean): Int {
    var result = 0
    if (a) {
        result = result + 1
    } else {
        result = result + 2
    }
    return result
}

@Pure
fun <!VIPER_TEXT!>nestedBranching<!>(a: Boolean, b: Boolean): Int {
    var result = 0
    if (a) {
        result = 1 + result
        if (b) {
            result = 2 + result
        } else {
            result = 3 + result
        }
    } else {
        if (b) {
            result = 4 + result
        } else {
            result = 5 + result
        }
        result = 6 + result
    }
    result = 7 + result
    return result
}

@Pure
fun <!VIPER_TEXT!>whenExpressionSimple<!>(x: Int): Int {
    var y = 0
    when (x) {
        1 -> {
            y = 10
        }

        2 -> {
            return 20
        }

        else -> {
            y = 30
        }
    }
    return y + 1
}

@Pure
fun <!VIPER_TEXT!>whenNoArgumentBranching<!>(x: Int, y: Int): Int {
    when {
        x == 0 -> return 0
        x > 0 && y > 0 -> return 1
        x < 0 || y < 0 -> return -1
        else -> {
            var z = 5
            return z
        }
    }
}

@Pure
fun <!VIPER_TEXT!>stringEqualityBranching<!>(input: String): Boolean {
    var isValid = false
    if (input == "admin") {
        return true
    } else {
        if (input == "user") {
            isValid = true
        } else {
            isValid = false
        }
    }
    return isValid
}

@Pure
fun <!VIPER_TEXT!>sequentialIfWithMutation<!>(): Int {
    var x = 10
    if (x > 5) {
        x = 2
    } else {
        x = 20
    }
    if (x == 2) {
        return 100
    }
    return 0
}

@Pure
fun <!VIPER_TEXT!>complexBooleanReturn<!>(x: Int): Boolean {
    if (x > 100) {
        return true
    }
    var result = false
    if (x > 50) {
        result = true
    } else {
        if (x < 0) {
            return false
        }
        result = true
    }
    if (result) {
        return false
    } else {
        return true
    }
}

@Pure
fun <!VIPER_TEXT!>safeDivide<!>(x: Int, y: Int): Int {
    preconditions { x > -2147483648 }
    var res = 0
    if (y != 0) {
        res = x / y
    }
    return res
}

@Pure
fun <!VIPER_TEXT!>getStringLength<!>(obj: Any): Int {
    var len = -1
    if (obj is String) {
        len = obj.length
    }
    return len
}

@Pure
fun <!VIPER_TEXT!>safeNestedDivide<!>(x: Int, y: Int, z: Int): Int {
    preconditions { x > -2147483648 }
    var res = 0
    if (y != 0) {
        if (z != 0) {
            res = (x / y) / z
        }
    }
    return res
}

@Pure
fun <!VIPER_TEXT!>safeInverseDifference<!>(x: Int, y: Int): Int {
    preconditions {
        x.toLong() - y.toLong() >= -2147483648L
        x.toLong() - y.toLong() <= 2147483647L
    }
    var res = 0
    if (x != y) {
        res = 100 / (x - y)
    }
    return res
}

@Pure
fun <!VIPER_TEXT!>joinReadInSiblingBranches<!>(a: Boolean, b: Boolean): Int {
    postconditions<Int> { result -> a implies (result == 1) }
    var x = 0
    if (a) x = 1
    if (b) return x
    return x
}

<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>@Pure
fun <!VIPER_TEXT!>joinReadInSiblingBranchesFalseClaim<!>(a: Boolean, b: Boolean): Int {
    postconditions<Int> { result -> !b implies (result == 0) }
    var x = 0
    if (a) x = 1
    if (b) return x
    return x
}<!>

@Pure
fun <!VIPER_TEXT!>longDisjunction<!>(c: Int): Boolean {
    postconditions<Boolean> { result -> result == (0 <= c && c <= 62) }
    return c == 0 || c == 1 || c == 2 || c == 3 || c == 4 || c == 5 || c == 6 || c == 7 ||
        c == 8 || c == 9 || c == 10 || c == 11 || c == 12 || c == 13 || c == 14 || c == 15 ||
        c == 16 || c == 17 || c == 18 || c == 19 || c == 20 || c == 21 || c == 22 || c == 23 ||
        c == 24 || c == 25 || c == 26 || c == 27 || c == 28 || c == 29 || c == 30 || c == 31 ||
        c == 32 || c == 33 || c == 34 || c == 35 || c == 36 || c == 37 || c == 38 || c == 39 ||
        c == 40 || c == 41 || c == 42 || c == 43 || c == 44 || c == 45 || c == 46 || c == 47 ||
        c == 48 || c == 49 || c == 50 || c == 51 || c == 52 || c == 53 || c == 54 || c == 55 ||
        c == 56 || c == 57 || c == 58 || c == 59 || c == 60 || c == 61 || c == 62
}

fun <!VIPER_TEXT!>longDisjunctionRejectsOutside<!>() {
    verify(longDisjunction(62))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>longDisjunction(63)<!>)
}
