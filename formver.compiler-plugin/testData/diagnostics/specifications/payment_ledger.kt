// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Digest<!>(private val bytes: ByteArray) {
    override fun <!VIPER_TEXT!>equals<!>(other: Any?): Boolean = this === other || other is Digest && <!OPAQUE_CALL!>bytes.contentEquals(other.bytes)<!>
    override fun <!VIPER_TEXT!>hashCode<!>(): Int = <!OPAQUE_CALL!>bytes.contentHashCode()<!>
}

data <!VIPER_TEXT!>class Payment<!>(val id: Long, val amount: Long, val digest: Digest)

sealed <!VIPER_TEXT!>class Pending<!> { abstract val payment: Payment }
data <!VIPER_TEXT!>class Incoming<!>(override val payment: Payment) : Pending()
data <!VIPER_TEXT!>class Outgoing<!>(override val payment: Payment) : Pending()

data <!VIPER_TEXT!>class Ledger<!>(val pending: @Immutable Set<Pending>, val local: Long, val remote: Long)

/** The sum of the amounts of [entries], or -1 when one is negative or the sum is not a Long. */
@Pure fun <!VIPER_TEXT!>total<!>(entries: IterationSequence<Pending>): Long {
    preconditions { decreases(entries.size) }
    postconditions<Long> { it >= -1L }
    return if (entries.size == 0) 0L else {
        val rest = total(entries.take(entries.size - 1))
        val amount = entries[entries.size - 1].payment.amount
        if (rest < 0L || amount < 0L || rest > Long.MAX_VALUE - amount) -1L else rest + amount
    }
}

/** All the money of [ledger]: both balances and the pending payments, or -1 when that is not a valid amount. */
@Pure fun <!VIPER_TEXT!>capacity<!>(ledger: Ledger): Long {
    postconditions<Long> { it >= -1L }
    val pending = total(iterationSequence(ledger.pending))
    return if (pending < 0L || ledger.local < 0L || ledger.remote < 0L || ledger.local > Long.MAX_VALUE - ledger.remote ||
        pending > Long.MAX_VALUE - ledger.remote - ledger.local) -1L
    else ledger.local + ledger.remote + pending
}

/** Whether [after] is [before] without the element at [k], which is [entry]. */
@Pure fun <!VIPER_TEXT!>isWithoutAt<!>(before: IterationSequence<Pending>, after: IterationSequence<Pending>, entry: Pending, k: Int): Boolean =
    k >= 0 && k < before.size && before[k] === entry && after == before.take(k) + before.drop(k + 1)

@Lemma fun <!VIPER_TEXT!>removalAtSubtracts<!>(before: IterationSequence<Pending>, after: IterationSequence<Pending>, entry: Pending, k: Int) {
    preconditions { isWithoutAt(before, after, entry, k); total(before) >= 0L; decreases(before.size) }
    postconditions<Unit> { entry.payment.amount >= 0L; total(after) >= 0L; total(after) == total(before) - entry.payment.amount }
    val last = before.size - 1
    if (k == last) {
        verify(after == before.take(last))
    } else {
        verify(after[last - 1] === before[last])
        verify(after.take(last - 1) == before.take(last).take(k) + before.take(last).drop(k + 1))
        removalAtSubtracts(before.take(last), after.take(last - 1), entry, k)
    }
}

/** Removing one of the first [n] elements subtracts its amount from the total. */
@Lemma fun <!VIPER_TEXT!>removalSubtracts<!>(before: IterationSequence<Pending>, after: IterationSequence<Pending>, entry: Pending, n: Int) {
    preconditions { exists<Int> { k -> k < n && isWithoutAt(before, after, entry, k) }; decreases(n) }
    postconditions<Unit> {
        (total(before) >= 0L) implies (entry.payment.amount >= 0L && total(after) >= 0L && total(after) == total(before) - entry.payment.amount)
    }
    if (total(before) < 0L) return
    if (isWithoutAt(before, after, entry, n - 1)) removalAtSubtracts(before, after, entry, n - 1)
    else removalSubtracts(before, after, entry, n - 1)
}

/** Whether no two of [entries] of the same kind have the same id. */
@Pure fun <!VIPER_TEXT!>idsDiffer<!>(entries: IterationSequence<Pending>): Boolean = forAll<Int> { i -> forAll<Int> { j ->
    (i >= 0 && i < j && j < entries.size && (entries[i] is Outgoing) == (entries[j] is Outgoing)) implies
        (entries[i].payment.id != entries[j].payment.id)
} }

