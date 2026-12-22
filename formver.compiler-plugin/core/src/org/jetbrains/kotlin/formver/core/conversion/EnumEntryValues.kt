/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.utils.correspondingValueParameterFromPrimaryConstructor
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.expressions.FirAnonymousObjectExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.references.toResolvedPropertySymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.isAny
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.expression.EqCmp
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.toConjunction
import org.jetbrains.kotlin.formver.core.embeddings.expression.toDisjunction
import org.jetbrains.kotlin.types.ConstantValueKind

/**
 * The fact that [receiver] is an entry of the source enum [cls] and [result] is the constant that entry passes to the
 * primary constructor parameter declaring [property]. `null` unless [property] is a final `val` declared by a primary
 * constructor parameter and every entry passes that parameter a constant through the primary constructor.
 */
@OptIn(DirectDeclarationsAccess::class)
internal fun ProgramConversionContext.enumEntryValueFact(
    property: FirPropertySymbol, cls: FirRegularClassSymbol, receiver: ExpEmbedding, result: ExpEmbedding,
): ExpEmbedding? {
    val sourceEnum = cls.classKind == ClassKind.ENUM_CLASS && cls.origin == FirDeclarationOrigin.Source
    if (!sourceEnum || !property.isVal || !property.isFinal) return null
    val parameter = property.correspondingValueParameterFromPrimaryConstructor ?: return null
    val primary = cls.declarationSymbols.filterIsInstance<FirConstructorSymbol>().singleOrNull { it.isPrimary } ?: return null
    val entries = cls.declarationSymbols.filterIsInstance<FirEnumEntrySymbol>().ifEmpty { return null }
    return entries.map { entry ->
        val value = entry.primaryConstructorArgument(primary, parameter)
            ?.takeIf { it.resolvedType == property.resolvedReturnType }?.constantEmbedding() ?: return null
        listOf(EqCmp(receiver, embedEnumEntry(entry)), EqCmp(result, value)).toConjunction()
    }.toDisjunction()
}

/** The argument this entry passes to [parameter], when the entry's initializer calls [primary] directly. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirEnumEntrySymbol.primaryConstructorArgument(
    primary: FirConstructorSymbol, parameter: FirValueParameterSymbol,
): FirExpression? {
    val entryObject = (fir.initializer as? FirAnonymousObjectExpression)?.anonymousObject ?: return null
    val call = entryObject.declarations.filterIsInstance<FirConstructor>().singleOrNull()?.delegatedConstructor ?: return null
    if (call.calleeReference.toResolvedConstructorSymbol() != primary) return null
    return call.resolvedArgumentMapping?.entries?.singleOrNull { it.value.symbol == parameter }?.key?.unwrapArgument()
}

@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
internal fun ProgramConversionContext.singletonValueFact(
    property: FirPropertySymbol, owner: FirRegularClassSymbol, result: ExpEmbedding,
): ExpEmbedding? {
    if (owner.origin != FirDeclarationOrigin.Source || owner.classKind != ClassKind.OBJECT) return null
    if (!owner.hasTrivialSuperclassInitialization()) return null
    if (owner.resolvedStatus.isCompanion) {
        val outer = owner.classId.outerClassId?.let(session.symbolProvider::getClassLikeSymbolByClassId) as? FirRegularClassSymbol
        if (outer == null || !outer.hasTrivialSuperclassInitialization()) return null
    }
    if (owner.fir.declarations.any { declaration ->
            when (declaration) {
                is FirAnonymousInitializer -> true
                is FirProperty -> declaration.delegate != null || declaration.initializer?.let { it.constantEmbedding() == null } == true
                else -> false
            }
        }) return null
    val value = property.resolvedInitializer?.takeIf { it.resolvedType == property.resolvedReturnType }?.constantEmbedding()
        ?: return null
    return EqCmp(result, value)
}

private fun FirRegularClassSymbol.hasTrivialSuperclassInitialization(): Boolean = resolvedSuperTypes.all { it.isAny }

/** The value of a literal, or of a read of a `const val` whose initializer is one, as an embedding. */
private fun FirExpression.constantEmbedding(): ExpEmbedding? = when (this) {
    is FirLiteralExpression -> takeIf { kind != ConstantValueKind.Float && kind != ConstantValueKind.Double }?.embedding()
    is FirPropertyAccessExpression ->
        calleeReference.toResolvedPropertySymbol()?.takeIf { it.resolvedStatus.isConst }?.resolvedInitializer?.constantEmbedding()
    else -> null
}
