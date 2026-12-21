/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.fir.declarations.getSealedClassInheritors
import org.jetbrains.kotlin.fir.declarations.utils.isExpect
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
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
    if (symbol.isSealed) {
        val inheritors = symbol.fir.getSealedClassInheritors(session).map { id ->
            val child = session.symbolProvider.getClassLikeSymbolByClassId(id) as? FirRegularClassSymbol ?: return
            if (child.isExpect || session.externalSpecifications?.modelClass(child) != null) return
            id.embedName()
        }
        if (inheritors.isNotEmpty()) typeResolver.sealedInheritors[name] = inheritors
    }
}
