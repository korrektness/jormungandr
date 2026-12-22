// FULL_JDK
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Item<!>
<!VIPER_TEXT!>class Part<!>(val item: Item)
<!VIPER_TEXT!>class Measure<!>(val parts: List<Part>)
<!VIPER_TEXT!>class Variant<!>(val measures: List<Item>, val saved: List<Item>)

<!VIPER_TEXT!>class Counter<!>(var count: Int)

fun <!VIPER_TEXT!>find<!>(flag: Boolean): Measure? = null

fun <!VIPER_TEXT!>fresh<!>(): Item = Item()

fun <!VIPER_TEXT!>letOnFreshList<!>(flag: Boolean): Variant? =
    <!UNCHECKED_LIBRARY_CALL!>find(flag)?.parts?.map { it.item }<!>?.let { measures -> Variant(measures, <!UNCHECKED_LIBRARY_CALL!>measures.map { fresh() }<!>) }

fun <!VIPER_TEXT!>items<!>(counter: @Unique @Borrowed Counter): List<Item>? {
    preconditions { 0 <= counter.count && counter.count < 10 }
    postconditions<List<Item>?> { counter.count == old(counter.count) + 1 }
    counter.count = counter.count + 1
    return null
}

fun <!VIPER_TEXT!>receiverRunsOnce<!>() {
    val counter: @Unique Counter = Counter(0)
    val result = <!UNCHECKED_LIBRARY_CALL!>items(counter)?.map { it }<!>?.let { it }
    val count = counter.count
    verify(count == 1)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>count == 2<!>)
}

fun <!VIPER_TEXT!>five<!>(): Int {
    postconditions<Int> { it == 5 }
    return 5
}

fun <!VIPER_TEXT!>nonNullReceiver<!>(): Int? = five()<!UNNECESSARY_SAFE_CALL!>?.<!>let { verify(it == 5); it }

fun <!VIPER_TEXT!>clearedAfterAppend<!>() {
    val builder: @Unique StringBuilder = StringBuilder()
    builder.append('a')?.clear()
    val length = builder.length
    verify(length == 0)
}

<!NOTHING_TO_INLINE!>inline<!> fun (@Unique @Borrowed StringBuilder).<!VIPER_TEXT!>measured<!>(): Int = length

fun <!VIPER_TEXT!>appendRunsOnce<!>() {
    val builder: @Unique StringBuilder = StringBuilder()
    val measured = builder.append('a')?.measured()
    verify(measured == 1)
}
