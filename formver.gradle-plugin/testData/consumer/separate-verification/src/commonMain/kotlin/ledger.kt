import org.jetbrains.kotlin.formver.plugin.*

data class Ledger(val open: @Immutable Set<Int>, val closed: Int)

fun open(ledger: Ledger, id: Int): Ledger {
    preconditions { !ledger.open.contains(id) }
    postconditions<Ledger> { it.open.contains(id); it.open.size.toLong() == ledger.open.size.toLong() + 1L }
    return ledger.copy(open = ledger.open + id)
}

@Pure
fun countFrom(ids: IterationSequence<Int>): Int {
    preconditions { decreases(ids.size) }
    return if (ids.size == 0) 0 else countFrom(ids.take(ids.size - 1)) + 1
}

@Lemma
fun countIsSize(ids: IterationSequence<Int>) {
    preconditions { decreases(ids.size) }
    postconditions<Unit> { countFrom(ids) == ids.size }
    if (ids.size > 0) countIsSize(ids.take(ids.size - 1))
}

fun count(ledger: Ledger): Int {
    postconditions<Int> { it == countFrom(iterationSequence(ledger.open)) }
    proof { countIsSize(iterationSequence(ledger.open)) }
    return ledger.open.size
}
