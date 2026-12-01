package choices

sealed interface LibraryChoice {
    data object Match : LibraryChoice
    data object Miss : NeverEqual(), LibraryChoice
}

open class NeverEqual {
    final override fun equals(other: Any?) = false
    final override fun hashCode() = 0
}
