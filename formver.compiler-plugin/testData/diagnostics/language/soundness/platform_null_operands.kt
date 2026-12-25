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

<!UNSUPPORTED_FEATURE!>class GenericSuperArgumentRejected(ref: AtomicReference<String>) : Base<String>(ref.get())<!>

fun <!VIPER_TEXT!>nullableTypeArgumentIsNotChecked<!>(ref: AtomicReference<String>) {
    val x = <!OPAQUE_CALL!>ref.get()<!>
    arrayOf<String?>(x)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>x != null<!>)
}
