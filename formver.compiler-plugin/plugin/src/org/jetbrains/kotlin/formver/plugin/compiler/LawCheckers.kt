/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.plugin.compiler

import kotlinx.collections.immutable.persistentSetOf
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.fir.unwrapSubstitutionOverrides
import org.jetbrains.kotlin.formver.common.*
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirClassLikeChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirNamedFunctionChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirRegularClassChecker
import org.jetbrains.kotlin.fir.analysis.checkers.declaration.FirTypeParameterChecker
import org.jetbrains.kotlin.fir.analysis.checkers.unsubstitutedScope
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirClass
import org.jetbrains.kotlin.fir.declarations.FirClassLikeDeclaration
import org.jetbrains.kotlin.fir.declarations.FirTypeParameter
import org.jetbrains.kotlin.fir.declarations.fullyExpandedClass
import org.jetbrains.kotlin.fir.declarations.getSingleMatchedExpectForActualOrNull
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.utils.isActual
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.declarations.utils.isCompanion
import org.jetbrains.kotlin.fir.isIntersectionOverride
import org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm
import org.jetbrains.kotlin.fir.scopes.getDirectOverriddenFunctions
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.contains
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.isBoolean
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.core.conversion.constructionFailures
import org.jetbrains.kotlin.formver.core.conversion.ownClassLaws
import org.jetbrains.kotlin.formver.core.conversion.hasSuperclassLaws
import org.jetbrains.kotlin.formver.core.conversion.isLawValueOperation
import org.jetbrains.kotlin.formver.core.conversion.classLawObserverBody
import org.jetbrains.kotlin.formver.core.conversion.classLawObserverFailure
import org.jetbrains.kotlin.formver.core.conversion.hasAccessorMethods
import org.jetbrains.kotlin.formver.core.conversion.isLawReadableFrom
import org.jetbrains.kotlin.formver.core.isInvariantBuilderFunctionNamed
import org.jetbrains.kotlin.formver.core.conversion.runsReadOfSharedVar
import org.jetbrains.kotlin.formver.core.conversion.runsReadOfUnprotectedChildVar
import org.jetbrains.kotlin.formver.core.conversion.runsUnconvertedReadOfSharedVar
import org.jetbrains.kotlin.formver.core.conversion.synchronizesThreads
import org.jetbrains.kotlin.formver.core.isLaw
import org.jetbrains.kotlin.formver.core.isObserverOrOverride
import org.jetbrains.kotlin.formver.core.isMapEntryValueObserver
import org.jetbrains.kotlin.formver.core.isGhostObserver
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.readonly.plugin.canDeclareLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.isLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.isMarkedLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulTypeParameters
import org.jetbrains.kotlin.formver.uniqueness.plugin.heldArraySymbol
import org.jetbrains.kotlin.formver.uniqueness.plugin.isArrayElementAccess
import org.jetbrains.kotlin.name.ClassId

context(context: CheckerContext)
private fun FirCallableSymbol<*>.isLawOrOverride(): Boolean =
    isLaw(context.session) || directOverriddenSymbolsSafe().any { it.isLawOrOverride() }

