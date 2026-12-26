/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirEnumEntry
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.utils.hasExplicitBackingField
import org.jetbrains.kotlin.fir.declarations.utils.isConst
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirAnonymousObjectExpression
import org.jetbrains.kotlin.fir.expressions.FirArgumentList
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.expressions.FirBooleanOperatorExpression
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirComparisonExpression
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirEqualityOperatorCall
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.FirWhenBranch
import org.jetbrains.kotlin.fir.expressions.FirWhenExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.references.FirReference
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.FirTypeProjection
import org.jetbrains.kotlin.fir.types.FirTypeRef
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.isNullableNothing
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.locality.plugin.initializationCode
import org.jetbrains.kotlin.formver.readonly.plugin.isPreconditionsCall
import org.jetbrains.kotlin.formver.uniqueness.plugin.isGuaranteedDefault
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

/**
 * What construction code may do besides computing values and storing them in the object under construction. [allowsConstructor]
 * decides on the constructor of a new object, or of the superclass for a delegated call. [createsArrays] allows library
 * functions such as `arrayOf`.
 */
internal data class ConstructionRules(
    val session: FirSession,
    val createsArrays: Boolean,
    val allowsConstructor: (constructor: FirConstructorSymbol, delegated: Boolean) -> Boolean,
)

/**
 * Whether the initializers, `init` blocks and constructors of [this] class only compute values and store them in the object under
 * construction, as far as [rules] do not allow more. The check accepts the constructs that it lists and no others. It skips a
 * `preconditions` block, which never runs, and does not consider the initializers that a first use of a file, an object or an enum
 * runs.
 */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
internal fun FirRegularClassSymbol.hasPlainConstruction(rules: ConstructionRules): Boolean =
    fir.declarations.hasPlainInitialization(rules, this)

/** The same for the declarations of a file, where [initialized] is `null`, or of the class [initialized]. */
internal fun List<FirDeclaration>.hasPlainInitialization(rules: ConstructionRules, initialized: FirRegularClassSymbol?): Boolean =
    ConstructionCodeVisitor(rules, initialized).also { visitor -> forEach(visitor::visitInitialization) }.isAllowed

private class ConstructionCodeVisitor(private val rules: ConstructionRules, private val initialized: FirRegularClassSymbol?) : FirVisitorVoid() {
    private val session = rules.session

    var isAllowed = true
        private set

    @OptIn(DirectDeclarationsAccess::class)
    fun visitInitialization(declaration: FirDeclaration) {
        when (declaration) {
            is FirProperty -> if (!declaration.isConst) {
                if (declaration.delegate != null || declaration.hasExplicitBackingField) isAllowed = false
                declaration.initializer?.accept(this)
            }
            is FirConstructor -> {
                declaration.valueParameters.forEach { it.defaultValue?.accept(this) }
                declaration.delegatedConstructor?.accept(this)
                declaration.body?.accept(this)
            }
            is FirEnumEntry -> declaration.initializer?.let { visitEntry(it as? FirAnonymousObjectExpression) }
            else -> declaration.initializationCode.forEach { it.accept(this) }
        }
    }

    /** The object of an enum entry calls a constructor of the enum, which belongs to the declarations of the enum. */
    @OptIn(DirectDeclarationsAccess::class)
    private fun visitEntry(entry: FirAnonymousObjectExpression?) {
        if (entry == null) isAllowed = false
        for (declaration in entry?.anonymousObject?.declarations.orEmpty()) {
            val delegation = (declaration as? FirConstructor)?.delegatedConstructor
            if (delegation == null) visitInitialization(declaration)
            else if (delegation.omitsUncheckedArgument()) isAllowed = false else delegation.argumentList.accept(this)
        }
    }

    override fun visitElement(element: FirElement) {
        if (!isAllowed || element.isPreconditionsBlock() || element.isEnumEntry()) return
        if (element.isPlain()) element.acceptChildren(this) else isAllowed = false
    }

