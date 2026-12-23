package external.hashing

private var calls = 0

fun String?.hashCode(): Int = calls++
