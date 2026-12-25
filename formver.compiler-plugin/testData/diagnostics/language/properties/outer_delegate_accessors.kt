// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Delegate<!>

open <!VIPER_TEXT!>class Outer<!>(var tag: Int) {
    private operator fun Delegate.<!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: Any?): Int {
        preconditions { tag > 0 }
        postconditions<Int> { r -> r == tag && r > 0 }
        return tag
    }

    private operator fun Delegate.<!VIPER_TEXT!>setValue<!>(thisRef: Any?, property: Any?, value: Int) {
        postconditions<Unit> { tag == value }
        tag = value
    }

    inner <!VERIFICATION_SKIPPED, VIPER_TEXT!>class Inner<!> : Outer(0) { var <!VIPER_TEXT, VIPER_TEXT!>x<!>: Int by <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>Delegate()<!> }
}

<!VIPER_TEXT!>class Unrelated<!>(var tag: Int) {
    private operator fun Delegate.<!VIPER_TEXT!>getValue<!>(thisRef: Any?, property: Any?): Int {
        postconditions<Int> { r -> r > 0 }
        tag = 7
        return 1
    }

    inner <!VERIFICATION_SKIPPED!>class Inner<!> { val <!VIPER_TEXT!>x<!>: Int by Delegate() }
}

fun <!VIPER_TEXT!>readsOuterTag<!>(inner: Outer.Inner) {
    preconditions { inner.tag > 0 }
    val r = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>inner.x<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == inner.tag<!>)
}

fun <!VIPER_TEXT!>writesOuterTag<!>(inner: Outer.Inner) {
    inner.tag = 0
    inner.x = 5
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>inner.tag == 5<!>)
}

fun <!VIPER_TEXT!>readsUnrelatedOuter<!>(outer: Unrelated) {
    val inner = outer.Inner()
    outer.tag = 0
    val r = inner.x
    verify(r > 0)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>outer.tag == 0<!>)
}
