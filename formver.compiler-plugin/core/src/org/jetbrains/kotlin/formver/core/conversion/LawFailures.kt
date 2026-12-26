/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import kotlinx.collections.immutable.persistentSetOf
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.utils.isCompanion
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isBoolean
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.LawRule
import org.jetbrains.kotlin.formver.common.RelatedLocation
import org.jetbrains.kotlin.formver.core.isGhostObserver
import org.jetbrains.kotlin.formver.core.isInvariantBuilderFunctionNamed
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.core.isObserverOrOverride
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.uniqueness.plugin.heldArraySymbol
import org.jetbrains.kotlin.formver.uniqueness.plugin.isArrayElementAccess

/** One reason that a function is rejected as a law: [condition], found at [source], with the [related] locations. */
data class LawFailure(val source: KtSourceElement?, val condition: KotlinCondition.Law, val related: List<RelatedLocation> = emptyList())

/** Whether [this] member is a law or overrides one, directly or through other overrides. */
context(context: CheckerContext)
fun FirCallableSymbol<*>.isLawOrOverride(): Boolean =
    isLaw(context.session) || directOverriddenSymbolsSafe().any { it.isLawOrOverride() }

/**
 * The reasons that [this] function is rejected as a law, or as an override of one. A law is part of the predicate of its
 * class or interface exactly when it has none.
 */
context(context: CheckerContext)
@OptIn(SymbolInternals::class)
fun FirNamedFunctionSymbol.lawFailures(): List<LawFailure> {
    val declaration = fir
    val failures = mutableListOf<LawFailure>()
    fun report(rule: LawRule) {
        failures += LawFailure(declaration.source, KotlinCondition.Law(rule, this))
    }
    if (declaration.isOverride && directOverriddenSymbolsSafe().any { it.isLawOrOverride() }) report(LawRule.OVERRIDE)
    if (!isLaw(context.session)) return failures
    val owner = getContainingClassSymbol() as? FirClassSymbol<*>
    if (owner !is FirRegularClassSymbol) report(LawRule.OWNER)
    if (!isPure(context.session)) report(LawRule.PURITY)
    if (!declaration.returnTypeRef.coneType.isBoolean) report(LawRule.RESULT_TYPE)
    if (declaration.body == null) report(LawRule.BODY)
    val hasReceiverParameters = declaration.receiverParameter != null || declaration.contextParameters.isNotEmpty()
    if (declaration.valueParameters.isNotEmpty() || hasReceiverParameters || declaration.typeParameters.isNotEmpty()) {
        report(LawRule.PARAMETERS)
    }
    declaration.body?.accept(LawBodyVisitor(context, owner, failures))
    return failures
}

