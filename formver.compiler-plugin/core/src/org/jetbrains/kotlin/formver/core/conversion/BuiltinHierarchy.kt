/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.resolve.toClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.plugin.Borrowed
import org.jetbrains.kotlin.formver.plugin.Unique
import org.jetbrains.kotlin.formver.viper.SymbolicName

/** Records built-in subtyping without embedding library representation fields. */
internal fun ProgramConversionContext.registerBuiltinHierarchy(symbol: FirRegularClassSymbol, embedding: ClassTypeEmbedding) {
    if (typeResolver.lookupClassTypeEmbedding(embedding.name) != null) return
    typeResolver.register(embedding, isInterface = false)
    val visited: @Unique HierarchyVisits<SymbolicName> = HierarchyVisits()
    registerBuiltinEdges(symbol, embedding.name, visited)
}

private fun ProgramConversionContext.registerBuiltinEdges(
    current: FirRegularClassSymbol,
    name: SymbolicName,
    visited: @Unique @Borrowed HierarchyVisits<SymbolicName>,
) {
    if (!visited.mark(name)) return
    for (type in current.resolvedSuperTypes) {
        // Kotlin diagnoses unresolved supertypes; only resolvable class edges enter the hierarchy.
        val parent = type.toClassSymbol(session) as? FirRegularClassSymbol ?: continue
        val parentName = parent.classId.embedName()
        typeResolver.addSubtypeRelation(name, parentName)
        registerBuiltinEdges(parent, parentName, visited)
    }
}

/** The embedding of [modelSymbol], which [symbol] is bound to; its values also have [symbol]'s transitive Kotlin supertypes. */
internal fun ProgramConverter.embedModelClass(symbol: FirRegularClassSymbol, modelSymbol: FirRegularClassSymbol): ClassTypeEmbedding {
    val model = embedClass(modelSymbol)
    trust.recordBinding(symbol)
    if (symbol.classId in sequenceClassIds) typeResolver.markModelledSequence(model.name)
    if (typeResolver.markModelHierarchy(model.name)) registerModelRuntimeSupertypes(symbol, model)
    return model
}

private fun ProgramConversionContext.registerModelRuntimeSupertypes(symbol: FirRegularClassSymbol, model: ClassTypeEmbedding) {
    val visited: @Unique HierarchyVisits<FirRegularClassSymbol> = HierarchyVisits()
    visited.mark(symbol)
    registerModelRuntimeEdges(symbol, model, visited)
}

private fun ProgramConversionContext.registerModelRuntimeEdges(
    current: FirRegularClassSymbol,
    model: ClassTypeEmbedding,
    visited: @Unique @Borrowed HierarchyVisits<FirRegularClassSymbol>,
) {
    for (type in current.resolvedSuperTypes) {
        val parent = type.toClassSymbol(session) as? FirRegularClassSymbol ?: continue
        if (!visited.mark(parent)) continue
        val bound = session.externalSpecifications?.modelClass(parent) ?: parent
        typeResolver.addRuntimeSubtypeRelation(model.name, bound.classId.embedName())
        registerModelRuntimeEdges(parent, model, visited)
    }
}
