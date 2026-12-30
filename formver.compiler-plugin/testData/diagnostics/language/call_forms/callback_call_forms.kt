// DIAGNOSTIC_KINDS
// FULL_JDK
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Cell<!>(var n: Int)

<!VIPER_TEXT!>class Holder<!>(var cell: @Unique Cell)

<!VIPER_TEXT!>class Link<!>(var cell: Cell, val value: Int)

<!VIPER_TEXT!>object FunctionValue<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: @Unique Cell, f: (@Borrowed Cell, Int) -> Unit) { preconditions { b.n == 4 }; f(a, 1); verify(b.n == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell, f: (@Borrowed Cell, Int) -> Unit) { preconditions { a.n == 4 }; f(if (c) a else b, 1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell, f: (Cell, Int) -> Link) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ f(<!LOCALITY_MISMATCH!>a<!>, 1) }<!>
    fun <!VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder, f: (@Borrowed Cell, Int) -> Unit) { preconditions { a.n == 4 }; f(a, run { h.cell = a; 1 }); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.cell.n == 4<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>, f: (@Borrowed Cell, Int) -> Unit) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { f(x, 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell, f: (Cell, Int) -> Link) { val link = f(a, 1); link.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

fun <!VIPER_TEXT!>write<!>(cell: Cell, value: Int) { postconditions<Unit> { cell.n == value }; cell.n = value }

<!VIPER_TEXT!>object ReferenceInvoke<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: Cell) { val f = ::write; f.invoke(a, 1); verify(a.n == 1) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: Cell, b: Cell) { val f = ::write; a.n = 4; f.invoke(if (c) a else b, 1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ val f = ::write; f.invoke(<!LOCALITY_MISMATCH!>a<!>, 1) }<!>
    fun <!VERIFICATION_SKIPPED!>moved<!>(a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; val f = ::write; <!UNSUPPORTED_OWNERSHIP!>f.invoke(a, run { h.cell = a; 1 })<!>; verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val f = ::write; val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { f.invoke(x, 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED!>kept<!>(a: @Unique Cell) { preconditions { a.n == 4 }; val f = ::write; <!UNSUPPORTED_OWNERSHIP!>f.invoke(a, 1)<!>; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>object PureCallback<!> {
    fun <!VIPER_TEXT!>set<!>(cell: @Borrowed Cell, value: Int, p: @Pure (Int) -> Boolean) { if (p(value)) cell.n = value }
    fun <!VIPER_TEXT!>keep<!>(cell: Cell, value: Int, p: @Pure (Int) -> Boolean): Link = Link(cell, if (p(value)) value else 0)

    fun <!VIPER_TEXT!>verifies<!>(a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; set(a, 1) { it > 0 }; verify(b.n == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: @Unique Cell, b: @Unique Cell) { preconditions { a.n == 4 }; set(if (c) a else b, 1) { it > 0 }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ keep(<!LOCALITY_MISMATCH!>a<!>, 1) { it > 0 } }<!>
    fun <!VIPER_TEXT!>moved<!>(a: @Unique Cell, h: @Unique Holder) { preconditions { a.n == 4 }; set(a, run { h.cell = a; 1 }) { it > 0 }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>h.cell.n == 4<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Cell>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { set(x, 1) { it > 0 } } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(a: @Unique Cell) { val link = keep(a, 1) { it > 0 }; link.cell.n = 5; verify(<!INVALID_MOVED_ACCESS!>a<!>.n == 4) }
}

<!VIPER_TEXT!>class Source<!>(val value: Int) {
    fun <!VIPER_TEXT!>read<!>(): Int { postconditions<Int> { it == value }; return value }
}

<!VIPER_TEXT!>object CallableReference<!> {
    fun <!VIPER_TEXT!>verifies<!>(a: Source) { val f = a::read; val r = f(); verify(r == a.value) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, a: Source, b: Source) { val f = (if (c) a else b)::read; val r = f(); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == a.value<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Source): () -> Int = <!LOCALITY_MISMATCH!>a::read<!>
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Source>) { val x = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { <!UNUSED_EXPRESSION!>x::read<!> } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED!>kept<!>(a: @Unique Source): () -> Int = <!UNSUPPORTED_OWNERSHIP!>a::read<!>
}

fun interface Action { fun <!VIPER_TEXT!>act<!>(value: Int) }

<!VIPER_TEXT!>object SamConversion<!> {
    fun <!VIPER_TEXT!>keep<!>(action: Action): Action = action
    fun <!VIPER_TEXT!>make<!>(): @Unique Cell = Cell(4)
    fun <!VIPER_TEXT!>consume<!>(cell: @Unique Cell) { }

    fun <!VIPER_TEXT!>verifies<!>(a: Cell, b: @Unique Cell) { preconditions { b.n == 4 }; keep { a.n = it }; verify(b.n == 4) }
    fun <!VERIFICATION_SKIPPED!>conditional<!>(c: Boolean, f: (Int) -> Unit, g: (Int) -> Unit) { <!UNSUPPORTED_FEATURE!>Action(if (c) f else g)<!> }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(a: @Borrowed Cell) { Action <!INVALID_UNIQUENESS_CAPTURE, LOCALITY_MISMATCH!>{ a.n = it }<!> }
    fun <!VERIFICATION_SKIPPED!>nullPlatform<!>(ref: AtomicReference<(Int) -> Unit>) { val x = <!OPAQUE_CALL!>ref.get()<!>; <!UNSUPPORTED_FEATURE!>Action(x)<!>; verify(x == null) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>() { val a = make(); val action = keep { a.n = it }; action.act(5); consume(<!UNIQUENESS_MISMATCH!>a<!>) }
}

<!VIPER_TEXT!>class Handlers<!>(var cell: @Unique Cell, val stored: (@Borrowed Cell, Int) -> Unit, val keeping: (Cell, Int) -> Link, val suspended: suspend (Int) -> Int) {
    val computed: (@Borrowed Cell, Int) -> Unit <!VIPER_TEXT!>get<!>() = stored

    fun <!VIPER_TEXT!>explicitThis<!>(a: @Unique Cell) { preconditions { a.n == 4 }; this.computed(a, 1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VIPER_TEXT!>implicitThis<!>(a: @Unique Cell, b: @Unique Cell) { preconditions { b.n == 4 }; computed(a, 1); verify(b.n == 4) }
}

<!VIPER_TEXT!>class HandlersHolder<!>(var handlers: @Unique Handlers)

val @Unique Handlers.taken: (Int) -> Int <!VIPER_TEXT!>get<!>() = { it }

<!VIPER_TEXT!>object FunctionProperty<!> {
    fun <!VIPER_TEXT!>give<!>(h: @Unique Handlers): Int = 1
    fun <!VIPER_TEXT!>giveFunction<!>(f: @Unique (Int) -> Int) { }
    fun <!VIPER_TEXT!>make<!>(from: Handlers): @Unique Handlers = Handlers(Cell(4), from.stored, from.keeping, from.suspended)
    fun <!VIPER_TEXT!>share<!>(h: Handlers) { }

    fun <!VIPER_TEXT!>verifies<!>(h: @Unique Handlers, a: @Unique Cell) { preconditions { h.cell.n == 4 }; h.stored(a, h.cell.n); verify(h.cell.n == 4) }
    fun <!VIPER_TEXT!>conditional<!>(c: Boolean, h: Handlers, k: Handlers, a: @Unique Cell, b: @Unique Cell) { preconditions { a.n == 4 }; (if (c) h else k).stored(if (c) a else b, 1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>a.n == 4<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowed<!>(h: Handlers, a: @Borrowed Cell) <!EXIT_UNIQUENESS_INCONSISTENCY!>{ h.keeping(<!LOCALITY_MISMATCH!>a<!>, 1) }<!>
    fun <!VIPER_TEXT!>moved<!>(h: @Unique Handlers, k: @Unique HandlersHolder, a: @Unique Cell) { preconditions { h.cell.n == 4 }; h.stored(a, run { k.handlers = h; 1 }); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>k.handlers.cell.n == 5<!>) }
    fun <!VIPER_TEXT!>nullPlatform<!>(ref: AtomicReference<Handlers>, a: Cell) { val h = <!OPAQUE_CALL!>ref.get()<!>; var thrown = false; try { h.stored(a, 1) } catch (e: NullPointerException) { thrown = true }; verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!thrown<!>) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>kept<!>(h: @Unique Handlers, a: @Unique Cell) { h.computed(a, 1); verify(<!INVALID_MOVED_ACCESS!>h<!>.cell.n == 4) }

    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptBeforeArgument<!>(h: @Unique Handlers, a: @Unique Cell) { h.computed(a, give(<!INVALID_MOVED_ACCESS!>h<!>)) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>keptInLoop<!>(c: Boolean, h: @Unique Handlers, a: @Unique Cell) { while (c) { <!ESCAPE_UNIQUENESS_INCONSISTENCY, INVALID_MOVED_ACCESS!>h<!>.<!INVALID_MOVED_ACCESS!>computed<!>(a, 1) } }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>incomplete<!>(h: @Unique Handlers, k: @Unique Holder, a: @Unique Cell) { k.cell = h.cell; <!ESCAPE_UNIQUENESS_INCONSISTENCY!>h<!>.computed(a, 1) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>givenFunction<!>(f: @Unique (Int) -> Int) { giveFunction(f); <!INVALID_MOVED_ACCESS!>f<!>(1) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>sharedReceiver<!>(from: Handlers) { val h = make(from); share(h); <!UNIQUENESS_MISMATCH!>h<!>.taken(1) }
    fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>captured<!>(f: @Borrowed (Int) -> Int): () -> Int = <!INVALID_UNIQUENESS_CAPTURE, LOCALITY_MISMATCH, VERIFICATION_SKIPPED!>{ <!EXIT_UNIQUENESS_INCONSISTENCY!><!INVALID_MOVED_ACCESS!>f<!>(1)<!> }<!>
    suspend fun <!VIPER_TEXT!>suspending<!>(h: @Unique Handlers) { preconditions { h.cell.n == 4 }; h.suspended(1); verify(h.cell.n == 4) }
    suspend fun <!VIPER_TEXT!>suspendingResult<!>(h: @Unique Handlers) { val r = h.suspended(1); verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>r == 1<!>) }
}
