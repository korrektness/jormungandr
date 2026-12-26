/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.locality.plugin.reachesBackingField
import org.jetbrains.kotlin.formver.uniqueness.plugin.ConstructionPart
import org.jetbrains.kotlin.formver.uniqueness.plugin.ConstructionRecord
import org.jetbrains.kotlin.formver.uniqueness.plugin.ConstructionUse
import org.jetbrains.kotlin.formver.uniqueness.plugin.withSupertypes

/**
 * What the constructor bodies, property initializers and `init` blocks of [this] class and its superclasses may do
 * to the object under construction. They assign the properties in [assigned], read or
 * assign those in [accessed], and when [usesThis], use `this` other than to read or assign a field, so that a member,
 * an accessor or a borrowing callee may read or write any field.
 */
class ConstructionWrites(
    val assigned: Set<FirPropertySymbol>,
    val accessed: Set<FirPropertySymbol>,
    val usesThis: Boolean,
) {
    /** Whether [property] may hold another value once construction ends. */
    fun mayChange(property: FirPropertySymbol): Boolean = property in assigned || (usesThis && property.isVar)

    /** Whether construction code may reach the value [property] holds, and so change what that value refers to. */
    fun mayReach(property: FirPropertySymbol): Boolean = property in accessed || usesThis
}

fun FirRegularClassSymbol.constructionWrites(session: FirSession): ConstructionWrites {
    fun ConstructionUse.Access.accessedField(): FirPropertySymbol? =
        property?.takeIf { !isCast && reachesBackingField(it, session) }?.unwrapSubstitutionOverrides()

    val uses = withSupertypes(session).flatMap { it.usesOfConstructed(session) }
    return ConstructionWrites(
        assigned = uses.filterIsInstance<ConstructionUse.Store>().mapNotNullTo(mutableSetOf()) { it.target.accessedField() },
        accessed = uses.filterIsInstance<ConstructionUse.Access>().mapNotNullTo(mutableSetOf()) { it.accessedField() },
        usesThis = uses.any {
            when (it) {
                is ConstructionUse.Store -> false
                is ConstructionUse.Access -> it.accessedField() == null
                is ConstructionUse.Value, is ConstructionUse.Super -> true
            }
        },
    )
}

/** The uses in the construction code of this class, apart from those of the `this` of an outer class. */
private fun FirClassSymbol<*>.usesOfConstructed(session: FirSession): List<ConstructionUse> {
    val record = ConstructionRecord(this, session)
    return listOf(ConstructionPart.SPECIFICATION, ConstructionPart.UNCONVERTED_PROPERTY, ConstructionPart.INITIALIZATION)
        .flatMap { record[it] }
        .flatMap { it.flatten() }
        .filter {
            when (it) {
                is ConstructionUse.Store -> it.target.thisClass == this
                is ConstructionUse.Access -> it.thisClass == this
                is ConstructionUse.Value -> it.thisClass == this
                is ConstructionUse.Super -> true
            }
        }
}
