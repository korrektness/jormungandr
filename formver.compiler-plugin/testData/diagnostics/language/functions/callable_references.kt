// FULL_JDK
// DIAGNOSTIC_KINDS
// WITH_STDLIB

import java.io.File
import org.jetbrains.kotlin.formver.plugin.*

fun <!VIPER_TEXT!>requirePositive<!>(x: Int): Int {
    preconditions { x > 0 }
    postconditions<Int> { it == x }
    return x
}

fun <!VIPER_TEXT!>aliasReference<!>() {
    val ref: (Int) -> Int = ::requirePositive
    val alias = ref
    val result = alias.invoke(1)
    verify(result == 1)
}

fun <!VIPER_TEXT!>badArgument<!>() {
    val ref = ::requirePositive
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>ref(0)<!>
}

fun <!VIPER_TEXT!>scopeBadArgument<!>() {
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>0.let(block = ::requirePositive)<!>
}

<!VIPER_TEXT!>class Source<!>(val expected: String) {
    fun <!VIPER_TEXT!>isBundled<!>(path: String): Boolean {
        postconditions<Boolean> { it == (path == expected) }
        return path == expected
    }
}

fun <!VIPER_TEXT!>boundReference<!>(sources: Source, other: Source, path: String) {
    var receiver = sources
    val bound: (String) -> Boolean = receiver::isBundled
    receiver = other
    val answer = path.let(bound)
    verify(answer == (path == sources.expected))
}

fun <!VIPER_TEXT!>reorderedWithReference<!>(sources: Source, path: String, fail: Boolean) {
    var trace = 0
    try {
        val result = with(
            block = (run { trace = trace * 10 + 1; if (fail) throw IllegalArgumentException(); sources })::isBundled,
            receiver = run { trace = trace * 10 + 2; path },
        )
        verify(!fail && trace == 12 && result == (path == sources.expected))
    } catch (e: IllegalArgumentException) {
        verify(trace == if (fail) 1 else 12)
    }
}

<!VIPER_TEXT!>object ReferenceSingleton<!> {
    fun <!VIPER_TEXT!>argument<!>(value: Int): Int {
        postconditions<Int> { it == value }
        return value
    }
}

fun <!VIPER_TEXT!>boundSingletonReference<!>() {
    val ref = ReferenceSingleton::argument
    val result = ref(7)
    verify(result == 7)
}

<!VIPER_TEXT!>class Bundled<!>(private val sources: Source) {
    fun <!VIPER_TEXT!>contains<!>(path: String?): Boolean = path?.let(sources::isBundled) == true
}

fun <!VIPER_TEXT!>ownedSource<!>(): @Unique Source = Source("")

fun <!VERIFICATION_SKIPPED!>ownedCapture<!>() {
    val bound = <!UNSUPPORTED_OWNERSHIP!>ownedSource()::isBundled<!>
    bound("")
}

fun <!VIPER_TEXT!>dropResult<!>() {
    val adapter: (Int) -> Unit = ::requirePositive
    val result: Any = adapter(1)
    verify(Unit == result)
}

<!VIPER_TEXT!>class ReferenceBox<!>(var value: Int)

fun <!VIPER_TEXT!>setReferenceBox<!>(box: ReferenceBox) {
    box.value = 1
}

fun <!VIPER_TEXT!>sharedScopeReceiver<!>(box: ReferenceBox) {
    box.let(::setReferenceBox)
}

fun <!VIPER_TEXT!>ownedReferenceBox<!>(): @Unique ReferenceBox = ReferenceBox(0)

fun <!VERIFICATION_SKIPPED!>ownedScopeReceiver<!>() {
    <!UNSUPPORTED_OWNERSHIP!>ownedReferenceBox().let(::setReferenceBox)<!>
}

fun <!VERIFICATION_SKIPPED!>ownedWithReceiver<!>() {
    <!UNSUPPORTED_OWNERSHIP!>with(receiver = ownedReferenceBox(), block = ::setReferenceBox)<!>
}

fun <!VERIFICATION_SKIPPED!>ownedReorderedWithReceiver<!>() {
    <!UNSUPPORTED_OWNERSHIP!>with(block = ::setReferenceBox, receiver = ownedReferenceBox())<!>
}

fun <!VERIFICATION_SKIPPED!>ownedDirectArgument<!>() {
    val ref = ::setReferenceBox
    <!UNSUPPORTED_OWNERSHIP!>ref(ownedReferenceBox())<!>
}

fun <!VIPER_TEXT!>isNullArgument<!>(text: String?): Boolean {
    postconditions<Boolean> { it == (text == null) }
    return text == null
}

fun <!VIPER_TEXT!>nullableReferenceArguments<!>() {
    val ref = ::isNullArgument
    val direct = ref(null)
    val scoped = with(null, ::isNullArgument)
    verify(direct && scoped)
}

fun <!VIPER_TEXT!>firstReferenceArgument<!>(first: String, second: String): String {
    postconditions<String> { it == first }
    return first
}

fun <!VIPER_TEXT!>snapshotReferenceArguments<!>() {
    var first = "before"
    val ref = ::firstReferenceArgument
    val result = ref(first, run { first = "after"; first })
    verify(result == "before")
}

