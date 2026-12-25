// UNIQUE_CHECK_ONLY
// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

fun freezeThenUseImplicit(items: @Unique MutableList<Int>) {
    val frozen: @Immutable List<Int> = run { items }
    <!INVALID_MOVED_ACCESS!>items<!>.add(frozen.size)
}

fun freezeThenUseWithBranch(items: @Unique MutableList<Int>, fallback: @Immutable List<Int>, flag: Boolean) {
    val frozen: @Immutable List<Int> = if (flag) with(Unit) { items } else fallback
    <!INVALID_MOVED_ACCESS!>items<!>.add(frozen.size)
}