    private fun FirElement.isPreconditionsBlock(): Boolean = this is FirFunctionCall && arguments.singleOrNull() is FirAnonymousFunctionExpression &&
        isPreconditionsCall()

    private fun FirElement.isEnumEntry(): Boolean = this is FirPropertyAccessExpression && toResolvedCallableSymbol() is FirEnumEntrySymbol

    private fun FirElement.isPlain(): Boolean = when (this) {
        is FirLiteralExpression, is FirThisReceiverExpression, is FirBlock, is FirArgumentList, is FirVarargArgumentsExpression,
        is FirWhenExpression, is FirWhenBranch, is FirBooleanOperatorExpression, is FirComparisonExpression -> true
        is FirEqualityOperatorCall -> operation == FirOperation.IDENTITY || operation == FirOperation.NOT_IDENTITY ||
            arguments.all { it.resolvedType.isPlainValue } || arguments.any { it.resolvedType.isNullableNothing }
        is FirVariableAssignment -> (lValue as? FirPropertyAccessExpression)?.isOwnStorage() == true
        is FirPropertyAccessExpression -> when (val symbol = toResolvedCallableSymbol()) {
            is FirValueParameterSymbol -> true
            is FirPropertySymbol -> symbol.accessEffect(session, receiverOwned = readsConstructed()).keepsSharedState
            else -> false
        }
        is FirDelegatedConstructorCall -> {
            val callee = calleeReference.toResolvedConstructorSymbol()
            callee?.resolvedReturnType?.classId == StandardClassIds.Enum ||
                !omitsUncheckedArgument() && (isThis || callee?.let { rules.allowsConstructor(it, true) } == true)
        }
        is FirFunctionCall -> !omitsUncheckedArgument() && when (val callee = toResolvedCallableSymbol()) {
            is FirConstructorSymbol -> rules.allowsConstructor(callee, false)
            is FirFunctionSymbol<*> -> callee.plainValueEffect().keepsSharedState || callee.isPure(session) || rules.createsArrays && callee.isArrayFactory()
            else -> false
        }
        else -> this is FirReference || this is FirTypeRef || this is FirTypeProjection
    }

    /** Whether the receiver is `this` of the class under construction, and not of an outer class or a lambda. */
    private fun FirPropertyAccessExpression.readsConstructed(): Boolean {
        val receiver = (dispatchReceiver as? FirThisReceiverExpression)?.calleeReference?.boundSymbol
        return receiver != null && receiver == initialized
    }

    private fun FirPropertyAccessExpression.isOwnStorage(): Boolean =
        readsConstructed() && (toResolvedCallableSymbol() as? FirPropertySymbol)?.isGuaranteedDefault(session) == true

    private fun FirCall.omitsUncheckedArgument(): Boolean {
        val callee = when (this) {
            is FirDelegatedConstructorCall -> calleeReference.toResolvedConstructorSymbol()
            is FirFunctionCall -> toResolvedCallableSymbol() as? FirFunctionSymbol<*>
            else -> null
        } ?: return true
        if (callee is FirConstructorSymbol && callee.origin == FirDeclarationOrigin.Source) return false
        val given = resolvedArgumentMapping.orEmpty().values.map { it.symbol }.toSet()
        return callee.valueParameterSymbols.any { it !in given && !it.isVararg }
    }
}

private val arrayFactories =
    listOf("arrayOf", "arrayOfNulls", "emptyArray", "booleanArrayOf", "charArrayOf", "byteArrayOf", "shortArrayOf", "intArrayOf",
        "longArrayOf", "floatArrayOf", "doubleArrayOf", "ubyteArrayOf", "ushortArrayOf", "uintArrayOf", "ulongArrayOf")
        .map { CallableId(FqName("kotlin"), Name.identifier(it)) }.toSet()

/** Whether [this] library function only creates an array of its arguments, of nulls or without elements. */
internal fun FirFunctionSymbol<*>.isArrayFactory(): Boolean = callableId in arrayFactories