@Pure fun <!VIPER_TEXT!>isOutgoing<!>(entry: Pending, id: Long): Boolean = entry is Outgoing && entry.payment.id == id

fun <!VIPER_TEXT!>findOutgoing<!>(ledger: Ledger, id: Long): Outgoing? {
    postconditions<Outgoing?> { r ->
        (r != null) implies exists<Int> { k ->
            k >= 0 && k < ledger.pending.size && iterationSequence(ledger.pending)[k] === r &&
                forAll<Int> { j -> (j >= 0 && j < k) implies !isOutgoing(iterationSequence(ledger.pending)[j], id) }
        }
        (r != null) implies (r!!.payment.id == id)
    }
    return ledger.pending.find { it is Outgoing && it.payment.id == id } as Outgoing?
}

fun <!VIPER_TEXT!>settle<!>(ledger: Ledger, id: Long): Ledger? {
    preconditions { idsDiffer(iterationSequence(ledger.pending)) }
    postconditions<Ledger?> { (it != null && capacity(ledger) >= 0L) implies (capacity(it!!) == capacity(ledger)) }
    val entry = findOutgoing(ledger, id) ?: return null
    val remaining: @Immutable Set<Pending> = ledger.pending - entry
    removalSubtracts(iterationSequence(ledger.pending), iterationSequence(remaining), entry, ledger.pending.size)
    return Ledger(remaining, ledger.local, ledger.remote + entry.payment.amount)
}

fun <!VIPER_TEXT!>settleAmongEqual<!>(ledger: Ledger, id: Long): Ledger? {
    postconditions<Ledger?> { (it != null && capacity(ledger) >= 0L) implies (capacity(it!!) == capacity(ledger)) }
    val entry = findOutgoing(ledger, id) ?: return null
    val remaining: @Immutable Set<Pending> = ledger.pending - entry
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>removalSubtracts(iterationSequence(ledger.pending), iterationSequence(remaining), entry, ledger.pending.size)<!>
    return Ledger(remaining, ledger.local, ledger.remote + entry.payment.amount)
}

fun <!VIPER_TEXT!>settleTwice<!>(ledger: Ledger, id: Long): Ledger? {
    postconditions<Ledger?> { (it != null && capacity(ledger) >= 0L) implies (capacity(it!!) == capacity(ledger)) }
    val entry = findOutgoing(ledger, id) ?: return null
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return Ledger(ledger.pending, ledger.local, ledger.remote + entry.payment.amount)<!>
}

fun <!VIPER_TEXT!>offerDuplicate<!>(ledger: Ledger, entry: Outgoing): Ledger {
    preconditions { entry.payment.amount >= 0L && ledger.local >= entry.payment.amount }
    postconditions<Ledger> { (capacity(ledger) >= 0L) implies (capacity(it) == capacity(ledger)) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return Ledger(ledger.pending + entry, ledger.local - entry.payment.amount, ledger.remote)<!>
}

fun <!VIPER_TEXT!>offer<!>(ledger: Ledger, entry: Outgoing): Ledger {
    preconditions {
        idsDiffer(iterationSequence(ledger.pending))
        entry.payment.amount >= 0L && ledger.local >= entry.payment.amount
        forAll<Int> { i -> (i >= 0 && i < ledger.pending.size) implies !isOutgoing(iterationSequence(ledger.pending)[i], entry.payment.id) }
    }
    postconditions<Ledger> { (capacity(ledger) >= 0L) implies (capacity(it) == capacity(ledger)) }
    return Ledger(ledger.pending + entry, ledger.local - entry.payment.amount, ledger.remote)
}

fun <!VIPER_TEXT!>offerAmongEqual<!>(ledger: Ledger, entry: Outgoing): Ledger {
    preconditions {
        entry.payment.amount >= 0L && ledger.local >= entry.payment.amount
        forAll<Int> { i -> (i >= 0 && i < ledger.pending.size) implies !isOutgoing(iterationSequence(ledger.pending)[i], entry.payment.id) }
    }
    postconditions<Ledger> { (capacity(ledger) >= 0L) implies (capacity(it) == capacity(ledger)) }
    <!VERIFICATION_CONDITION_NOT_ESTABLISHED!>return Ledger(ledger.pending + entry, ledger.local - entry.payment.amount, ledger.remote)<!>
}