fun <!VIPER_TEXT!>throwingTarget<!>(x: Int) {
    throwsOnlyIf { x < 0 }
    if (x < 0) throw IllegalArgumentException()
}

fun <!VIPER_TEXT!>unexpectedThrow<!>(x: Int) {
    throwsOnlyIf { false }
    val ref = ::throwingTarget
    <!THROWS_CONDITION_NOT_ESTABLISHED!>ref(x)<!>
}

fun <!VIPER_TEXT!>allowedThrow<!>(x: Int) {
    throwsOnlyIf { x < 0 }
    x.let(::throwingTarget)
}

fun <!VIPER_TEXT!>pathFile<!>(path: String?): File? = path?.let(::File)

fun <!VIPER_TEXT!>nullableFilePath<!>(path: String?): File {
    throwsOnlyIf { false }
    val create: (String?) -> File = ::File
    return <!THROWS_CONDITION_NOT_ESTABLISHED!>create(path)<!>
}

fun <!VIPER_TEXT!>trimString<!>(text: String): String = text.let(String::trim)

fun <!VIPER_TEXT!>platformTrim<!>() {
    val text = <!OPAQUE_CALL!>System.getProperty("snakt.absent")<!>
    try { text.let(String::trim) } catch (e: Exception) { verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>false<!>) }
}

fun <!VERIFICATION_SKIPPED!>lazyTrim<!>(text: String): Sequence<String> = <!OPAQUE_CALL!><!OPAQUE_CALL!>text.lineSequence()<!>.map(<!UNSUPPORTED_FEATURE!>String::trim<!>)<!>

fun <!VERIFICATION_SKIPPED!>unavailableTarget<!>(file: File): String = file.let(<!UNSUPPORTED_FEATURE!>File::getCanonicalPath<!>)

fun <!VERIFICATION_SKIPPED!>escapedReference<!>(): (Int) -> Int = <!UNSUPPORTED_FEATURE!>::requirePositive<!>

<!VIPER_TEXT!>class ReferenceOwner<!>(val cell: @Unique ReferenceBox)

fun <!VERIFICATION_SKIPPED!>ownerFactory<!>(): (ReferenceBox) -> ReferenceOwner = <!UNSUPPORTED_FEATURE!>::ReferenceOwner<!>

fun <!VIPER_TEXT!>applyFactory<!>(factory: (ReferenceBox) -> ReferenceOwner, cell: ReferenceBox) = factory(cell)

fun <!VERIFICATION_SKIPPED!>ownerFactoryArgument<!>(cell: ReferenceBox) = applyFactory(<!UNSUPPORTED_FEATURE!>::ReferenceOwner<!>, cell)

<!VIPER_TEXT!>class BorrowingConstructor<!>(cell: @Borrowed ReferenceBox)

fun <!VERIFICATION_SKIPPED!>borrowingFactory<!>(): (ReferenceBox) -> BorrowingConstructor = <!UNSUPPORTED_FEATURE!>::BorrowingConstructor<!>

<!VIPER_TEXT!>class MemberTarget<!> {
    @Unique fun <!VIPER_TEXT!>take<!>() {}
    @Borrowed fun <!VIPER_TEXT!>inspect<!>() {}
    fun <!VIPER_TEXT!>keep<!>(cell: @Unique ReferenceBox) {}
    fun <!VIPER_TEXT!>peek<!>(cell: @Borrowed ReferenceBox) {}
    fun <!VIPER_TEXT!>apply<!>(n: Int): Int {
        preconditions { n > 0 }
        return n
    }
}

fun <!VERIFICATION_SKIPPED!>ownedMemberFactory<!>(): (MemberTarget) -> Unit = <!UNSUPPORTED_FEATURE!>MemberTarget::take<!>

fun <!VERIFICATION_SKIPPED!>borrowedMemberFactory<!>(): (MemberTarget) -> Unit = <!UNSUPPORTED_FEATURE!>MemberTarget::inspect<!>
fun <!VERIFICATION_SKIPPED!>boundOwnedMember<!>(target: MemberTarget): () -> Unit = <!UNSUPPORTED_FEATURE!>target::take<!>
fun <!VERIFICATION_SKIPPED!>boundBorrowedMember<!>(target: MemberTarget): () -> Unit = <!UNSUPPORTED_FEATURE!>target::inspect<!>
fun <!VERIFICATION_SKIPPED!>unboundOwnedFormal<!>(): (MemberTarget, ReferenceBox) -> Unit = <!UNSUPPORTED_FEATURE!>MemberTarget::keep<!>
fun <!VERIFICATION_SKIPPED!>boundOwnedFormal<!>(target: MemberTarget): (ReferenceBox) -> Unit = <!UNSUPPORTED_FEATURE!>target::keep<!>
fun <!VERIFICATION_SKIPPED!>unboundBorrowedFormal<!>(): (MemberTarget, ReferenceBox) -> Unit = <!UNSUPPORTED_FEATURE!>MemberTarget::peek<!>
fun <!VERIFICATION_SKIPPED!>boundBorrowedFormal<!>(target: MemberTarget): (ReferenceBox) -> Unit = <!UNSUPPORTED_FEATURE!>target::peek<!>

