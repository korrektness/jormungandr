// DIAGNOSTIC_KINDS
// FULL_JDK
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>conditionThrows<!>(ref: AtomicReference<Boolean>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { if (x) { } } catch (e: NullPointerException) { thrown = true }
    verify(thrown || x != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>whileConditionThrows<!>(ref: AtomicReference<Boolean>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { while (x) { break } } catch (e: NullPointerException) { thrown = true }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>doWhileConditionThrows<!>(ref: AtomicReference<Boolean>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { do { } while (x) } catch (e: NullPointerException) { thrown = true }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>rightOperandThrows<!>(ref: AtomicReference<Boolean>, b: Boolean) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { val y = b && x } catch (e: NullPointerException) { thrown = true }
    verify(b || !thrown)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>storedValueThrows<!>(ref: AtomicReference<String>, a: Array<String>) {
    preconditions { a.size > 0 }
    val x = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { a[0] = x } catch (e: NullPointerException) { thrown = true }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>storedValueThrowsBeforeIndex<!>(ref: AtomicReference<Int>, a: IntArray) {
    preconditions { a.size > 0 }
    val x = <!OPAQUE_CALL!>ref.get()<!>
    var ran = false
    try { a.set(value = x, index = run { ran = true; 0 }) } catch (e: NullPointerException) { }
    verify(!ran || x != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ran<!>)
}

fun <!VIPER_TEXT!>nullArrayThrowsAfterValue<!>(ref: AtomicReference<IntArray>, i: Int) {
    val a = <!OPAQUE_CALL!>ref.get()<!>
    if (a != null && (i < 0 || i >= a.size)) return
    var ran = false
    var thrown = false
    try { a.set(value = run { ran = true; 1 }, index = i) } catch (e: NullPointerException) { thrown = true }
    verify(ran)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>filledValueThrows<!>(ref: AtomicReference<Int>, a: IntArray) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { a.fill(x) } catch (e: NullPointerException) { thrown = true }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>nullArrayThrowsBeforeFill<!>(ref: AtomicReference<IntArray>) {
    val a = <!OPAQUE_CALL!>ref.get()<!>
    var ran = false
    try { a.fill(run { ran = true; 1 }) } catch (e: NullPointerException) { }
    verify(!ran || a != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ran<!>)
}

fun <!VIPER_TEXT!>lastIndexThrows<!>(ref: AtomicReference<Array<String>>) {
    val a = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { a.lastIndex } catch (e: NullPointerException) { thrown = true }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>indicesThrow<!>(ref: AtomicReference<IntArray>) {
    val a = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { for (i in a.indices) { } } catch (e: NullPointerException) { thrown = true }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>forEachThrows<!>(ref: AtomicReference<IntArray>) {
    val a = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { a.forEach { } } catch (e: NullPointerException) { thrown = true }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>argumentThrowsBeforeNext<!>(ref: AtomicReference<String>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var ran = false
    try { s.padded(run { ran = true; 1 }) } catch (e: NullPointerException) { }
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ran<!>)
}

fun String.<!VIPER_TEXT!>padded<!>(n: Int) { }

<!VIPER_TEXT!>class Holder<!><T>(val value: T)

open <!VIPER_TEXT!>class Base<!><T>(val value: T)

fun <T> <!VIPER_TEXT!>identity<!>(x: T): T = x

fun <!VERIFICATION_SKIPPED!>genericVarargRejected<!>(ref: AtomicReference<String>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    arrayOf<String>(<!UNSUPPORTED_FEATURE!>x<!>)
    verify(x != null)
}

fun <!VERIFICATION_SKIPPED!>genericArgumentRejected<!>(ref: AtomicReference<String>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    val holder = Holder<String>(<!UNSUPPORTED_FEATURE!>x<!>)
    verify(x != null)
}

fun <!VIPER_TEXT!>inferredTypeArgumentRejected<!>(ref: AtomicReference<String>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    val y: String = identity(x)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x != null<!>)
}

class GenericSuperArgumentRejected(ref: AtomicReference<String>) : Base<String>(<!UNSUPPORTED_FEATURE!>ref.get()<!>)

fun <!VIPER_TEXT!>nullableTypeArgumentIsNotChecked<!>(ref: AtomicReference<String>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    arrayOf<String?>(x)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x != null<!>)
}

fun <!VERIFICATION_SKIPPED!>concatenationReceiverRejected<!>(ref: AtomicReference<String>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    <!UNSUPPORTED_FEATURE!>s<!> + "a"
    verify(s != null)
}

fun <!VERIFICATION_SKIPPED!>primitiveToStringReceiverRejected<!>(ref: AtomicReference<Int>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    <!UNSUPPORTED_FEATURE!>x<!>.toString()
    verify(x != null)
}

fun <!VERIFICATION_SKIPPED!>collectionQueryRejected<!>(ref: AtomicReference<String>, xs: List<String>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    xs.contains(<!UNSUPPORTED_FEATURE!>s<!>)
    verify(s != null)
}

fun <!VERIFICATION_SKIPPED!>mapQueryRejected<!>(ref: AtomicReference<String>, m: Map<String, Int>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    m[<!UNSUPPORTED_FEATURE!>s<!>]
    verify(s != null)
}

fun <!VIPER_TEXT!>ifResultThrows<!>(ref: AtomicReference<String>, b: Boolean) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { val y: String = if (b) s else "a" } catch (e: NullPointerException) { thrown = true }
    verify(!thrown || b)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>elseResultThrows<!>(ref: AtomicReference<String>, b: Boolean) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { val y: String = if (b) "a" else s } catch (e: NullPointerException) { thrown = true }
    verify(!thrown || !b)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>tryResultThrows<!>(ref: AtomicReference<String>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { val y: String = try { s } finally { } } catch (e: NullPointerException) { thrown = true }
    verify(thrown || s != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>catchResultIsNotNull<!>(ref: AtomicReference<String>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var returned = false
    try {
        val y: String = try { throw IllegalStateException() } catch (e: IllegalStateException) { s }
        returned = true
    } catch (e: NullPointerException) { }
    verify(!returned || s != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!returned<!>)
}

fun <!VIPER_TEXT!>elvisResultThrows<!>(ref: AtomicReference<String>, x: String?) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { val y: String = x ?: s } catch (e: NullPointerException) { thrown = true }
    verify(!thrown || x == null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>whenSubjectThrows<!>(ref: AtomicReference<String>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { when (val y: String = s) { else -> { } } } catch (e: NullPointerException) { thrown = true }
    verify(thrown || s != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

fun <!VIPER_TEXT!>lambdaResultThrows<!>(ref: AtomicReference<String>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { run<String> { s } } catch (e: NullPointerException) { thrown = true }
    verify(thrown || s != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>)
}

interface Named {
    val name: String
    fun <!VIPER_TEXT!>label<!>(): String
}

<!VIPER_TEXT!>class InferredResults<!>(val ref: AtomicReference<String>) : Named {
    override val name <!VERIFICATION_SKIPPED!>get<!>() = <!UNSUPPORTED_FEATURE!>ref.get()<!>
    override fun <!VERIFICATION_SKIPPED!>label<!>() = <!UNSUPPORTED_FEATURE!>ref.get()<!>
}

interface Titled {
    val title: String
}

class InferredProperty(ref: AtomicReference<String>) : Titled {
    override val title = <!UNSUPPORTED_FEATURE!>ref.get()<!>
}

fun <!VIPER_TEXT!>discardedResultIsNotChecked<!>(ref: AtomicReference<String>, b: Boolean) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    var thrown = false
    try { if (b) <!UNUSED_EXPRESSION!>s<!> } catch (e: NullPointerException) { thrown = true }
    verify(!thrown)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>s != null<!>)
}

<!VIPER_TEXT!>class GenericBox<!><T>(var value: T)

var <T> GenericBox<T>.contents: T
    <!VIPER_TEXT!>get<!>() = value
    <!VIPER_TEXT!>set<!>(v) { value = v }

fun <!VERIFICATION_SKIPPED!>genericPropertyValueRejected<!>(box: GenericBox<String>, ref: AtomicReference<String>) {
    val s = <!OPAQUE_CALL!>ref.get()<!>
    box.contents = <!UNSUPPORTED_FEATURE!>s<!>
    val stored: Any? = s
    verify(stored != null)
}

fun <!VIPER_TEXT!>genericPropertyNullableValue<!>(box: GenericBox<String?>, ref: AtomicReference<String>) {
    box.contents = <!OPAQUE_CALL!>ref.get()<!>
}

fun <!VIPER_TEXT!>earlyCallbackThrows<!>(ref: AtomicReference<(Int) -> Int>) {
    val k = <!OPAQUE_CALL!>ref.get()<!>
    var ran = false
    try { with(block = k, receiver = run { ran = true; 1 }) } catch (e: NullPointerException) { }
    verify(!ran || k != null)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ran<!>)
}

fun <!VIPER_TEXT!>callbackAfterReceiverIsChecked<!>(ref: AtomicReference<(Int) -> Int>) {
    val k = <!OPAQUE_CALL!>ref.get()<!>
    3.let(k)
    verify(k != null)
}
