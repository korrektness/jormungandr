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
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.core.isPure

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.annotationId
import org.jetbrains.kotlin.formver.uniqueness.plugin.heldArraySymbol
import org.jetbrains.kotlin.formver.uniqueness.plugin.isArrayElementAccess
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.formver.core.isUnique
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols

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
    unwrapSubstitutionOverrides().fir.let { it.backingField != null && it.getter?.body == null } && !isGuaranteedDefault(session)

/** Whether [this] law reads a property with accessor methods, directly or through the observers it expands. */
fun FirNamedFunctionSymbol.readsAccessorProperty(session: FirSession): Boolean {
    var read = false
    forEachLawAccess(listOf(this)) { callee ->
        if (callee is FirPropertySymbol && callee.hasAccessorMethods(session)) read = true
    }
    return read
}

/** The `var` properties of its own object that [this] law reads, directly or through the observers it expands. */
fun FirNamedFunctionSymbol.lawVars(): Set<FirPropertySymbol> = buildSet {
    forEachLawAccess(listOf(this@lawVars)) { callee ->
        if (callee is FirPropertySymbol && callee.isVar) add(callee.unwrapFakeOverrides())
    }
}

/** [this] law and the functions and getters that it expands. */
internal fun FirNamedFunctionSymbol.lawObservers(): Set<FirFunctionSymbol<*>> = buildSet {
    add(this@lawObservers)
    forEachLawAccess(listOf(this@lawObservers)) { callee ->
        if (callee.getContainingClassSymbol() != null) classLawObserverBody(callee)?.let(::add)
    }
}

/** Whether [this] law reads a property whose value another thread may change while the object is shared. */
fun FirNamedFunctionSymbol.readsSynchronizedProperty(session: FirSession): Boolean {
    var read = false
    forEachLawAccess(listOf(this)) { callee ->
        if (callee is FirPropertySymbol && callee.synchronizesThreads(session)) read = true
    }
    return read
}

/** Whether [this] law calls a function on an object that it takes as `@Unique`, other than the law's own object. */
context(context: CheckerContext)
fun FirNamedFunctionSymbol.passesOwnedArgument(): Boolean {
    var passed = false
    forEachLawAccess(listOf(this)) { callee ->
        if (callee is FirFunctionSymbol<*> &&
            (callee.signatureParameterSymbols + listOfNotNull(callee.receiverParameterSymbol)).any { it.isUnique() }) passed = true
    }
    return passed
}

/**
 * Whether [this] law reads a `var` property of an object that its class owns, through a `@Pure` function, and the property
 * is not marked `@LawBound`. The laws of the property's class do not protect such a read.
 */
context(context: CheckerContext)
fun FirNamedFunctionSymbol.readsUnprotectedChildVar(): Boolean = SharedVarReads(context).also { it.readIn(this, ownsThis = true) }.foundUnprotected

/**
 * Whether [this] law reads a `var` property, or an element of a held array, of an object that its class does not own,
 * directly or through the `@Pure` functions it calls, or calls a function without a body in the program that may read one.
 * Such a value can change without a write that the class sees. In a law of an external model, a value of a type parameter is
 * trusted not to lead to one.
 */
context(context: CheckerContext)
fun FirNamedFunctionSymbol.readsSharedVar(): Boolean = 
    SharedVarReads(context, inModel = isInModel()).readIn(this, ownsThis = true)

context(context: CheckerContext)
private fun FirCallableSymbol<*>.isInModel(): Boolean =
    getContainingClassSymbol()?.let { context.session.externalSpecifications?.isModel(it) } == true

/**
 * Whether [this] call in a law, of an observer or another member of the law's class, may read a property that [readsSharedVar]
 * describes in code that no program converts.
 */
context(context: CheckerContext)
fun FirQualifiedAccessExpression.runsUnconvertedReadOfSharedVar(): Boolean {
    val callee = toResolvedCallableSymbol() ?: return false
    return SharedVarReads(context, inModel = callee.isInModel()).readsWithoutBody(this)
}