@OptIn(SymbolInternals::class)
private class LawBodyVisitor(
    private val context: CheckerContext,
    private val owner: FirClassSymbol<*>?,
    private val failures: MutableList<LawFailure>,
) : FirVisitorVoid() {
    private var values = persistentSetOf<FirCallableSymbol<*>>()
    private var expanding = persistentSetOf<FirCallableSymbol<*>>()
    private var expansionSource: KtSourceElement? = null
    private val classOwner = (owner as? FirRegularClassSymbol)?.takeUnless { it.classKind.isInterface }

    private fun reject(element: FirElement, reason: LawRule, subject: FirCallableSymbol<*>? = null) {
        val primary = expansionSource ?: element.source
        val related = listOfNotNull(element.source?.takeUnless { it == primary }?.let {
            RelatedLocation("expanded observer body", it)
        })
        failures += LawFailure(primary, KotlinCondition.Law(reason, subject), related)
    }

    private fun expand(element: FirQualifiedAccessExpression, callee: FirCallableSymbol<*>) {
        val failure = classLawObserverFailure(callee)
        if (failure != null) {
            reject(element, failure, callee)
            return
        }
        val body = classLawObserverBody(callee)!!
        if (body in expanding) {
            reject(element, LawRule.RECURSIVE_OBSERVER, callee)
            return
        }
        val savedExpanding = expanding
        expanding = expanding.add(body)
        val savedValues = values
        val savedSource = expansionSource
        expansionSource = expansionSource ?: element.source
        values = values.addAll(body.valueParameterSymbols)
        body.fir.body!!.accept(this)
        values = savedValues
        expansionSource = savedSource
        expanding = savedExpanding
    }

    private fun FirExpression?.isOwnThis(): Boolean {
        if (this !is FirThisReceiverExpression) return false
        val receiver = calleeReference.symbol
        return receiver == owner || expanding.any { it.getContainingClassSymbol() == receiver }
    }

    override fun visitElement(element: FirElement) {
        when (element) {
            is FirAnonymousFunction -> {
                val savedValues = values
                values = values.addAll(element.valueParameters.map { it.symbol })
                element.body?.accept(this)
                values = savedValues
            }
            is FirProperty -> {
                if (element.isVar || element.delegate != null) {
                    reject(element, LawRule.MUTABLE_LOCAL)
                } else values = values.add(element.symbol)
                element.initializer?.accept(this)
            }
            is FirVariableAssignment -> {
                reject(element, LawRule.ASSIGNMENT)
                element.rValue.accept(this)
            }
            is FirQualifiedAccessExpression ->
                if (element is FirFunctionCall && element.isTriggers()) {
                    element.arguments.forEach { it.accept(this) }
                } else visitAccess(element)
            else -> element.acceptChildren(this)
        }
    }

    private fun FirFunctionCall.isTriggers(): Boolean =
        (toResolvedCallableSymbol() as? FirFunctionSymbol<*>)?.isInvariantBuilderFunctionNamed("triggers") == true

    private fun visitAccess(element: FirQualifiedAccessExpression) {
        val callee = element.toResolvedCallableSymbol()
        val ownAccess = element.dispatchReceiver.isOwnThis() && element.extensionReceiver == null
        val field = ownAccess && checkField(element, callee)
        val observer = ownAccess && callee != null && isObserverAccess(callee)
        if (observer && classOwner != null && !field) expand(element, callee)
        val pureHelper = element is FirFunctionCall && callee != null && isPureHelper(callee)
        val value = callee in values || (callee is FirPropertySymbol && callee.isConst)
        val operation = element.isLawValueOperation()
        val allowedAccess = observer || field || value || operation || isHeldElementRead(element)
        if (!allowedAccess && !pureHelper) {
            reject(element, LawRule.NON_VALUE_ACCESS, callee)
        }
        val readsShared = with(context) {
            pureHelper && element.runsReadOfSharedVar() || observer && !isRejectedObserver(callee) && element.runsUnconvertedReadOfSharedVar()
        }
        if (readsShared) {
            reject(element, LawRule.SHARED_VAR_READ, callee)
        } else if (pureHelper && with(context) { element.runsReadOfUnprotectedChildVar() }) {
            reject(element, LawRule.UNPROTECTED_CHILD_VAR_READ, callee)
        }
        if (operation || !element.dispatchReceiver.isOwnThis()) {
            element.dispatchReceiver?.accept(this)
        }
        element.extensionReceiver?.accept(this)
        element.contextArguments.forEach { it.accept(this) }
        if (element is FirFunctionCall) element.argumentList.arguments.forEach { it.accept(this) }
    }

    private fun isRejectedObserver(callee: FirCallableSymbol<*>): Boolean = classOwner != null && classLawObserverFailure(callee) != null

    private fun isHeldElementRead(element: FirQualifiedAccessExpression): Boolean {
        if (element !is FirFunctionCall || !element.isArrayElementAccess()) return false
        if (element.toResolvedCallableSymbol()?.callableId?.callableName?.asString() != "get") return false
        val receiver = element.dispatchReceiver ?: return false
        val array = receiver.heldArraySymbol(context.session) as? FirPropertySymbol ?: return false
        return array.unwrapSubstitutionOverrides().getContainingClassSymbol() == classOwner &&
                ((receiver as? FirQualifiedAccessExpression)?.dispatchReceiver).isOwnThis()
    }

    private fun checkField(element: FirQualifiedAccessExpression, callee: FirCallableSymbol<*>?): Boolean {
        if (classOwner == null || callee !is FirPropertySymbol) return false
        val declared = callee.unwrapSubstitutionOverrides()
        if (declared.fir.backingField == null || declared.fir.getter?.body != null) return false
        if (!callee.isLawReadableFrom(classOwner, context.session)) reject(element, LawRule.INHERITED_VAR_READ, callee)
        if (callee.hasAccessorMethods(context.session)) reject(element, LawRule.ACCESSOR_PROPERTY_READ, callee)
        else if (callee.synchronizesThreads(context.session)) reject(element, LawRule.SYNCHRONIZED_PROPERTY_READ, callee)
        return true
    }

    private fun isObserverAccess(callee: FirCallableSymbol<*>): Boolean =
        with(context) { callee.isObserverOrOverride() } || callee.isGhostObserver(context.session) ||
                (classOwner != null && callee.isPure(context.session))

    private fun isPureHelper(callee: FirCallableSymbol<*>): Boolean {
        val calleeOwner = callee.getContainingClassSymbol() as? FirRegularClassSymbol
        val companionHelper = calleeOwner?.fir?.isCompanion == true
        return callee.isPure(context.session) &&
                (callee.callableId?.let { it.className == null && !it.isLocal } == true || companionHelper)
    }
}
