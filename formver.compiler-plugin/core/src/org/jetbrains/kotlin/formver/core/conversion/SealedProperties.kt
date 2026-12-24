/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.getSealedClassInheritors
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.EqCmp
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.Is
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.And
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Implies
import org.jetbrains.kotlin.formver.core.embeddings.expression.withType

/** The value [result] of an abstract property of [receiver] is that of the one of [implementations] in its class. */
internal fun ProgramConversionContext.sealedGetterFact(
    implementations: List<FirPropertySymbol>, receiver: ExpEmbedding, result: ExpEmbedding,
): ExpEmbedding? = implementations.map { implementation ->
    val type = embedType(implementation.dispatchReceiverType!!)
    val value = embedProperty(implementation).getter!!.getValue(receiver.withType(type), typeResolver, receiverOwned = false)
    Implies(Is(receiver, type), EqCmp(result, value))
}.reduceOrNull { left, right -> And(left, right) }

/**
 * The implementations of [this] abstract `val` of a sealed source class or interface, when each is a `val` that
 * [isGuaranteedDefault] and whose read sees no write of another thread; `null` for any other property. A read of such a property gives the same value each time and runs
 * no code of the program, whichever class the receiver has.
 */
internal fun FirPropertySymbol.storedSealedImplementations(session: FirSession): List<FirPropertySymbol>? {
    val hasPlainGetter = receiverParameterSymbol == null && contextParameterSymbols.isEmpty()
    if (!isVal || !isAbstract || !hasPlainGetter) return null
    if (resolvedReturnType.attributes.uniquenessAttribute != null) return null
    val owner = dispatchReceiverType?.toRegularClassSymbol(session) ?: return null
    return if (owner.origin == FirDeclarationOrigin.Source) storedImplementationsBelow(owner, session) else null
}

@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirPropertySymbol.storedImplementationsBelow(owner: FirRegularClassSymbol, session: FirSession): List<FirPropertySymbol>? {
    if (!owner.isSealed) return null
    return owner.fir.getSealedClassInheritors(session).flatMap { inheritor ->
        val cls = session.symbolProvider.getClassLikeSymbolByClassId(inheritor) as? FirRegularClassSymbol ?: return null
        val member = cls.declarationSymbols.filterIsInstance<FirPropertySymbol>()
            .singleOrNull { it.name == name && it.receiverParameterSymbol == null }
        when {
            member == null || member.isAbstract -> storedImplementationsBelow(cls, session) ?: return null
            member.isStoredVal(session) -> listOf(member)
            else -> return null
        }
    }
}

private fun FirPropertySymbol.isStoredVal(session: FirSession): Boolean =
    isVal && isGuaranteedDefault(session) && !synchronizesThreads(session) && resolvedReturnType.attributes.uniquenessAttribute == null
