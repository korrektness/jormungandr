// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

open <!VIPER_TEXT!>class Shape<!>
<!VIPER_TEXT!>class Circle<!>(val radius: Int) : Shape()
<!VIPER_TEXT!>class Square<!> : Shape()

interface Reader { fun <!VIPER_TEXT!>read<!>(): Int }

fun <!VIPER_TEXT!>later<!>(f: () -> Int): Int = 0
fun <!VIPER_TEXT!>needsCircle<!>(circle: Circle): Int = 1
fun <!VIPER_TEXT!>needsShape<!>(shape: Shape): Int = 1
fun <!VIPER_TEXT!>needsString<!>(string: String): Int = 1
fun <!VIPER_TEXT!>needsStrings<!>(strings: List<String>): Int = 1

<!VIPER_TEXT!>class Gen<!><out T>(val value: T)
<!VIPER_TEXT!>class Inner<!>(val shape: Shape?)
<!VIPER_TEXT!>class Holder<!>(val shape: Shape?, var mutable: Shape?, val inner: Inner?, val items: Any) {
    val custom: Shape? <!VIPER_TEXT!>get<!>() = shape
    private val own: Shape? = shape
    fun <!VIPER_TEXT!>readThisInLambda<!>(): Int = if (own is Circle) later { needsCircle(own) } else 0
    fun <!VIPER_TEXT!>readThisInMethod<!>(): Reader? {
        if (own !is Circle) return null
        return object : Reader { override fun <!VIPER_TEXT!>read<!>(): Int = needsCircle(own) }
    }
}
<!VERIFICATION_SKIPPED, VIPER_TEXT!>class Delegating<!> { val <!VIPER_TEXT!>delegated<!>: Shape? by <!OPAQUE_CALL, OPAQUE_CALL, OPAQUE_CALL!>lazy<Shape?> { Circle(1) }<!> }
<!VIPER_TEXT!>class Platform<!>(name: String) { val value = <!OPAQUE_CALL!>System.getProperty(name)<!> }
open <!VIPER_TEXT!>class OpenHolder<!>(open val shape: Shape?)
abstract <!VIPER_TEXT!>class Base<!> { abstract val shape: Shape? }
<!VIPER_TEXT!>class Derived<!>(override val shape: Shape?) : Base()

fun <!VIPER_TEXT!>memberValInLambda<!>(h: Holder): Int = if (h.shape is Circle) later { needsCircle(h.shape) } else 0
fun <!VIPER_TEXT!>receiverCastThenMember<!>(b: Base): Int = if (b is Derived && b.shape is Circle) later { needsCircle(b.shape) } else 0
fun <!VIPER_TEXT!>verifyInLambda<!>(h: Holder): Int = if (h.shape is Circle) later { verify(<!USELESS_IS_CHECK!>h.shape is Circle<!>); 1 } else 0
fun <!VIPER_TEXT!>tested<!>(h: Holder): Int { requireNotNull(h.shape); return later { needsShape(h.shape) } }
fun <!VIPER_TEXT!>nestedPath<!>(h: Holder): Int =
    if (h.inner != null && h.inner.shape is Circle) later { later { needsCircle(h.inner.shape) } } else 0
fun <!VIPER_TEXT!>genericPath<!>(g: Gen<Shape?>): Int = if (g.value is Circle) later { needsCircle(g.value) } else 0
fun <!VIPER_TEXT!>aliasedRoot<!>(h: Holder): Int {
    val alias = h
    return if (h.shape is Circle) later { needsCircle(alias.shape) } else 0
}
fun <!VIPER_TEXT!>platformPath<!>(p: Platform): Int = if (p.value != null) later { needsString(p.value) } else 0
fun <!VIPER_TEXT!>untestedPlatformPath<!>(p: Platform): Int = later { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>p.value != null<!>); 1 }
fun <!VIPER_TEXT!>objectMethod<!>(h: Holder): Reader? {
    if (h.shape !is Circle) return null
    return object : Reader { override fun <!VIPER_TEXT!>read<!>(): Int = needsCircle(h.shape) }
}

