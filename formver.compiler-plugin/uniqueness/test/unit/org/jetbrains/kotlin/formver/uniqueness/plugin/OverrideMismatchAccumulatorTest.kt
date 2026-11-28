package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.types.impl.FirImplicitIntTypeRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class OverrideMismatchAccumulatorTest {
    @Test
    fun retainsFirstSeenRefsAcrossCapacity() {
        val first = FirImplicitIntTypeRef(null)
        val fillsPrefix = FirImplicitIntTypeRef(null)
        val firstOverflow = FirImplicitIntTypeRef(null)
        val secondOverflow = FirImplicitIntTypeRef(null)
        val backing = linkedSetOf<FirTypeRef>()
        val prefix = object : MutableSet<FirTypeRef> by backing {
            override val size: Int
                get() = if (backing.size == 2) Int.MAX_VALUE else backing.size

            override fun add(element: FirTypeRef): Boolean {
                check(size < Int.MAX_VALUE)
                return backing.add(element)
            }
        }

        val encounters = listOf(null, first, first, fillsPrefix, firstOverflow, first, secondOverflow, firstOverflow, fillsPrefix)
        var overflow: MismatchNode? = null
        for (ref in encounters) overflow = retainMismatch(prefix, overflow, ref)

        val ordered = backing.toList() + generateSequence(overflow?.inEncounterOrder()) { it.next }.map { it.ref }.toList()
        assertEquals(2, backing.size)
        val expected = listOf(first, fillsPrefix, firstOverflow, secondOverflow)
        assertEquals(expected.size, ordered.size)
        expected.indices.forEach { assertSame(expected[it], ordered[it]) }
    }
}
