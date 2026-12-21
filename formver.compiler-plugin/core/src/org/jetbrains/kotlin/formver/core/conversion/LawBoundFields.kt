/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirSmartCastExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.core.isPure

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.core.annotationId
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.formver.core.isUnique

/** Visits each access in the bodies of [laws], expanding the bodies of the class members they reach. */
@OptIn(SymbolInternals::class)
private fun forEachLawAccess(laws: List<FirNamedFunctionSymbol>, action: (FirCallableSymbol<*>) -> Unit) {
    val visitor = LawAccessVisitor(action)
    laws.forEach { it.fir.body?.accept(visitor) }
}

@OptIn(SymbolInternals::class)
private class LawAccessVisitor(private val action: (FirCallableSymbol<*>) -> Unit) : FirVisitorVoid() {
    private val expanded = mutableSetOf<FirFunctionSymbol<*>>()

    override fun visitElement(element: FirElement) {
        if (element is FirQualifiedAccessExpression) {
            val callee = element.toResolvedCallableSymbol()
            if (callee != null) action(callee)
            if (callee != null && callee.getContainingClassSymbol() != null) {
                val body = classLawObserverBody(callee)
                if (body != null && expanded.add(body)) body.fir.body?.accept(this)
            }
        }
        element.acceptChildren(this)
    }
}

// isLawReadableFrom gates subclass-law reads against this declaring-class lookup; see "Class laws" in SPECIFICATIONS.md.
fun FirPropertySymbol.isLawBound(session: FirSession): Boolean {
    val field = unwrapFakeOverrides()
    if (field.hasAnnotation(annotationId("LawBound"), session)) return true
    val owner = field.getContainingClassSymbol() as? FirRegularClassSymbol ?: return false
    var read = false
    forEachLawAccess(owner.ownClassLaws(session)) { callee ->
        if (callee is FirPropertySymbol && callee.unwrapFakeOverrides() == field) read = true
    }
    return read
}

/**
 * Whether [this] stored property is read and written through accessor methods rather than as a field: its getter is
 * the default one, but a custom setter or an override can replace its accessors.
 */
@OptIn(SymbolInternals::class)
fun FirPropertySymbol.hasAccessorMethods(session: FirSession): Boolean =
    fir.backingField != null && fir.getter?.body == null && !isGuaranteedDefault(session)

/** Whether [this] law reads a property with accessor methods, directly or through the observers it expands. */
fun FirNamedFunctionSymbol.readsAccessorProperty(session: FirSession): Boolean {
    var read = false
    forEachLawAccess(listOf(this)) { callee ->
        if (callee is FirPropertySymbol && callee.hasAccessorMethods(session)) read = true
    }
    return read
}

/**
 * Whether [this] law reads a `var` property of an object that its class does not own, directly or through the `@Pure`
 * functions it calls. Such a value can change without a write that the class sees.
 */
context(context: CheckerContext)
fun FirNamedFunctionSymbol.readsSharedVar(): Boolean = SharedVarReads(context).readIn(this, ownsThis = true)

/** Whether the `@Pure` function that [this] call in a class law runs reads such a property. */
context(context: CheckerContext)
fun FirQualifiedAccessExpression.runsReadOfSharedVar(): Boolean = SharedVarReads(context).readInCallee(this)

@OptIn(SymbolInternals::class)
private class SharedVarReads(private val context: CheckerContext) : FirVisitorVoid() {
    private val expanded = mutableSetOf<Pair<FirFunctionSymbol<*>, Boolean>>()
    private var ownsThis = true
    private var found = false

    /** Looks for a read in the body of [function], whose `this` the class owns if [ownsThis] is set. */
    fun readIn(function: FirFunctionSymbol<*>, ownsThis: Boolean): Boolean {
        if (!expanded.add(function to ownsThis)) return found
        val outer = this.ownsThis
        this.ownsThis = ownsThis
        function.fir.body?.accept(this)
        this.ownsThis = outer
        return found
    }

    fun readInCallee(access: FirQualifiedAccessExpression): Boolean {
        val callee = when (val symbol = access.toResolvedCallableSymbol()) {
            is FirFunctionSymbol<*> -> symbol.takeIf { it.isPure(context.session) }
            is FirPropertySymbol -> symbol.getterSymbol?.takeIf { symbol.isPure(context.session) }
            else -> null
        } ?: return found
        return readIn(callee, listOfNotNull(access.dispatchReceiver, access.extensionReceiver).all { it.isOwned() })
    }

    override fun visitElement(element: FirElement) {
        if (element is FirQualifiedAccessExpression) {
            val callee = element.toResolvedCallableSymbol()
            val receiver = element.dispatchReceiver
            if (callee is FirPropertySymbol && callee.isVar && receiver?.isOwned() == false) found = true
            readInCallee(element)
        }
        element.acceptChildren(this)
    }

    private fun FirExpression.isOwned(): Boolean = when (this) {
        is FirThisReceiverExpression -> ownsThis
        is FirSmartCastExpression -> originalExpression.isOwned()
        is FirQualifiedAccessExpression -> {
            val symbol = toResolvedCallableSymbol()
            symbol is FirVariableSymbol<*> && with(context) { symbol.isUnique() } && dispatchReceiver?.isOwned() != false
        }
        else -> false
    }
}

@OptIn(SymbolInternals::class)
fun FirPropertySymbol.isLawReadableFrom(lawOwner: FirClassSymbol<*>, session: FirSession): Boolean {
    val field = unwrapFakeOverrides()
    return !field.fir.isVar || field.getContainingClassSymbol() == lawOwner || field.isLawBound(session)
}
