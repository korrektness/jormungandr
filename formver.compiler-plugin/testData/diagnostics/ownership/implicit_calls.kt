// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Keeper<!> {
    var n = 0
    override fun <!VIPER_TEXT!>toString<!>(): String = ""
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = true
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = 0
}

<!VIPER_TEXT!>class HashKeeper<!> {
    var n = 0
    override fun <!VIPER_TEXT!>hashCode<!>(): Int { n = 5; return 0 }
}

<!VIPER_TEXT!>class Plain<!>(var n: Int)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditionalTemplate<!>(c: Boolean) {
    val a: @Unique Keeper = Keeper()
    val b: @Unique Keeper = Keeper()
    val s = "${if (c) a else b}"
    verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditionalEquality<!>(c: Boolean, o: Any) {
    val a: @Unique Keeper = Keeper()
    val b: @Unique Keeper = Keeper()
    val r = (if (c) a else b) == o
    verify(<!INVALID_MOVED_ACCESS!>b<!>.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedEquality<!>(a: @Borrowed Keeper, o: Any) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
    val r = <!LOCALITY_MISMATCH!>a<!> == o
}<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedRightOperand<!>(a: @Borrowed Plain, o: Any) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
    val r = o != <!LOCALITY_MISMATCH!>a<!>
}<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedBranch<!>(a: @Borrowed Plain, o: Any) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
    when (o) {
        <!LOCALITY_MISMATCH!>a<!> -> {}
        else -> {}
    }
}<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedElvisSubject<!>(a: @Borrowed Keeper?, b: @Borrowed Keeper, o: List<Any>) <!EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY!>{
    when (a ?: b) {
        <!LOCALITY_MISMATCH, OPAQUE_CALL!>in o<!> -> {}
        else -> {}
    }
}<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedInheritedToString<!>(a: @Borrowed HashKeeper) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
    val s = "$<!LOCALITY_MISMATCH!>a<!>"
}<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>laterPartReadsKept<!>() {
    val a: @Unique Keeper = Keeper()
    val s = "$a${run { verify(<!INVALID_MOVED_ACCESS!>a.n<!> == 0); "" }}"
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditionalEqualitySubject<!>(c: Boolean, s: Keeper, o: Any) {
    val a: @Unique Keeper = Keeper()
    when (if (c) a else s) {
        o -> {}
        else -> {}
    }
    verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 0)
}

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>conditionalContainsSubject<!>(c: Boolean, s: Keeper, o: List<Any>) {
    val a: @Unique Keeper = Keeper()
    when (if (c) a else s) {
        <!OPAQUE_CALL!>in o<!> -> {}
        else -> {}
    }
    verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 0)
}

@JvmInline
value <!VIPER_TEXT!>class Wrapper<!>(val k: @Unique Keeper)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedValueClass<!>(w: @Borrowed Wrapper) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
    val s = "$<!LOCALITY_MISMATCH!>w<!>"
}<!>

data <!VIPER_TEXT!>class Holder<!>(val k: Keeper)

data <!VIPER_TEXT!>class Items<!>(val items: Array<Keeper>)

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedComponents<!>(h: @Borrowed Holder) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
    val s = "$<!LOCALITY_MISMATCH!>h<!>"
}<!>

fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedElements<!>(i: @Borrowed Items) <!EXIT_UNIQUENESS_INCONSISTENCY!>{
    val s = "$<!LOCALITY_MISMATCH!>i<!>"
}<!>

data <!VIPER_TEXT!>class Values<!>(val i: Int, val s: String, val xs: IntArray)

<!VIPER_TEXT!>enum class Side<!> { LEFT, RIGHT }

<!VIPER_TEXT!>enum class Weight<!>(val grams: Int) { LIGHT(1) }

<!VIPER_TEXT!>object Marker<!>

fun <!VIPER_TEXT!>noProgramCode<!>(
    v: @Borrowed Values, w: @Borrowed Values, e: @Borrowed Side, p: @Borrowed Plain, xs: @Borrowed IntArray,
    g: @Borrowed Weight,
) {
    val s = "$v $e $p $xs $Marker $g"
    val r = v == w || e == Side.LEFT || p == w
}

fun <@LawfulEquality T> <!VIPER_TEXT!>lawfulBorrowed<!>(a: @Borrowed T, b: @Borrowed T) {
    val r = a == b
}

fun <!VIPER_TEXT!>specificationKeepsNothing<!>() {
    val a: @Unique Keeper = Keeper()
    verify(a.n == 0)
}

fun <!VIPER_TEXT!>identityKeepsOwnership<!>() {
    val a: @Unique Plain = Plain(0)
    val r = a == a
    verify(a.n == 0)
}

fun <!VERIFICATION_SKIPPED!>conditionalValueEquality<!>(c: Boolean, o: Any) {
    val a: @Unique Keeper = Keeper()
    val b: @Unique Keeper = Keeper()
    val r = <!UNSUPPORTED_FEATURE!>(if (c) a else b) == o<!>
}

fun <!VERIFICATION_SKIPPED!>whenSubjectValueEquality<!>(o: Any) {
    val a: @Unique Keeper = Keeper()
    when (a) {
        <!UNSUPPORTED_FEATURE!>o<!> -> {}
        else -> {}
    }
}