object LawImplementationChecker : FirRegularClassChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    @OptIn(ScopeFunctionRequiresPrewarm::class)
    override fun check(declaration: FirRegularClass) {
        if (declaration.symbol.isMarkedLawfulEquality(context.session) && declaration.symbol.lawfulEquality(context.session) == null) {
            val rule = if (declaration.symbol.canDeclareLawfulEquality) LawRule.EQUALITY_MEMBERS else LawRule.EQUALITY_CLASS
            reporter.reportLaw(declaration.source, KotlinCondition.Law(rule, declaration.symbol))
        }
        if (!declaration.classKind.isInterface &&
            (declaration.symbol.ownClassLaws(context.session).isNotEmpty() || declaration.symbol.hasSuperclassLaws(context.session))) {
            val failures = constructionFailures(declaration.symbol, context.session)
            failures.forEach { reporter.reportLaw(declaration.source, it) }
        }
        val scope = declaration.symbol.unsubstitutedScope()
        for (name in scope.getCallableNames()) {
            scope.processFunctionsByName(name) { member ->
                if (member.getContainingClassSymbol() != declaration.symbol) return@processFunctionsByName
                val overridden = scope.getDirectOverriddenFunctions(member)
                if (overridden.none { it.isLawOrOverride() }) return@processFunctionsByName
                val inheritedImplementation = member.isIntersectionOverride && overridden.any {
                    val implementation = it.unwrapFakeOverrides()
                    !implementation.isAbstract && !implementation.isLawOrOverride()
                }
                if (member.origin == FirDeclarationOrigin.Delegated || inheritedImplementation) {
                    reporter.reportLaw(declaration.source, KotlinCondition.Law(LawRule.IMPLICIT_OVERRIDE, member))
                }
            }
        }
    }
}

object LawfulTypeParameterChecker : FirTypeParameterChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirTypeParameter) {
        val symbol = declaration.symbol
        if (symbol.isMarkedLawfulEquality(context.session) && !symbol.isLawfulEquality(context.session)) {
            reporter.reportLaw(declaration.source, KotlinCondition.Law(LawRule.EQUALITY_TYPE_PARAMETER, symbol.containingDeclarationSymbol))
        }
    }
}

/** Checks that each member of a class has the `@LawfulEquality` type parameters of every declaration it overrides. */
object LawfulOverrideChecker : FirClassChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    @OptIn(ScopeFunctionRequiresPrewarm::class)
    override fun check(declaration: FirClass) {
        if (declaration.symbol.resolvedSuperTypes.any { supertype -> supertype.contains { type ->
                type is ConeTypeParameterType && type.lookupTag.symbol.containingDeclarationSymbol is FirRegularClassSymbol &&
                        type.lookupTag.symbol.isLawfulEquality(context.session)
            } }) {
            reporter.reportLaw(declaration.source, KotlinCondition.Law(LawRule.EQUALITY_TYPE_PARAMETER_SUPERTYPE, declaration.symbol))
        }
        val scope = declaration.symbol.unsubstitutedScope()
        for (name in scope.getCallableNames()) {
            scope.processFunctionsByName(name) { member ->
                if (member.typeParameterSymbols.isEmpty() || member.getContainingClassSymbol() != declaration.symbol) return@processFunctionsByName
                val lawful = member.lawfulTypeParameters(context.session)
                if (scope.getDirectOverriddenFunctions(member).any { it.lawfulTypeParameters(context.session) != lawful }) {
                    val source = member.source.takeUnless { member.isIntersectionOverride || member.origin == FirDeclarationOrigin.Delegated }
                    reporter.reportLaw(source ?: declaration.source, KotlinCondition.Law(LawRule.EQUALITY_OVERRIDE, member))
                }
            }
        }
    }
}

/** Checks that an `actual` top-level function has the `@LawfulEquality` type parameters of its `expect` function, which callers in common code see. */
object LawfulActualFunctionChecker : FirNamedFunctionChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirNamedFunction) {
        if (!declaration.isActual || declaration.symbol.getContainingClassSymbol() != null) return
        val expect = declaration.symbol.getSingleMatchedExpectForActualOrNull() as? FirFunctionSymbol<*> ?: return
        if (expect.lawfulTypeParameters(context.session) != declaration.symbol.lawfulTypeParameters(context.session)) {
            reporter.reportLaw(declaration.source, KotlinCondition.Law(LawRule.EQUALITY_OVERRIDE, declaration.symbol))
        }
    }
}

/**
 * Checks that each member that an `actual` class or type alias supplies, itself or by inheritance, has the
 * `@LawfulEquality` type parameters of the member of the `expect` class, which callers in common code see.
 */
