/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.types.isArrayType
import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

private fun names(vararg names: String): Set<Name> = names.map(Name::identifier).toSet()

/** The list and iterator types of the library. */
internal val sequenceClassIds: Set<ClassId> = setOf(
    StandardClassIds.List, StandardClassIds.MutableList, StandardClassIds.Iterator, StandardClassIds.MutableIterator,
    StandardClassIds.ListIterator, StandardClassIds.MutableListIterator,
)

private val ITERATOR = Name.identifier("iterator")

private val iteratorFactories = names("iterator", "listIterator")

/** The members of `ArrayList` that call no method of an element or an argument. */
private val quietListMembers = iteratorFactories + names("add", "clear", "get", "isEmpty", "removeAt", "set", "size")

/** The members of the iterators of arrays and of `ArrayList` that call no method of an element or an argument. */
private val quietIteratorMembers =
    names("add", "hasNext", "hasPrevious", "next", "nextIndex", "previous", "previousIndex", "remove", "set")

/**
 * Whether [this] access runs only library code whatever the program declares, so that it keeps the shared state unless it
 * throws. It is a call of `mutableListOf` or `arrayListOf`, the call of `iterator()` on an array, or an access of one of
 * [quietListMembers] on a list that [isGrowableList] or of one of [quietIteratorMembers] on an iterator that [isLibraryIterator].
 * A callee with a user's external model does what that model says.
 */
internal fun FirQualifiedAccessExpression.runsOnlyLibraryCode(session: FirSession): Boolean {
    val callee = toResolvedCallableSymbol()?.takeIf { it.isLibraryDeclaration() && !it.hasUserModel(session) } ?: return false
    if (this is FirFunctionCall && callee !is FirConstructorSymbol && isGrowableListAllocation(session)) return true
    val receiver = dispatchReceiver?.takeIf { extensionReceiver == null } ?: return false
    return callee.name == ITERATOR && receiver.isArray() ||
            callee.name in quietListMembers && receiver.isGrowableList(session) ||
            callee.name in quietIteratorMembers && receiver.isLibraryIterator(session)
}

/** Whether the value of [this] is known to be an iterator that an array or a list that [isGrowableList] gave. */
private fun FirExpression.isLibraryIterator(session: FirSession): Boolean {
    val creation = knownCreation() ?: return false
    val source = creation.dispatchReceiver?.takeIf { creation.extensionReceiver == null } ?: return false
    val callee = creation.toResolvedCallableSymbol()?.takeIf { it.isLibraryDeclaration() && !it.hasUserModel(session) } ?: return false
    return callee.name == ITERATOR && source.isArray() || callee.name in iteratorFactories && source.isGrowableList(session)
}

private fun FirExpression.isArray(): Boolean = resolvedType.lowerBoundIfFlexible().isArrayType
