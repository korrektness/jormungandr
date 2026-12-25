// DIAGNOSTIC_KINDS
// WITH_STDLIB
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class C<!>(var n: Int)

@NeverVerify
private fun <!VIPER_TEXT!>use<!>(c: C, l: MutableList<Array<Any?>>) {
    postconditions<Unit> { c.n == old(c.n) }
}

fun <!VIPER_TEXT!>listPassedOnce<!>(c: C) {
    preconditions { c.n == 5 }
    val l = mutableListOf<Array<Any?>>()
    use(c, l)
    verify(c.n == 5)
    refute(false)
}

@NeverVerify
private fun <!VIPER_TEXT!>useAny<!>(c: C, l: Any) {
    postconditions<Unit> { c.n == old(c.n) }
}

fun <!VIPER_TEXT!>listAsAny<!>(c: C) {
    preconditions { c.n == 5 }
    val l = mutableListOf<Array<Any?>>()
    useAny(c, l)
    verify(c.n == 5)
}

fun <!VIPER_TEXT!>eitherList<!>(c: C, flag: Boolean) {
    preconditions { c.n == 5 }
    val first = mutableListOf<Array<Any?>>()
    val second = mutableListOf<Array<Any?>>()
    use(c, if (flag) first else second)
    verify(c.n == 5)
}

<!VIPER_TEXT!>class Holder<!>(var list: MutableList<C>?)

fun <!VIPER_TEXT!>storesList<!>(c: C, h: Holder) {
    preconditions { c.n == 5 }
    val l = mutableListOf<C>()
    h.list = l
    verify(c.n == 5)
}

fun <!VIPER_TEXT!>returnsList<!>(c: C): MutableList<C> {
    preconditions { c.n == 5 }
    postconditions<MutableList<C>> { c.n == 5 }
    val l = mutableListOf<C>()
    return l
}

fun <!VIPER_TEXT!>joinsList<!>(c: C, flag: Boolean) {
    preconditions { c.n == 5 }
    val l = mutableListOf<C>()
    if (flag) keepList(l)
    verify(c.n == 5)
}

private fun <!VIPER_TEXT!>keepList<!>(l: MutableList<C>) {
    postconditions<Unit> { changes() }
}

fun <!VIPER_TEXT!>setToOne<!>(c: C) {
    postconditions<Unit> { c.n == 1 }
    c.n = 1
}

fun <!VIPER_TEXT!>elementsOfFactories<!>() {
    val a = C(0)
    setToOne(a)
    a.n = 2
    val b = C(0)
    setToOne(b)
    b.n = 2
    val l = <!OPAQUE_CALL!>mutableListOf(a)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 1<!>)
    val m = <!OPAQUE_CALL!>arrayListOf(b)<!>
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.n == 1<!>)
}

fun <!VIPER_TEXT!>elementReadFromList<!>() {
    val l = mutableListOf<C>()
    val c = C(0)
    setToOne(c)
    c.n = 2
    l.add(c)
    val e = l[0]
    verify(e === c)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>e.n == 1<!>)
}

<!VIPER_TEXT!>class Counted<!>(private val items: MutableList<Int>) : MutableList<Int> by items {
    var n: Int = 0
}

@NeverVerify
private fun <!VIPER_TEXT!>useInts<!>(l: MutableList<Int>) {
    postconditions<Unit> { changes() }
}

fun <!VIPER_TEXT!>setCountedToOne<!>(l: Counted) {
    postconditions<Unit> { l.n == 1 }
    l.n = 1
}

fun <!VIPER_TEXT!>passesProgramList<!>(items: MutableList<Int>) {
    val l = Counted(items)
    setCountedToOne(l)
    l.n = 2
    useInts(l)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>l.n == 1<!>)
}

<!VIPER_TEXT!>class CountedIterator<!> : Iterator<Int> {
    var n: Int = 0
    override fun <!VIPER_TEXT!>hasNext<!>(): Boolean = false
    override fun <!VIPER_TEXT!>next<!>(): Int = 0
}

fun <!VIPER_TEXT!>setIteratorToOne<!>(i: CountedIterator) {
    postconditions<Unit> { i.n == 1 }
    i.n = 1
}

private fun <!VIPER_TEXT!>useIterator<!>(i: Iterator<Int>) {
    postconditions<Unit> { changes() }
}

fun <!VIPER_TEXT!>programIterator<!>() {
    val i = CountedIterator()
    setIteratorToOne(i)
    i.n = 2
    val view: Iterator<Int> = i
    useIterator(view)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>i.n == 1<!>)
}
