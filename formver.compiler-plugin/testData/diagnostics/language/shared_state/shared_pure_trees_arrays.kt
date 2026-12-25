// DIAGNOSTIC_KINDS
// BUNDLED_SPECS
import org.jetbrains.kotlin.formver.plugin.*

<!VIPER_TEXT!>class Key<!>

<!VIPER_TEXT!>class Trie<!>(var bits: Int, var buffer: @Unique Array<Any?>) {
    init { require(bits >= 0 && (bits == 0 || buffer.size > 0 && buffer[0] != null)) }
    @Law @Pure fun first(): Boolean = bits >= 0 && (bits == 0 || buffer.size > 0 && buffer[0] != null)

    @Pure fun <!VIPER_TEXT!>wellFormed<!>(shift: Int): Boolean {
        preconditions { 0 <= shift && shift <= 35; decreases(35 - shift) }
        return if (shift > 30) buffer.size == 1
        else forAll<Int> {
            (0 <= it && it < buffer.size && buffer[it] is Trie) implies (buffer[it] as Trie).wellFormed(shift + 5)
        }
    }

    @Pure fun <!VIPER_TEXT!>contains<!>(x: Key, shift: Int): Boolean {
        preconditions { 0 <= shift && shift <= 35; decreases(35 - shift) }
        if (shift > 30 || buffer.size == 0) return false
        val i = shift / 5
        if (i >= buffer.size) return false
        val cell = buffer[i]
        return if (cell is Trie) cell.contains(x, shift + 5) else cell === x
    }

    <!VIPER_VERIFICATION_ERROR, VIPER_VERIFICATION_ERROR!>@Pure fun <!VIPER_TEXT!>unbounded<!>(i: Int): Boolean = buffer[i] == null<!>

    @Pure fun <!VIPER_TEXT!>uncast<!>(): Int {
        preconditions { buffer.size > 0 }
        return (<!CAST_NOT_ESTABLISHED!>buffer[0] as Trie<!>).bits
    }
}

<!VIPER_TEXT!>class Bytes<!>(val data: @Unique ByteArray) {
    init { require(data.size == 1 && data[0] == 0.toByte()) }
    @Law @Pure fun zeroed(): Boolean = data.size == 1 && data[0] == 0.toByte()
}

<!VIPER_TEXT!>class Holder<!>(var bytes: Bytes)

@Pure fun <!VIPER_TEXT!>byteOf<!>(h: Holder): Byte {
    preconditions { h.bytes.data.size == 1 }
    return h.bytes.data[0]
}

fun <!VIPER_TEXT!>readsBytes<!>(h: Holder, b: Bytes) {
    preconditions { h.bytes === b }
    verify(byteOf(h) == 0.toByte())
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>byteOf(h) == 1.toByte()<!>)
}

fun <!VIPER_TEXT!>child<!>(t: Trie, i: Int) {
    preconditions { t.wellFormed(0) }
    if (0 <= i && i < t.buffer.size) {
        val cell = t.buffer[i]
        if (cell is Trie) {
            verify(cell.wellFormed(5))
            verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>cell.wellFormed(0)<!>)
        }
    }
    refute(false)
}

fun <!VIPER_TEXT!>finds<!>(t: Trie, x: Key) {
    preconditions { t.buffer.size == 1 && t.buffer[0] === x }
    verify(t.contains(x, 0))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>!t.contains(x, 0)<!>)
}

fun <!VIPER_TEXT!>writesCell<!>(t: Trie, x: Key) {
    preconditions { t.buffer.size == 1 }
    t.buffer[0] = x
    verify(t.contains(x, 0) && t.wellFormed(0))
}

fun <!VIPER_TEXT!>writesOther<!>(t: Trie, u: Trie, x: Key) {
    preconditions { t.buffer.size == 1 && u.buffer.size == 1 && t.contains(x, 0) }
    u.buffer[0] = u
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>t.contains(x, 0)<!>)
}

@Pure fun <!VIPER_TEXT!>below<!>(m: Int, k: Int): Boolean {
    val last = if (m < 100) m + 1 else 100
    return forAll<Int> { (0 <= it && it < last) implies (it <= k) }
}

fun <!VIPER_TEXT!>quantifiesLocal<!>() {
    verify(below(3, 3))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>below(3, 2)<!>)
}

@Pure fun <!VIPER_TEXT!>firstBits<!>(t: Trie): Int {
    preconditions { t.buffer.size == 2 && t.buffer[0] is Trie }
    var i = 0
    val cell = t.buffer[i]
    i = 1
    return (cell as Trie).bits + i
}

fun <!VIPER_TEXT!>readsFirstBits<!>(t: Trie, u: Trie, v: Trie) {
    preconditions { t.buffer.size == 2 && t.buffer[0] === u && t.buffer[1] === v && u.bits == 3 && v.bits == 4 }
    verify(firstBits(t) == 4)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>firstBits(t) == 5<!>)
}

@OwnerToken <!VIPER_TEXT!>class Owner<!>

<!VIPER_TEXT!>class Marked<!>(var n: Int, var kids: @Unique Array<Any?>, @OwnerMark val ownedBy: Owner?) {
    @Pure fun <!VIPER_TEXT!>bounded<!>(k: Int, depth: Int): Boolean {
        preconditions { 0 <= depth; decreases(depth) }
        return n <= k && (depth == 0 || forAll<Int> {
            (0 <= it && it < kids.size && kids[it] is Marked) implies (kids[it] as Marked).bounded(k, depth - 1)
        })
    }
}

fun <!VIPER_TEXT!>writesMarked<!>(c: Marked, d: Marked, owner: Owner) {
    preconditions { live(owner) && d.ownedBy === owner; c.kids.size == 1 && c.kids[0] === d; c.bounded(3, 1) }
    verify(d.bounded(3, 0))
    d.n = 4
    verify(!d.bounded(3, 0))
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>c.bounded(3, 1)<!>)
}

<!VIPER_TEXT!>class Leaf<!>(var n: Int)

<!VIPER_TEXT!>class Branch<!>(val leaf: Leaf)

<!VIPER_TEXT!>class Root<!>(val branch: Branch, var leaves: @Unique Array<Leaf>) {
    init { require(leaves.size == 0 || <!SENSELESS_COMPARISON!>leaves[0] != null<!>) }
    @Law @Pure fun hasLeaf(): Boolean = leaves.size == 0 || <!SENSELESS_COMPARISON!>leaves[0] != null<!>

    <!VIPER_VERIFICATION_ERROR, VIPER_VERIFICATION_ERROR!>@Pure fun <!VIPER_TEXT!>leafAt<!>(i: Int): Int = leaves[i].n<!>

    @Pure fun <!VIPER_TEXT!>leafIn<!>(i: Int): Int {
        preconditions { 0 <= i && i < leaves.size }
        return leaves[i].n
    }
}

@Pure fun <!VIPER_TEXT!>branchValue<!>(r: Root): Int = r.branch.leaf.n

fun <!VIPER_TEXT!>readsBranch<!>(r: Root) {
    r.branch.leaf.n = 3
    verify(branchValue(r) == 3)
    verify(<!VERIFICATION_CONDITION_NOT_ESTABLISHED!>branchValue(r) == 4<!>)
}
