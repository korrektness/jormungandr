/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.uniqueness.plugin.constructsAlwaysShared
import org.jetbrains.kotlin.formver.uniqueness.plugin.isAlwaysShared
import org.jetbrains.kotlin.formver.uniqueness.plugin.isOwnerToken

/**
 * Whether a call of [this] constructor keeps the shared state of a program with owner marks: it creates a token or an object
 * that is always shared, and construction only computes values and stores them in the new object. It does not hold when
 * construction of the class may construct the class again.
 */
internal fun FirConstructorSymbol.constructsQuietly(session: FirSession): Boolean = constructsQuietly(session, emptySet())

private fun FirConstructorSymbol.constructsQuietly(session: FirSession, inProgress: Set<FirRegularClassSymbol>): Boolean {
    val owner = resolvedReturnType.toRegularClassSymbol(session) ?: return false
    if (owner in inProgress) return false
    return (owner.isOwnerToken(session) || owner.isAlwaysShared(session)) && owner.runsQuietly(session, inProgress + owner)
}

/** A construction of a class in [inProgress] counts as code that may run other code of the program. */
private fun FirRegularClassSymbol.runsQuietly(session: FirSession, inProgress: Set<FirRegularClassSymbol>): Boolean =
    origin == FirDeclarationOrigin.Source && !superclassUsesThis(session) &&
        hasPlainConstruction(ConstructionRules(session, createsArrays = false, raisesNothing = false) { constructor, delegated ->
            if (delegated) constructor.isLibraryDeclaration()
            else !constructor.constructsAlwaysShared(session) && constructor.constructsQuietly(session, inProgress)
        })
