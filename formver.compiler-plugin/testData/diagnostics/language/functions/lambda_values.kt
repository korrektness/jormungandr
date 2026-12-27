// FULL_JDK
// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Counter<!>(var x: Int)

fun <!VIPER_TEXT!>takesLambda<!>(f: () -> Int): Int = 0

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>runOnUnique<!>(): Int {
    val v: @Unique Counter = Counter(0)
    return <!UNSUPPORTED_OWNERSHIP!>v.run { x }<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>applyOnUnique<!>() {
    val v: @Unique Counter = Counter(0)
    <!UNSUPPORTED_OWNERSHIP!>v.apply { x = 1 }<!>
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>alsoOnUnique<!>() {
    val v: @Unique Counter = Counter(0)
    <!UNSUPPORTED_OWNERSHIP!>v.also { it.x = 1 }<!>
}

fun <!VIPER_TEXT!>runOnInt<!>(): Int = 1.run { this + 1 }

fun <!VIPER_TEXT!>passedToNonInline<!>(): Int = takesLambda { 1 }

fun <!VERIFICATION_SKIPPED!>returnFromMap<!>(xs: List<Int>): Int {
    <!UNCHECKED_LIBRARY_CALL!>xs.map { if (it == 0) <!UNSUPPORTED_FEATURE!>return 0<!>; it }<!>
    return 1
}

fun <!VIPER_TEXT!>returnWithinMap<!>(xs: List<Int>): Int {
    <!UNCHECKED_LIBRARY_CALL!>xs.map {
        if (it < 0) return error("negative")
        if (it == 0) return@map 0
        verify(it != 0)
        it
    }<!>
    return 1
}

sealed <!VIPER_TEXT!>class Node<!>
<!VIPER_TEXT!>class Empty<!> : Node()
<!VIPER_TEXT!>class Leaf<!>(val number: Int) : Node()

fun Node.<!VIPER_TEXT!>reader<!>(): () -> Int = when (this) {
    is Empty -> { ->
        verify(<!IMPOSSIBLE_IS_CHECK_WARNING, VERIFICATION_CONDITION_NOT_ESTABLISHED!>this is Leaf<!>)
        0
    }
    is Leaf -> { -> number }
}

fun Node.<!VIPER_TEXT!>mutableReader<!>(): () -> Int {
    var current: Node = this
    val read = when (current) {
        is Leaf -> { ->
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>current is Leaf<!>)
            0
        }
        else -> { -> 0 }
    }
    current = Empty()
    return read
}

fun <!VIPER_TEXT!>capturedReaders<!>(first: Node, second: Node): () -> Int {
    val local = second
    return when (first) {
        is Leaf -> if (local is Leaf) { -> if (first.number == 0) local.number else 0 } else { -> first.number }
        else -> { -> 0 }
    }
}

fun <!VERIFICATION_SKIPPED!>captureDelegatedLocal<!>(initial: Lazy<Int>): () -> Int {
    val value by initial
    return <!UNSUPPORTED_FEATURE!>{ value }<!>
}

fun <!VIPER_TEXT!>storedInLocal<!>(): Int {
    val f = { 1 }
    return f()
}

fun <!VIPER_TEXT!>returned<!>(): (Int, Int, Int) -> Int = { _, value, _ -> value }

fun <!VIPER_TEXT!>optionalCallback<!>(enabled: Boolean): (() -> Int)? = if (enabled) ({ 1 }) else null

fun <!VIPER_TEXT!>checkOptionalCallback<!>(callback: (() -> Int)?) {
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>callback != null<!>)
}

fun <!VIPER_TEXT!>invokedDirectly<!>(): Int = { 1 }()

fun <!VIPER_TEXT!>safeInvocation<!>(callback: ((Int) -> Unit)?) {
    var calls = 0
    var threw = false
    try { callback?.invoke(++calls) } catch (e: Exception) { threw = true }
    verify(calls == if (callback == null) 0 else 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!threw<!>)
}

fun <!VIPER_TEXT!>checkedReader<!>(node: Node): () -> Int {
    val before = { -> verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>node is Leaf<!>); 0 }
    check(node is Leaf)
    return { -> before(); takesLambda { node.number } }
}

fun <!VIPER_TEXT!>callTwice<!>(f: (Counter, Counter) -> Unit, counter: Counter) { f(counter, counter) }

fun <!VIPER_TEXT!>ownedParameters<!>(counter: Counter) {
    callTwice(<!UNSUPPORTED_FEATURE, VERIFICATION_SKIPPED!>{ a: @Unique Counter, b: @Unique Counter ->
        a.x = 1
        b.x = 2
        verify(a.x == 1)
    }<!>, counter)
}

fun <!VIPER_TEXT!>ownedReceiver<!>(counter: Counter) {
    callTwice(<!UNSUPPORTED_FEATURE!><!VERIFICATION_SKIPPED!>fun @Unique Counter.(other: Counter)<!> {
        this.x = 1
        other.x = 2
        verify(this.x == 1)
    }<!>, counter)
}

val <!VIPER_TEXT!>ownedParameterAtTopLevel<!>: (Counter, Counter) -> Unit = <!UNSUPPORTED_FEATURE, VERIFICATION_SKIPPED!>{ a: @Unique Counter, b: Counter ->
    a.x = 1
    b.x = 2
    verify(a.x == 1)
}<!>
