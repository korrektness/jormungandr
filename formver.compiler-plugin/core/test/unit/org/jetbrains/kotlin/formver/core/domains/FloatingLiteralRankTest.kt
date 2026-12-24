/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import net.jqwik.api.Example
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FloatingLiteralRankTest {
    private val doubles = listOf(0.0, Double.MIN_VALUE, 0.1, 1.0, 2.5, Double.MAX_VALUE, Double.POSITIVE_INFINITY)
        .flatMap { listOf(it, -it) }
    private val floats = listOf(0f, Float.MIN_VALUE, 0.1f, 1f, 2.5f, Float.MAX_VALUE, Float.POSITIVE_INFINITY)
        .flatMap { listOf(it, -it) }

    private fun rank(value: Number): Long = FloatingLiteralRank.of(value)!!.rank

    @Example
    fun `ranks compare as the primitive values do`() {
        for (a in doubles) for (b in doubles) {
            assertEquals(a < b, rank(a) < rank(b), "$a < $b")
            assertEquals(a == b, rank(a) == rank(b), "$a == $b")
        }
        for (a in floats) for (b in floats) {
            assertEquals(a < b, rank(a) < rank(b), "$a < $b")
            assertEquals(a == b, rank(a) == rank(b), "$a == $b")
        }
    }

    @Example
    fun `NaN has no rank`() {
        assertNull(FloatingLiteralRank.of(Double.NaN))
        assertNull(FloatingLiteralRank.of(Float.NaN))
    }
}