/** Whether the `@Pure` function that [this] call in a class law runs reads such a property. */
context(context: CheckerContext)
fun FirQualifiedAccessExpression.runsReadOfSharedVar(): Boolean = SharedVarReads(context).readInCallee(this)

/** Whether that function reads a property that [readsUnprotectedChildVar] describes. */
context(context: CheckerContext)
fun FirQualifiedAccessExpression.runsReadOfUnprotectedChildVar(): Boolean =
    SharedVarReads(context).also { it.readInCallee(this) }.foundUnprotected

@OptIn(SymbolInternals::class)
private class SharedVarReads(private val context: CheckerContext, private val inModel: Boolean = false) : FirVisitorVoid() {
    private val expanded = mutableSetOf<Pair<FirFunctionSymbol<*>, Boolean>>()
    private var ownsThis = true
    private var found = false
    private var helperDepth = 0

    var foundUnprotected = false
        private set

    /** Looks for a read in the body of [function], whose `this` the class owns if [ownsThis] is set. */
    fun readIn(function: FirFunctionSymbol<*>, ownsThis: Boolean): Boolean {
        if (!expanded.add(function to ownsThis)) return found
        val outer = this.ownsThis
        this.ownsThis = ownsThis
        function.fir.body?.accept(this)
        this.ownsThis = outer
        return found
    }

    private fun FirQualifiedAccessExpression.pureCallee(): FirFunctionSymbol<*>? = when (val symbol = toResolvedCallableSymbol()) {
        is FirFunctionSymbol<*> -> symbol.takeIf { it.isPure(context.session) }
        is FirPropertySymbol -> symbol.getterSymbol?.takeIf { symbol.isPure(context.session) }
        else -> null
    }

    fun readsWithoutBody(access: FirQualifiedAccessExpression): Boolean {
        val passesShared = (access as? FirFunctionCall)?.passesSharedValue(context.session, trustsTypeParameters = inModel) == true
        return with(context) { access.pureCallee()?.readsSharedStateWithoutBody(passesShared) } == true
    }

    fun readInCallee(access: FirQualifiedAccessExpression): Boolean {
        val callee = access.pureCallee() ?: return found
        if (readsWithoutBody(access)) found = true
        val onLawObject = helperDepth == 0 && access.dispatchReceiver is FirThisReceiverExpression && access.extensionReceiver == null
        if (!onLawObject) helperDepth++
        val takesOwned = onLawObject || with(context) {
            val receiver = ((callee as? FirPropertyAccessorSymbol)?.propertySymbol ?: callee).receiverParameterSymbol
            (access.dispatchReceiver == null || callee.ownsDispatchReceiver(session)) && receiver?.isUnique() != false
        }
        return readIn(callee, takesOwned && listOfNotNull(access.dispatchReceiver, access.extensionReceiver).all { it.isOwned() })
            .also { if (!onLawObject) helperDepth-- }
    }

    override fun visitElement(element: FirElement) {
        if (element is FirQualifiedAccessExpression) {
            val callee = element.toResolvedCallableSymbol()
            val receiver = element.dispatchReceiver
            if (receiver != null && callee is FirPropertySymbol && callee.isVar) {
                if (!receiver.isOwned()) found = true
                if (helperDepth > 0 && !callee.isMarkedLawBound()) foundUnprotected = true
            }
            if (element is FirFunctionCall && element.isArrayElementAccess() && receiver?.isUnownedHeldArray() == true) found = true
            readInCallee(element)
        }
        element.acceptChildren(this)
    }

    private fun FirExpression.isUnownedHeldArray(): Boolean = heldArraySymbol(context.session) != null && !isOwned()

    private fun FirPropertySymbol.isMarkedLawBound(): Boolean =
        unwrapFakeOverrides().hasAnnotation(annotationId("LawBound"), context.session)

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
