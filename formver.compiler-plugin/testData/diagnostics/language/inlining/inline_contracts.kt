import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Gauge<!>(var level: Int)

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>takePositive<!>(n: Int): Int {
    preconditions { n > 0 }
    return n
}

fun <!VIPER_TEXT!>passesPositive<!>(): Int = takePositive(3)

fun <!VIPER_TEXT!>passesNegative<!>(): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>takePositive(-1)<!>

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>passesOn<!>(n: Int): Int {
    preconditions { n > 1 }
    return takePositive(n - 1)
}

fun <!VIPER_TEXT!>nestedMet<!>(): Int = passesOn(2)

fun <!VIPER_TEXT!>nestedUnmet<!>(): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>passesOn(1)<!>

fun <!VIPER_TEXT!>metInSpecification<!>(n: Int): Int {
    preconditions { n > 0 }
    postconditions<Int> { r -> r == takePositive(n) }
    return n
}

fun <!VIPER_TEXT!>unmetInSpecification<!>(): Int {
    postconditions<Int> { r -> r == takePositive(-1) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return -1<!>
}

fun <!VIPER_TEXT!>metUnderGuard<!>(n: Int): Int {
    postconditions<Int> { r -> (n > 0) implies (r == takePositive(n)) }
    return n
}

fun <!VIPER_TEXT!>unmetInVerify<!>() {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>takePositive(-1)<!> == -1)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>checkLevel<!>(g: @Unique @Borrowed Gauge, v: Int) {
    preconditions { g.level == v }
    verify(old(g.level) == v)
}

fun <!VIPER_TEXT!>checksAfterWrite<!>(g: @Unique @Borrowed Gauge) {
    g.level = 7
    checkLevel(g, 7)
}

fun <!VIPER_TEXT!>checksEntryLevel<!>(g: @Unique @Borrowed Gauge) {
    preconditions { g.level == 1 }
    g.level = 7
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>checkLevel(g, 1)<!>
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>raise<!>(g: @Unique @Borrowed Gauge) {
    preconditions { g.level < 100 }
    g.level = g.level + 1
    verify(g.level == old(g.level) + 1)
}

fun <!VIPER_TEXT!>raisesTwice<!>(g: @Unique @Borrowed Gauge) {
    preconditions { g.level == 0 }
    postconditions<Unit> { g.level == 2 }
    raise(g)
    raise(g)
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>raiseToTen<!>(g: @Unique @Borrowed Gauge) {
    preconditions { g.level <= 10 }
    while (g.level < 10) {
        loopInvariants {
            g.level <= 10
            g.level >= old(g.level)
        }
        g.level = g.level + 1
    }
}

fun <!VIPER_TEXT!>raisesInLoop<!>(g: @Unique @Borrowed Gauge) {
    g.level = 5
    raiseToTen(g)
    verify(g.level == 10)
}

inline fun <R> <!VIPER_TEXT!>runs<!>(block: () -> R): R = block()

fun <!VIPER_TEXT!>lambdaReadsCallerEntry<!>(g: @Unique @Borrowed Gauge) {
    preconditions { g.level == 1 }
    g.level = 7
    runs { verify(old(g.level) == 1) }
}

fun <!VIPER_TEXT!>lambdaReadsCallEntry<!>(g: @Unique @Borrowed Gauge) {
    preconditions { g.level == 1 }
    g.level = 7
    runs { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>old(g.level) == 7<!>) }
}

<!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>hasLevel<!>(g: @Unique @Borrowed Gauge, v: Int): Boolean = old(g.level) == v

fun <!VIPER_TEXT!>currentLevelInPostcondition<!>(g: @Unique @Borrowed Gauge) {
    postconditions<Unit> { hasLevel(g, 3) }
    g.level = 3
}

fun <!VIPER_TEXT!>entryLevelInPostcondition<!>(g: @Unique @Borrowed Gauge) <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>{
    preconditions { g.level == 1 }
    postconditions<Unit> { hasLevel(g, 1) }
    g.level = 3
}<!>

<!NOTHING_TO_INLINE!>inline<!> fun Gauge.<!VIPER_TEXT!>sharedAbove<!>(limit: Int): Int {
    preconditions { limit > 0 }
    return limit
}

fun <!VIPER_TEXT!>receiverMet<!>(g: Gauge): Int = g.sharedAbove(2)

fun <!VIPER_TEXT!>receiverUnmet<!>(g: Gauge): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>g.sharedAbove(0)<!>

<!VIPER_TEXT!>class Scaler<!> {
    @SpecOf("scale")
    fun scaleSpec(by: Int) {
        preconditions { by > 0 }
    }

    <!NOTHING_TO_INLINE!>inline<!> fun <!VIPER_TEXT!>scale<!>(factor: Int): Int = factor
}

fun <!VIPER_TEXT!>siblingMet<!>(s: Scaler): Int = s.scale(2)

fun <!VIPER_TEXT!>siblingUnmet<!>(s: Scaler): Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>s.scale(0)<!>