fun <!VIPER_TEXT!>pathAfterJoin<!>(h: Holder): Int {
    if (h.shape is Circle) needsCircle(h.shape)
    return later { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.shape is Circle<!>); 1 }
}
fun <!VIPER_TEXT!>varRootPath<!>(a: Holder, b: Holder): () -> Int {
    var h = a
    if (h.shape !is Circle) return { 0 }
    val f = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.shape is Circle<!>); 1 }
    h = b
    return f
}
fun <!VIPER_TEXT!>testedAfterCreation<!>(h: Holder): Int {
    val early = { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.shape is Circle<!>); 1 }
    if (h.shape !is Circle) return 0
    return early()
}
fun <!VIPER_TEXT!>disjunction<!>(h: Holder): Int =
    if (h.shape is Circle || h.shape is Square) later { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.shape is Circle<!>); 1 } else 0
fun <!VIPER_TEXT!>otherRoot<!>(a: Holder, b: Holder): Int =
    if (a.shape is Circle) later { verify(<!USELESS_IS_CHECK!>a.shape is Circle<!>); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>b.shape is Circle<!>); 1 } else 0
fun <!VIPER_TEXT!>objectBeforeTest<!>(h: Holder): Reader? {
    val reader = object : Reader { override fun <!VIPER_TEXT!>read<!>(): Int { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.shape is Circle<!>); return 1 } }
    if (h.shape !is Circle) return null
    return reader
}
fun <!VIPER_TEXT!>mutableMember<!>(h: Holder): Int = if (h.mutable is Circle) later { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.mutable is Circle<!>); 1 } else 0
fun <!VIPER_TEXT!>customGetter<!>(h: Holder): Int =
    if (h.custom is Circle) later { val shape = h.custom; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); 1 } else 0
fun <!VIPER_TEXT!>delegatedVal<!>(d: Delegating): Int =
    if (d.delegated is Circle) later { val shape = d.delegated; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); 1 } else 0
fun <!VIPER_TEXT!>openVal<!>(h: OpenHolder): Int =
    if (h.shape is Circle) later { val shape = h.shape; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>shape is Circle<!>); 1 } else 0
fun <!VIPER_TEXT!>otherModuleVal<!>(p: Pair<Any, Int>): Int = if (<!OPAQUE_CALL!>p.first<!> is Circle) later { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!><!OPAQUE_CALL!>p.first<!> is Circle<!>); 1 } else 0

@Suppress("UNCHECKED_CAST")
fun <!VIPER_TEXT!>uncheckedArguments<!>(h: Holder): Int {
    h.items as List<String>
    return later { verify(<!USELESS_IS_CHECK!>h.items is List<*><!>); needsStrings(h.items) }
}

<!VERIFICATION_SKIPPED!>class Initializing<!>(source: Shape?) {
    val shape: Shape?
    val before: Int
    init {
        before = if (this.peek() == 0) 1 else 0
        shape = source
    }
    fun <!VIPER_TEXT!>peek<!>(): Int = if (shape == null) later { verify(<!SENSELESS_COMPARISON!>shape == null<!>); 0 } else 1
}

<!VERIFICATION_SKIPPED, VERIFICATION_SKIPPED, VIPER_TEXT!>class ReadInInit<!>(source: Shape?) {
    val shape: Shape?
    val early: () -> Int
    init {
        early = if (<!UNINITIALIZED_VARIABLE!>this.shape<!> == null) { -> verify(<!SENSELESS_COMPARISON!>shape == null<!>); 1 } else { -> 0 }
        shape = source
    }
}
<!VERIFICATION_SKIPPED, VIPER_TEXT!>class ReadAfterInit<!>(source: Shape?) {
    val shape: Shape? = source
    val reader: () -> Int
    init {
        reader = if (shape is Circle) { -> needsCircle(shape) } else { -> 0 }
    }
}