fun <!VIPER_TEXT!>useBox<!>(callback: (ReferenceBox) -> Unit, box: ReferenceBox) = callback(box)
fun <!VERIFICATION_SKIPPED!>ownedFormalArgument<!>(target: MemberTarget, box: ReferenceBox) = useBox(<!UNSUPPORTED_FEATURE!>target::keep<!>, box)

fun @Unique ReferenceBox.<!VIPER_TEXT!>seize<!>() {}
fun @Borrowed ReferenceBox.<!VIPER_TEXT!>glance<!>() {}
fun <!VERIFICATION_SKIPPED!>ownedExtensionFactory<!>(): (ReferenceBox) -> Unit = <!UNSUPPORTED_FEATURE!>ReferenceBox::seize<!>
fun <!VERIFICATION_SKIPPED!>borrowedExtensionFactory<!>(): (ReferenceBox) -> Unit = <!UNSUPPORTED_FEATURE!>ReferenceBox::glance<!>
fun <!VERIFICATION_SKIPPED!>ownedExtensionArgument<!>(box: ReferenceBox) = useBox(<!UNSUPPORTED_FEATURE!>ReferenceBox::seize<!>, box)
fun <!VERIFICATION_SKIPPED!>boundOwnedExtension<!>(box: ReferenceBox): () -> Unit = <!UNSUPPORTED_FEATURE!>box::seize<!>
fun <!VERIFICATION_SKIPPED, VIPER_TEXT!>borrowedCapture<!>(box: @Borrowed ReferenceBox): () -> Unit = <!LOCALITY_MISMATCH!>box::bump<!>

fun <!VIPER_TEXT!>holdAction<!>(action: () -> Boolean) {}
inline fun <!VIPER_TEXT!>deferCallback<!>(crossinline callback: (String) -> Boolean) = holdAction { callback("") }
fun <!VIPER_TEXT!>deferBound<!>(source: Source) = deferCallback(source::isBundled)
fun <!VIPER_TEXT!>aliasEscape<!>(source: Source) {
    val bound = source::isBundled
    holdAction { bound("") }
}

fun <!VIPER_TEXT!>unboundFactory<!>(): (MemberTarget, Int) -> Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>MemberTarget::apply<!>
fun <!VIPER_TEXT!>boundFactory<!>(target: MemberTarget): (Int) -> Int = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>target::apply<!>

fun <!VIPER_TEXT!>consumeCallback<!>(callback: (String) -> Boolean) {}

fun <!VIPER_TEXT!>evaluateBeforeEscape<!>(source: Source) {
    var calls = 0
    consumeCallback((run { calls++; source })::isBundled)
    verify(calls == 1)
}

fun <!VIPER_TEXT!>boxFactory<!>(): (Int) -> ReferenceBox = ::ReferenceBox

<!VIPER_TEXT!>class PositiveBox<!> {
    constructor(value: Int) { preconditions { value > 0 } }
}

fun <!VIPER_TEXT!>restrictedFactory<!>(): (Int) -> PositiveBox = <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>::PositiveBox<!>

fun ReferenceBox.<!VIPER_TEXT!>bump<!>() { value = 2 }

fun <!VIPER_TEXT!>boundReferenceBesideOwnedLocal<!>(shared: ReferenceBox): Int {
    val owned: @Unique ReferenceBox = ownedReferenceBox()
    owned.value = 1
    val f = shared::bump
    f()
    verify(owned.value == 1)
    return owned.value
}

fun <!VIPER_TEXT!>firstSize<!>(items: @Immutable List<Int>): Int = 0

fun @Immutable List<Int>.<!VIPER_TEXT!>receiverSize<!>(): Int = 0

fun <!VERIFICATION_SKIPPED!>mutableToImmutableParameter<!>(items: MutableList<Int>) {
    val f: (List<Int>) -> Int = ::firstSize
    <!UNSUPPORTED_FEATURE!>f(items)<!>
}

fun <!VERIFICATION_SKIPPED!>mutableToImmutableReceiver<!>(items: MutableList<Int>) {
    val f: (List<Int>) -> Int = List<Int>::receiverSize
    <!UNSUPPORTED_FEATURE!>f(items)<!>
}

fun <!VERIFICATION_SKIPPED!>mutableToBoundImmutableReceiver<!>(items: MutableList<Int>) {
    val f: () -> Int = <!UNSUPPORTED_FEATURE!>items::receiverSize<!>
    f()
}

fun <!VERIFICATION_SKIPPED!>mutableToImmutableInScopeFunction<!>(items: MutableList<Int>) { <!UNSUPPORTED_FEATURE!>items.let(::firstSize)<!> }

fun <!VIPER_TEXT!>immutableThroughReferences<!>(items: @Immutable List<Int>) {
    val parameter: (List<Int>) -> Int = ::firstSize
    val bound: () -> Int = items::receiverSize
    parameter(items)
    bound()
    items.let(::firstSize)
}
