// UNIQUE_CHECK_ONLY

import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique

fun nondet(): Boolean {
    return false
}

fun consume(x: @Unique Any) {}

fun `assign local after accessing it as statement`(x: @Unique Any) {
    <!UNUSED_EXPRESSION!>x<!>
    val y: @Unique Any = x
}

// Var assignments

fun `assign shared`(x: Any) {
    var y: Any

    y = x

    consume(<!UNIQUENESS_MISMATCH!>y<!>)
}

fun `assign borrowed`(x: @Borrowed Any) <!EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY!>{
    var y: @Borrowed Any

    y = x

    consume(<!LOCALITY_MISMATCH, UNIQUENESS_MISMATCH!>y<!>)
}<!>

fun `assign unique`(x: @Unique Any) {
    var y: @Unique Any

    y = x

    consume(y)
}

fun `assign unique-borrowed`(x: @Unique @Borrowed Any) <!EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY!>{
    var y: @Unique @Borrowed Any

    y = x

    consume(<!LOCALITY_MISMATCH!>y<!>)
}<!>

// Var declarations

fun `assign shared in declaration`(x: Any) {
    var y = x

    consume(<!UNIQUENESS_MISMATCH!>y<!>)
}

fun `assign borrowed in declaration`(x: @Borrowed Any) <!EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY!>{
    var y: @Borrowed Any = x

    consume(<!LOCALITY_MISMATCH, UNIQUENESS_MISMATCH!>y<!>)
}<!>

fun `assign unique in unique declaration`(x: @Unique Any) {
    var y: @Unique Any = x

    consume(y)
}

fun `assign unique in shared declaration`(x: @Unique Any) {
    var y = x

    consume(y)
}

fun `assign unique-borrowed in borrowed declaration`(x: @Unique @Borrowed Any) <!EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY!>{
    var y: @Borrowed Any = x

    consume(<!LOCALITY_MISMATCH, UNIQUENESS_MISMATCH!>y<!>)
}<!>

fun `assign unique-borrowed in unique-borrowed declaration`(x: @Unique @Borrowed Any) <!EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY!>{
    var y: @Unique @Borrowed Any = x

    consume(<!LOCALITY_MISMATCH!>y<!>)
}<!>

// Assignment chaining

fun `chain shared assignments`(x: Any) {
    var y: Any
    var z: Any

    y = x
    z = y

    consume(<!UNIQUENESS_MISMATCH!>z<!>)
}

fun `chain borrowed assignments`(x: @Borrowed Any) <!EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY!>{
    var y: @Borrowed Any
    var z: @Borrowed Any

    y = x
    z = y

    consume(<!LOCALITY_MISMATCH, UNIQUENESS_MISMATCH!>z<!>)
}<!>

fun `chain unique assignments`(x: @Unique Any) {
    var y: @Unique Any
    var z: @Unique Any

    y = x
    z = y

    consume(z)
}

fun `chain unique-borrowed assignments`(x: @Unique @Borrowed Any) <!EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY, EXIT_UNIQUENESS_INCONSISTENCY!>{
    var y: @Unique @Borrowed Any
    var z: @Unique @Borrowed Any

    y = x
    z = y

    consume(<!LOCALITY_MISMATCH!>z<!>)
}<!>

// Conditional assignments

fun `assign unique or shared`(x: @Unique Any, y: Any) {
    var z: Any;

    if (nondet()) {
        z = x
    } else {
        z = y
    }

    consume(<!UNIQUENESS_MISMATCH!>z<!>)
}

fun `move unique and then reassign`(x: @Unique Any) {
    var y = x
    var z = y
    y = Any()
    consume(y)
}

// Looping assignments

fun `assign unique to shared in loop`(x: @Unique Any, y: @Unique Any) {
    var z = y;

    while (nondet()) {
        z = <!INVALID_MOVED_ACCESS!>x<!>
    }

    consume(z)
}

fun `assign local in if`(x: @Unique Any) {
    val y: @Unique Any = if (false) {
        val y: @Unique Any = x
        y
    } else {
        x
    }
}

class L(var next: @Unique L?)

fun `advance to own field keeps new field`(x: @Unique L?): @Unique L? {
    var p: @Unique L? = x
    if (p != null) {
        p = p.next
    }
    if (p != null) {
        val q: @Unique L? = p.next
        p.next = q
    }
    return p
}

// Declarations initialized from calls

fun makeUnique(): @Unique Any = Any()

fun makeShared(): Any = Any()

fun `declare from unique call`() {
    val y = makeUnique()
    consume(y)
}

fun `declare from shared call`() {
    val y = makeShared()
    consume(<!UNIQUENESS_MISMATCH!>y<!>)
}

fun `declare from constructor`() {
    val y = Any()
    consume(<!UNIQUENESS_MISMATCH!>y<!>)
}

fun `declare from unique call or unique path`(x: @Unique Any) {
    val y = if (nondet()) x else makeUnique()
    consume(y)
}

fun `declare from shared call or unique path`(x: @Unique Any) {
    val y = if (nondet()) x else makeShared()
    consume(<!UNIQUENESS_MISMATCH!>y<!>)
}
