// OVERFLOW_CHECKS_ALL
// FULL_JDK
// WITH_STDLIB
// BUNDLED_SPECS



<!VIPER_TEXT!>class CustomList<!>(private val count: Int, value: Int) : AbstractList<Int>() {
    override val size: Int <!VIPER_TEXT!>get<!>() = if (count >= 0) count else 0
    override fun <!VIPER_TEXT!>get<!>(index: Int): Int = value
    private val value = value
}

fun <!VIPER_TEXT!>test<!>(n: Int) {
    val customList = CustomList(n, 0)
    if (!<!OPAQUE_CALL!>customList.isEmpty()<!>) {
        customList[<!INTEGER_OVERFLOW!>customList.size - 1<!>]
        customList[0]
    }
}
