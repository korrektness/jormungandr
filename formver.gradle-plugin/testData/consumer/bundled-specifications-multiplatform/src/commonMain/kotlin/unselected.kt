import org.jetbrains.kotlin.formver.plugin.verify

public fun falseClaim(n: Int): Int {
    verify(n > 0)
    return listOf(1).sumOf { it / n }
}
