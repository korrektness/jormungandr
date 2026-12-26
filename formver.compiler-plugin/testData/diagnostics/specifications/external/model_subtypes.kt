// FULL_JDK
// WITH_STDLIB
// BUNDLED_SPECS

import org.jetbrains.kotlin.formver.plugin.*

interface Bag : MutableList<Int>

fun <!VIPER_TEXT!>grow<!>(bag: @Unique @Borrowed Bag) {
    bag.add(1)
    verify(bag.size > 0)
}

abstract <!VIPER_TEXT!>class Pile<!> : AbstractMutableList<Int>()

fun <!VIPER_TEXT!>growPile<!>(pile: @Unique @Borrowed Pile) {
    pile.add(1)
    verify(pile.size > 0)
}

interface Readings : List<Int>

fun <!VIPER_TEXT!>firstReading<!>(readings: @Unique @Borrowed Readings): Int? =
    if (readings.isEmpty()) null else readings[0]

interface Tags : MutableSet<String>

fun <!VIPER_TEXT!>tag<!>(tags: @Unique @Borrowed Tags) {
    tags.add("a")
    verify("a" in tags)
}

interface Index : MutableMap<String, Int>

fun <!VIPER_TEXT!>record<!>(index: @Unique @Borrowed Index) {
    index["a"] = 1
    verify(index.containsKey("a"))
}
