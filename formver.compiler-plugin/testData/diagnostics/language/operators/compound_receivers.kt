// DIAGNOSTIC_KINDS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Plain<!>(var data: IntArray)
<!VIPER_TEXT!>class Generic<!><T>(var data: T)
<!VIPER_TEXT!>class Owned<!>(var data: @Unique IntArray)

fun <!VIPER_TEXT!>plusAssign<!>() {
    var a = IntArray(2)
    <!POSSIBLE_INDEX_OUT_OF_BOUND!>a[run { a = IntArray(10); 5 }]<!> += 1
}

fun <!VIPER_TEXT!>plusAssignInBounds<!>() {
    var a = IntArray(2)
    a[run { a = IntArray(0); 1 }] += 1
}

fun <!VIPER_TEXT!>increment<!>() {
    var a = IntArray(2)
    <!POSSIBLE_INDEX_OUT_OF_BOUND!>a[run { a = IntArray(10); 5 }]<!>++
}

fun <!VIPER_TEXT!>prefixIncrement<!>() {
    var a = IntArray(2)
    ++<!POSSIBLE_INDEX_OUT_OF_BOUND!>a[run { a = IntArray(10); 5 }]<!>
}

fun <!VIPER_TEXT!>incrementInBounds<!>() {
    var a = IntArray(2)
    a[run { a = IntArray(0); 1 }]++
}

fun <!VIPER_TEXT!>genericArray<!>() {
    var a = arrayOf("a", "b")
    <!POSSIBLE_INDEX_OUT_OF_BOUND!>a[run { a = arrayOf("a", "b", "c"); 2 }]<!> += "x"
}

fun <!VIPER_TEXT!>member<!>() {
    val box = Plain(IntArray(2))
    <!POSSIBLE_INDEX_OUT_OF_BOUND!>box.data[run { box.data = IntArray(10); 5 }]<!> += 1
}

fun <!VIPER_TEXT!>genericMember<!>() {
    val box = Generic(IntArray(2))
    <!POSSIBLE_INDEX_OUT_OF_BOUND!>box.data[run { box.data = IntArray(10); 5 }]<!>++
}

fun <!VERIFICATION_SKIPPED!>ownedLocal<!>() {
    var a: @Unique IntArray = IntArray(2)
    <!UNSUPPORTED_OWNERSHIP!>a[run { a = IntArray(10); 5 }] += 1<!>
}

fun <!VERIFICATION_SKIPPED!>ownedMember<!>(p: @Unique @Borrowed Owned) {
    preconditions { p.data.size == 2 }
    <!UNSUPPORTED_OWNERSHIP!>p.data[run { p.data = IntArray(10); 5 }]++<!>
}

fun <!VIPER_TEXT!>replaceData<!>(p: @Unique @Borrowed Owned): Int {
    postconditions<Int> { it == 5 && p.data.size == 10 }
    p.data = IntArray(10)
    return 5
}

fun <!VERIFICATION_SKIPPED!>ownedMemberInCall<!>(p: @Unique @Borrowed Owned) {
    preconditions { p.data.size == 2 }
    <!UNSUPPORTED_OWNERSHIP!>p.data[replaceData(p)] += 1<!>
}

fun <!VIPER_TEXT!>one<!>(a: @Unique @Borrowed IntArray): Int {
    postconditions<Int> { it == 1 }
    return 1
}

fun <!VIPER_TEXT!>ownedUnchanged<!>(p: @Unique @Borrowed Owned) {
    preconditions { p.data.size == 2 && p.data[1] == 3 }
    p.data[one(IntArray(1))] += 1
    verify(p.data[1] == 4)
}

open <!VIPER_TEXT!>class Open<!>(var data: IntArray) {
    open val index: Int = 0
}

fun <!VIPER_TEXT!>overridableGetter<!>(o: Open) {
    if (o.data.size > 3) o.data[o.index * 0] += 1
}

<!VIPER_TEXT!>class Indexed<!>(var data: @Unique IntArray) {
    @Pure val index: Int <!VIPER_TEXT!>get<!>() = 0
}

fun <!VIPER_TEXT!>ownedPureGetter<!>(p: @Unique @Borrowed Indexed) {
    preconditions { p.data.size == 2 }
    p.data[p.index] += 1
}

fun <!VIPER_TEXT!>ownedOtherClass<!>(p: @Unique @Borrowed Owned, other: Plain) {
    preconditions { p.data.size == 2 }
    p.data[run { other.data = IntArray(0); 1 }]++
}