object LawfulActualClassChecker : FirClassLikeChecker(MppCheckerKind.Platform) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirClassLikeDeclaration) {
        if (!declaration.isActual) return
        val expect = declaration.symbol.getSingleMatchedExpectForActualOrNull() as? FirRegularClassSymbol ?: return
        val actual = declaration.symbol.fullyExpandedClass(context.session) ?: return
        val expectScope = expect.unsubstitutedScope()
        val actualScope = actual.unsubstitutedScope()
        for (name in expectScope.getCallableNames()) {
            expectScope.processFunctionsByName(name) { expected ->
                if (expected.typeParameterSymbols.isEmpty()) return@processFunctionsByName
                val lawful = expected.lawfulTypeParameters(context.session)
                actualScope.processFunctionsByName(name) { member ->
                    if (expected.hasErasedSignatureOf(member) && member.lawfulTypeParameters(context.session) != lawful) {
                        val source = member.source.takeIf { member.getContainingClassSymbol() == declaration.symbol }
                        reporter.reportLaw(source ?: declaration.source, KotlinCondition.Law(LawRule.EQUALITY_OVERRIDE, member))
                    }
                }
            }
        }
    }

    context(context: CheckerContext)
    private fun FirNamedFunctionSymbol.hasErasedSignatureOf(other: FirNamedFunctionSymbol): Boolean =
        typeParameterSymbols.size == other.typeParameterSymbols.size && erasedInputs() == other.erasedInputs()

    context(context: CheckerContext)
    private fun FirNamedFunctionSymbol.erasedInputs(): List<ClassId?> =
        (listOf(receiverParameterSymbol?.resolvedType) + contextParameterSymbols.map { it.resolvedReturnType } +
                valueParameterSymbols.map { it.resolvedReturnType })
            .map { it?.fullyExpandedType()?.classId }
}

object LawDeclarationChecker : FirNamedFunctionChecker(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(declaration: FirNamedFunction) {
        val symbol = declaration.symbol
        fun report(rule: LawRule) = reporter.reportLaw(declaration.source, KotlinCondition.Law(rule, symbol))
        if (declaration.isOverride && symbol.directOverriddenSymbolsSafe().any { it.isLawOrOverride() }) {
            report(LawRule.OVERRIDE)
        }
        val isLaw = symbol.isLaw(context.session)
        val owner = symbol.getContainingClassSymbol() as? FirClassSymbol<*>
        if (isLaw) {
            if (owner !is FirRegularClassSymbol) report(LawRule.OWNER)
            if (!symbol.isPure(context.session)) report(LawRule.PURITY)
            if (!declaration.returnTypeRef.coneType.isBoolean) report(LawRule.RESULT_TYPE)
            if (declaration.body == null) report(LawRule.BODY)
            val hasReceiverParameters = declaration.receiverParameter != null || declaration.contextParameters.isNotEmpty()
            if (declaration.valueParameters.isNotEmpty() || hasReceiverParameters || declaration.typeParameters.isNotEmpty()) {
                report(LawRule.PARAMETERS)
            }
        }
        if (!isLaw) return
        declaration.body?.accept(LawBodyVisitor(context, reporter, owner))
    }
}

@OptIn(SymbolInternals::class)
private class LawBodyVisitor(
    private val context: CheckerContext,
    private val reporter: DiagnosticReporter,
    private val owner: FirClassSymbol<*>?,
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
        with(context) { reporter.reportLaw(primary, KotlinCondition.Law(reason, subject), related) }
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
        expanding = expanding.adding(body)
        val savedValues = values
        val savedSource = expansionSource
        expansionSource = expansionSource ?: element.source
        values = values.addingAll(body.valueParameterSymbols)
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
                values = values.addingAll(element.valueParameters.map { it.symbol })
                element.body?.accept(this)
                values = savedValues
            }
            is FirProperty -> {
                if (element.isVar || element.delegate != null) {
                    reject(element, LawRule.MUTABLE_LOCAL)
                } else values = values.adding(element.symbol)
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
        val allowedAccess = observer || field || value || operation || isHeldElementRead(element) ||
                callee?.isMapEntryValueObserver(context.session) == true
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
