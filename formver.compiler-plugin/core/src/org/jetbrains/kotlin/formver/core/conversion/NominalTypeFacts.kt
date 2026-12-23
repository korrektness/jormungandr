/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.fir.types.isNothing
import org.jetbrains.kotlin.fir.types.canBeNull
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.getSealedClassInheritors
import org.jetbrains.kotlin.fir.declarations.utils.correspondingValueParameterFromPrimaryConstructor
import org.jetbrains.kotlin.fir.declarations.utils.isExpect
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isInner
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.name.StandardClassIds

@OptIn(SymbolInternals::class)
internal fun ProgramConversionContext.registerNominalTypeFacts(symbol: FirRegularClassSymbol) {
    if (symbol.isExpect || session.externalSpecifications?.isModel(symbol) == true) return
    val name = symbol.classId.embedName()
    if (!symbol.classKind.isInterface && symbol.classKind != ClassKind.ANNOTATION_CLASS) {
        fun superclass(child: FirRegularClassSymbol): FirRegularClassSymbol? = child.resolvedSuperTypes.asSequence()
            .mapNotNull { it.toRegularClassSymbol(session) }
            .firstOrNull { !it.classKind.isInterface && it.classId != StandardClassIds.Any }
        typeResolver.nominalClassChains[name] = generateSequence(symbol, ::superclass)
            .map { it.classId.embedName() }.toList().asReversed()
    }
    if (symbol.isInhabited(session, emptySet())) typeResolver.inhabitedNominalClasses += name
    if (symbol.isSealed) {
        val inheritors = symbol.fir.getSealedClassInheritors(session).map { id ->
            val child = session.symbolProvider.getClassLikeSymbolByClassId(id) as? FirRegularClassSymbol ?: return
            if (child.isExpect || session.externalSpecifications?.modelClass(child) != null) return
            id.embedName()
        }
        if (inheritors.isNotEmpty()) typeResolver.sealedInheritors[name] = inheritors
    }
}

/**
 * Whether an instance of [this] source class can exist as far as the encoding knows: its properties and those of its
 * supertypes have types with values, no law or `init` block restricts it, and a sealed class has a subclass with instances. [visiting]
 * holds the classes whose instances would have to contain this one.
 */
@OptIn(SymbolInternals::class)
private fun FirRegularClassSymbol.isInhabited(session: FirSession, visiting: Set<FirRegularClassSymbol>): Boolean {
    if (this in visiting || !isIndependentSourceClass()) return false
    if (visiting.isEmpty() && typeParameterSymbols.isNotEmpty()) return false
    if (!membersHaveValues(session, visiting + this)) return false
    return !isSealed || fir.getSealedClassInheritors(session).any { id ->
        (session.symbolProvider.getClassLikeSymbolByClassId(id) as? FirRegularClassSymbol)?.isInhabited(session, visiting + this) == true
    }
}

private fun FirRegularClassSymbol.isIndependentSourceClass(): Boolean =
    origin == FirDeclarationOrigin.Source && !isInner && !classId.isLocal && !isExpect

@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirRegularClassSymbol.membersHaveValues(session: FirSession, visiting: Set<FirRegularClassSymbol>): Boolean =
    fir.declarations.all { declaration ->
        when (declaration) {
            is FirProperty -> declaration.symbol.receiverParameterSymbol != null ||
                    declaration.symbol.resolvedReturnType.hasValues(session, visiting)
            is FirNamedFunction -> !declaration.symbol.isLaw(session)
            is FirAnonymousInitializer -> false
            else -> true
        }
    } && resolvedSuperTypes.mapNotNull { it.toRegularClassSymbol(session) }
        .all { it.origin != FirDeclarationOrigin.Source || it.membersHaveValues(session, visiting) }

private fun ConeKotlinType.hasValues(session: FirSession, visiting: Set<FirRegularClassSymbol>): Boolean {
    val type = fullyExpandedType(session).lowerBoundIfFlexible()
    if (type.canBeNull(session)) return true
    if (type.isNothing) return false
    val cls = type.toRegularClassSymbol(session) ?: return false
    return cls.origin != FirDeclarationOrigin.Source || cls.isInhabited(session, visiting)
}
