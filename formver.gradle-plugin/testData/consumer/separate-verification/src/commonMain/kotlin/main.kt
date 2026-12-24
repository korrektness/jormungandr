import org.jetbrains.kotlin.formver.plugin.verify

fun main() {
    val ledger = open(open(Ledger(setOf(), 0), 3), 5)
    println("open: ${count(ledger)}")
}

fun falseClaimInAnUnselectedFile(n: Int) = verify(n > 0)
