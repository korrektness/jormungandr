/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.common.ConstructionEscapeFact
import org.jetbrains.kotlin.formver.facts.ConstructionPhases
import org.jetbrains.kotlin.formver.facts.isFixedConstructionDispatch
import org.jetbrains.kotlin.formver.facts.reachesBackingField
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.caches.FirCache
import org.jetbrains.kotlin.fir.caches.createCache
import org.jetbrains.kotlin.fir.caches.firCachesFactory
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.locality.plugin.borrowsDispatchReceiver
import org.jetbrains.kotlin.formver.locality.plugin.leavesDispatchReceiverUnused
import org.jetbrains.kotlin.formver.locality.plugin.receiverOwner

private typealias ConstructionEscape = ConstructionEscapeFact

/**
 * Finds how the construction of a class lets the object under construction escape, if it does. SPECIFICATIONS.md
 * states when construction lets `this` escape.
 */
internal class ConstructionEscapeResolver(session: FirSession) : FirExtensionSessionComponent(session) {
    companion object {
        fun getFactory(): Factory = Factory { session -> ConstructionEscapeResolver(session) }
    }

    private val cache: FirCache<FirRegularClassSymbol, ConstructionEscape?, Nothing?> =
        session.firCachesFactory.createCache { symbol -> symbol.findConstructionEscape() }

    fun resolve(symbol: FirRegularClassSymbol): ConstructionEscape? = cache.getValue(symbol, null)

    @OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
    private fun FirRegularClassSymbol.findConstructionEscape(): ConstructionEscape? {
        if (classKind != ClassKind.CLASS && classKind != ClassKind.ENUM_CLASS || origin != FirDeclarationOrigin.Source) return null

        for (superType in resolvedSuperTypes) {
            val superClass = superType.toRegularClassSymbol(session) ?: continue
            resolve(superClass)?.let { return it }
        }

        if (librarySuperclassMayUseThis(session)) return ConstructionEscape(this, ConstructionEscapeFact.Kind.Use, null, source)

        return ConstructionRecord(this, session).all.firstNotNullOfOrNull { escapeIn(it) }
    }

    private fun FirRegularClassSymbol.escapeIn(use: ConstructionUse): ConstructionEscape? {
        if (use.isGhost) return null
        fun escape(kind: ConstructionEscapeFact.Kind, source: KtSourceElement?, member: FirCallableSymbol<*>? = null) =
            ConstructionEscape(this, kind, member, source)
        fun valueEscape(value: ConstructionUse.Value): ConstructionEscape? = when {
            value.receiver == null -> escape(ConstructionEscapeFact.Kind.Use, source)
            value.thisClass != this -> null
            value.isCaptured -> escape(ConstructionEscapeFact.Kind.Capture, value.receiver.source)
            value.isLent -> null
            else -> escape(ConstructionEscapeFact.Kind.Use, value.receiver.source)
        }
        fun accessEscape(access: ConstructionUse.Access): ConstructionEscape? {
            val isMember = access.access is FirFunctionCall || access.access is FirPropertyAccessExpression
            if (access.thisClass != this) return null
            if (access.isCaptured || access.isCast || !isMember) return valueEscape(access.receiver)
            val callee = access.access.toResolvedCallableSymbol()
            val callsMember = callee !is FirPropertySymbol || !reachesBackingField(callee, session)
            val keepsThis = callee == null || !callee.borrowsDispatchReceiver(session) && !callee.leavesDispatchReceiverUnused(session)
            return if (callsMember && keepsThis) escape(ConstructionEscapeFact.Kind.MemberCall, access.access.source, callee) else null
        }
        val own = when (use) {
            is ConstructionUse.Value -> valueEscape(use)
            is ConstructionUse.Access -> accessEscape(use)
            is ConstructionUse.Store -> escapeIn(use.target)
            is ConstructionUse.Super -> null
        }
        return own ?: use.operands.firstNotNullOfOrNull { escapeIn(it) }
    }
}

private val FirSession.constructionEscapeResolver: ConstructionEscapeResolver
        by FirSession.sessionComponentAccessor()

/**
 * How the construction of the class [this] constructor belongs to lets the object escape, or null when the
 * constructor's result is unique.
 */
fun FirConstructorSymbol.resolveConstructionEscape(session: FirSession): ConstructionEscape? {
    val classSymbol = resolvedReturnType.toRegularClassSymbol(session) ?: return null
    return session.constructionEscapeResolver.resolve(classSymbol)
}

/**
 * Whether [this] receiver of a call to [callee] is `this` of a class under construction that the call may lend as
 * owned. Nobody else holds the object, since its construction does not let `this` escape. [callee] borrows `this`, so
 * it cannot keep the object, and nothing overrides it, so no override sees subclass fields that are not yet
 * initialized. Kotlin definite assignment places the call in phase two.
 */
context(context: CheckerContext)
internal fun FirExpression.isLendableConstructionReceiver(callee: FirCallableSymbol<*>, access: FirQualifiedAccessExpression): Boolean {
    val classSymbol = (this as? FirThisReceiverExpression)?.calleeReference?.symbol as? FirRegularClassSymbol ?: return false
    val owner = classSymbol.receiverOwner() ?: return false
    if (owner is FirFunction && owner !is FirConstructor) return false
    if (!callee.borrowsDispatchReceiver(context.session) || !classSymbol.isFixedConstructionDispatch(callee, context.session)) return false
    if (context.session.constructionEscapeResolver.resolve(classSymbol) != null) return false
    return ConstructionPhases(classSymbol).phaseTwoBefore(access) == true
}

/** Whether this receiver denotes the fully initialized, non-escaping construction object. */
context(context: CheckerContext)
internal fun FirThisReceiverExpression.isOwnedPhaseTwoConstructionReceiver(): Boolean {
    val cls = calleeReference.symbol as? FirRegularClassSymbol ?: return false
    val owner = cls.receiverOwner() ?: return false
    if (owner is FirFunction && owner !is FirConstructor) return false
    if (context.session.constructionEscapeResolver.resolve(cls) != null) return false
    val phases = ConstructionPhases(cls)
    return (phases.phaseTwoBefore(this)
        ?: context.containingElements.asReversed().firstNotNullOfOrNull(phases::phaseTwoBefore)) == true
}

/** Whether this field access runs on an exclusive receiver during construction. */
context(context: CheckerContext)
internal fun FirPropertyAccessExpression.isOwnedConstructionField(): Boolean {
    val receiver = dispatchReceiver as? FirThisReceiverExpression ?: return false
    val cls = receiver.calleeReference.symbol as? FirRegularClassSymbol ?: return false
    val owner = cls.receiverOwner() ?: return false
    if (owner is FirFunction && owner !is FirConstructor) return false
    val field = toResolvedCallableSymbol() as? FirPropertySymbol ?: return false
    return cls.reachesBackingField(field, context.session) && context.session.constructionEscapeResolver.resolve(cls) == null
}
