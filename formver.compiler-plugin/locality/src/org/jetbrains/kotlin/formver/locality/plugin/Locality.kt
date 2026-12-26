/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.formver.type.plugin.TypeFactIntersector
import org.jetbrains.kotlin.formver.type.plugin.TypeFactJudgment
import org.jetbrains.kotlin.formver.type.plugin.TypeFactUnifier
import org.jetbrains.kotlin.fir.types.ConeKotlinType

typealias Locality = org.jetbrains.kotlin.formver.common.Locality

fun Locality.accepts(other: Locality): Boolean =
    this <= other

internal object LocalityJudgment : TypeFactJudgment<Locality> {
    override fun satisfies(requiredTypeFact: Locality, actualTypeFact: Locality): Boolean =
        requiredTypeFact.accepts(actualTypeFact)
}

fun Locality.join(other: Locality): Locality =
    minOf(this, other)

val ConeKotlinType.locality: Locality
    get() = if (attributes.locality != null) {
        Locality.Local
    } else {
        Locality.Global
    }

internal object LocalityUnifier : TypeFactUnifier<Locality> {
    override fun join(left: Locality, right: Locality): Locality {
        return left.join(right)
    }
}

fun Locality.meet(other: Locality): Locality =
    maxOf(this, other)

internal object LocalityIntersector : TypeFactIntersector<Locality> {
    override fun meet(left: Locality, right: Locality): Locality {
        return left.meet(right)
    }
}
