/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.facts.pairsAsMember
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirContextArgumentListOwner
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirSpreadArgumentExpression
import org.jetbrains.kotlin.fir.expressions.FirStatement
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirDesugaredAssignmentValueReferenceExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.resolve.substitution.substitutorByMap
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.erasedCastTarget
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.formver.locality.plugin.locality
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.types.AbstractTypeChecker
import org.jetbrains.kotlin.util.OperatorNameConventions
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

/** [argument] cast to [targetType], with the exceptional path retained for statement lowering. */
fun StmtConversionContext.checkedCast(
    argument: ExpEmbedding,
    targetType: TypeEmbedding,
    checkedType: TypeEmbedding = targetType,
    nonNull: Boolean = false,
    targetName: String = targetType.toString(),
    undecided: UndecidedCheck? = null,
): ExpEmbedding = CheckedCast(
    argument, targetType, checkedType, nonNull, targetName,
    imperativeCheckedCast(argument, targetType, undecided), undecided,
)

private fun StmtConversionContext.imperativeCheckedCast(
    argument: ExpEmbedding, targetType: TypeEmbedding, undecided: UndecidedCheck?,
): ExpEmbedding {
    fun castFailure() = exceptionalExit(KotlinCondition.ExceptionSource.THROW, throwEffect)
    val mayFail = undecided != null && mayThrow()
    val from = argument.type.pretype as? ClassTypeEmbedding
    val to = targetType.pretype as? ClassTypeEmbedding
    val safeType = argument.type.pretype == targetType.pretype ||
            from != null && to != null && typeResolver.isSubtype(from, to)
    val passes = safeType && (targetType.isNullable || !argument.type.isNullable)
    if (undecided != null && !mayFail && typeResolver.sharedColumns.hasLawWrites) {
        val saved = declareAnonVar(argument.type, argument)
        return blockOf(saved, CheckSharedLaws, imperativeCheckedCast(saved.variable, targetType, undecided = null))
    }
    if (passes && !mayFail) {
        return Cast(argument, targetType).withInvariants { proven = true }
    }
    val saved = declareAnonVar(argument.type, argument)
    val cast = Cast(saved.variable, targetType).withInvariants {
        proven = true
    }
    val passed = if (mayFail) blockOf(NonDeterministically(castFailure()), cast) else cast
    return blockOf(saved, If(Is(saved.variable, targetType), passed, castFailure(), targetType))
}

/** Why the encoding cannot decide a runtime check of a value of static type [from] against [target], or null if it can. */
internal fun StmtConversionContext.undecidedCheck(from: ConeKotlinType, target: ConeKotlinType): UndecidedCheck? = when {
    reifiedCheck(from, target) -> UndecidedCheck.REIFIED
    componentSensitiveCast(from, target) -> UndecidedCheck.COMPONENTS
    else -> null
}

private fun StmtConversionContext.reifiedCheck(from: ConeKotlinType, target: ConeKotlinType): Boolean {
    val parameter = when (val expanded = target.fullyExpandedType(session).lowerBoundIfFlexible()) {
        is ConeDefinitelyNotNullType -> expanded.original as? ConeTypeParameterType
        else -> expanded as? ConeTypeParameterType
    }
    if (parameter?.lookupTag?.symbol?.isReified != true) return false
    val compared = if (target.canBeNull(session)) from else from.withNullability(false, session.typeContext)
    return !AbstractTypeChecker.isSubtypeOf(session.typeContext, compared, target)
}

private fun StmtConversionContext.componentSensitiveCast(from: ConeKotlinType, target: ConeKotlinType): Boolean {
    val erased = target.erasedCastTarget(session)
    if (erased.classId != GenericArrayEmbedding.classId) return false
    val element = (erased as ConeClassLikeType).typeArguments.single()
    val componentChecked = element !is ConeStarProjection &&
            !(element.type?.isAny == true && element.type!!.canBeNull(session))
    return componentChecked && !AbstractTypeChecker.isSubtypeOf(
        session.typeContext,
        from.withNullability(false, session.typeContext),
        target.withNullability(false, session.typeContext),
    )
}

/**
 * [value], converted from [expression], where Kotlin expects [expected]: a platform-typed value reaching a type that
 * excludes null is null-checked there.
 */
fun StmtConversionContext.platformNullCheck(
    expression: FirExpression,
    value: ExpEmbedding,
    expected: ConeKotlinType,
): ExpEmbedding = if (needsPlatformNullCheck(expression, expected)) checkedCast(value, embedType(expected)) else value

/**
 * Whether [expression] is platform-typed, may be null, and reaches [expected], which excludes null. A value that reaches
 * `Unit` is discarded.
 */
fun StmtConversionContext.needsPlatformNullCheck(expression: FirExpression, expected: ConeKotlinType): Boolean {
    return expression.resolvedType.isUncheckedPlatformValueOf(expected, session)
}

/** Whether a value of this platform type may be null although [expected] excludes null. */
internal fun ConeKotlinType.isUncheckedPlatformValueOf(expected: ConeKotlinType, session: FirSession): Boolean =
    this is ConeFlexibleType && !lowerBound.isMarkedNullable && !expected.isUnit && !expected.canBeNull(session)

/** [expression] converted where Kotlin expects [expected], or where it expects any value when [expected] is null. */
fun StmtConversionContext.convertExpecting(expression: FirExpression, expected: ConeKotlinType?): ExpEmbedding {
    freezeAt(expression, expected)
    val value = convert(expression)
    return if (expected == null) value else platformNullCheck(expression, value, expected)
}

/** [condition] converted where Kotlin branches on it, which unboxes a platform-typed value. */
fun StmtConversionContext.convertCondition(condition: FirExpression): ExpEmbedding =
    convertExpecting(condition, session.builtinTypes.booleanType.coneType).withType { boolean() }

/**
 * The type Kotlin expects of each receiver and argument that this call or access passes [symbol]: the type [symbol] declares,
 * or its nullable form where [operandsWithoutNullCheck] says that Kotlin lets null through.
 */
fun FirQualifiedAccessExpression.declaredArgumentTypes(symbol: FirCallableSymbol<*>, session: FirSession): Map<FirExpression, ConeKotlinType> {
    val unchecked = operandsWithoutNullCheck(symbol, session)
    return writtenArgumentTypes(symbol).mapValues { (operand, type) ->
        if (operand in unchecked) type.withNullability(true, session.typeContext) else type
    }
}

private fun FirQualifiedAccessExpression.writtenArgumentTypes(symbol: FirCallableSymbol<*>): Map<FirExpression, ConeKotlinType> =
    buildMap {
        boundDispatchReceiver?.let { receiver -> symbol.dispatchReceiverType?.let { put(receiver, it) } }
        extensionReceiver?.let { receiver -> symbol.resolvedReceiverType?.let { put(receiver, it) } }
        (this@writtenArgumentTypes as? FirContextArgumentListOwner)?.contextArguments.orEmpty()
            .zip(symbol.contextParameterSymbols).forEach { (argument, parameter) -> put(argument, parameter.resolvedReturnType) }
        (this@writtenArgumentTypes as? FirCall)?.let { putAll(it.declaredParameterTypes()) }
    }

private val erasedCollectionMembers = setOf("contains", "remove", "indexOf", "lastIndexOf").map(Name::identifier).toSet()
private val erasedMapMembers = setOf("containsKey", "containsValue", "get", "remove").map(Name::identifier).toSet()

/**
 * The operands of this call of [symbol] that Kotlin passes on without a null check although [symbol] declares a type that
 * excludes null: the receiver of `String.plus` and of `toString` on a primitive type, which are compiled to string
 * conversions, and the argument of a collection or map member whose JVM parameter is `Object`, such as `contains`.
 */
private fun FirQualifiedAccessExpression.operandsWithoutNullCheck(symbol: FirCallableSymbol<*>, session: FirSession): List<FirExpression> {
    if (this !is FirFunctionCall || symbol !is FirNamedFunctionSymbol) return emptyList()
    val owner = symbol.dispatchReceiverType?.fullyExpandedType(session) ?: return emptyList()
    val convertsReceiver = when (symbol.name) {
        OperatorNameConventions.PLUS -> owner.classId == StandardClassIds.String
        OperatorNameConventions.TO_STRING -> symbol.valueParameterSymbols.isEmpty() && owner.classId in StandardClassIds.primitiveTypes
        else -> false
    }
    if (convertsReceiver) return listOfNotNull(boundDispatchReceiver)
    if (symbol.valueParameterSymbols.size != 1) return emptyList()
    fun ownerIs(id: ClassId) = AbstractTypeChecker.isSubtypeOf(
        session.typeContext, owner, id.constructClassLikeType(Array(if (id == StandardClassIds.Map) 2 else 1) { ConeStarProjection }),
    )
    val erasesArgument = symbol.name in erasedCollectionMembers && ownerIs(StandardClassIds.Collection) ||
            symbol.name in erasedMapMembers && ownerIs(StandardClassIds.Map)
    return if (erasesArgument) argumentList.arguments else emptyList()
}

/**
 * The type this call's callee declares for each value argument. A vararg element that is no spread has the declared element
 * type, so the elements of a `vararg xs: T` have type `T` whatever the call instantiates `T` with.
 */
fun FirCall.declaredParameterTypes(): Map<FirExpression, ConeKotlinType> = buildMap {
    resolvedArgumentMapping?.forEach { (argument, parameter) ->
        val declared = parameter.returnTypeRef.coneType
        if (argument is FirVarargArgumentsExpression) {
            val element = checkNotNull(declared.arrayElementType())
            argument.arguments.filterNot { it is FirSpreadArgumentExpression }.forEach { put(it, element) }
        } else put(argument, declared)
    }
}

/** The property access that this assignment writes to. */
internal val FirVariableAssignment.assignedAccess: FirPropertyAccessExpression
    get() = when (val target = lValue) {
        is FirPropertyAccessExpression -> target
        is FirDesugaredAssignmentValueReferenceExpression -> target.expressionRef.value as FirPropertyAccessExpression
        else -> throw SnaktInternalException(source, "Lvalue must be either property access or desugared assignment.")
    }

/**
 * Rejects [call], a call, access or assignment, when a platform-typed argument, receiver or assigned value has a
 * parameter or property whose type excludes null as [call] instantiates it, but Kotlin makes no null check: the declared
 * type admits null, as in `id<String>(s)` for `fun <T> id(x: T)`, or [declaredArgumentTypes] does, as for the receiver of
 * `s + "a"`. The value may be null although its static type says otherwise.
 */
fun StmtConversionContext.rejectUncheckedPlatformValues(call: FirStatement) {
    val symbol: FirCallableSymbol<*>
    val typeArguments: List<ConeTypeProjection>
    val written: Map<FirExpression, ConeKotlinType>
    val expected: Map<FirExpression, ConeKotlinType>
    when (call) {
        is FirDelegatedConstructorCall -> {
            symbol = call.calleeReference.toResolvedConstructorSymbol() ?: return
            typeArguments = call.constructedTypeRef.coneType.typeArguments.toList()
            written = call.declaredParameterTypes()
            expected = written
        }
        is FirQualifiedAccessExpression -> {
            symbol = call.toResolvedCallableSymbol() ?: return
            typeArguments = call.typeArguments.map { it.toConeTypeProjection() }
            written = call.writtenArgumentTypes(symbol)
            expected = call.declaredArgumentTypes(symbol, session)
        }
        is FirVariableAssignment -> {
            val target = call.assignedAccess
            symbol = target.toResolvedCallableSymbol() ?: return
            typeArguments = target.typeArguments.map { it.toConeTypeProjection() }
            written = target.writtenArgumentTypes(symbol) + (call.rValue to symbol.resolvedReturnType)
            expected = written
        }
        else -> return
    }
    val instantiation = symbol.typeParameterSymbols.zip(typeArguments)
        .mapNotNull { (parameter, argument) -> argument.type?.let { parameter to it } }
        .toMap()
    val substitutor = substitutorByMap(instantiation, session)
    for ((argument, type) in written) {
        if (needsPlatformNullCheck(argument, substitutor.substituteOrSelf(type)) && !needsPlatformNullCheck(argument, expected.getValue(argument))) {
            throw UnsupportedFeatureException(argument.source, "platform-typed value for a non-null type, which Kotlin does not check here")
        }
    }
}

/** Converts [node] without the wrapping that [StmtConversionContext.convert] adds, after rejecting its unchecked platform values. */
internal fun StmtConversionContext.convertNode(node: FirStatement): ExpEmbedding {
    executionAudit.consume(node)
    rejectUncheckedPlatformValues(node)
    return node.accept(StmtConversionVisitor, this)
}

/**
 * Rejects [result], a value that [declaration] returns or holds, when it is platform-typed and a promise of a member pair of
 * [declaration] has a type that excludes null. Kotlin makes no check there, so a caller of the overridden declaration may get null.
 */
internal fun StmtConversionContext.rejectUncheckedOverrideResult(declaration: FirBasedSymbol<*>, result: FirExpression) {
    val callable = if (declaration is FirPropertyAccessorSymbol) declaration.propertySymbol else declaration as? FirCallableSymbol<*> ?: return
    if (callable.resolvedReturnType !is ConeFlexibleType) return
    val promises = context(checkerContext) { callable.pairsAsMember() }.map { it.promiseInSupertype }
    if (promises.any { needsPlatformNullCheck(result, it.resolvedReturnType) }) {
        throw UnsupportedFeatureException(result.source, "platform-typed result of an override whose overridden declaration excludes null")
    }
}

/**
 * An operand of one call or write: [value], converted from [expression], whose null check against [deferredCheck] waits
 * until every operand is evaluated. A null check without [deferredCheck] is part of [value]. [site] is the call,
 * where the uniqueness checker may be asked what it does with the operand. Evaluating the operand, or running it before an earlier operand is last read, may assign a local when [mayAssign].
 */
data class CallOperand(
    val expression: FirExpression?,
    val value: ExpEmbedding,
    val deferredCheck: ConeKotlinType? = null,
    val site: FirElement? = null,
    val mayAssign: Boolean = value.ignoringMetaNodes() !is LambdaExp,
)

/**
 * [expression] as an operand where Kotlin expects [expected], or any value when [expected] is null. Kotlin null-checks an
 * argument or extension receiver as it is evaluated. It dereferences a dispatch receiver, for which [isDispatchReceiver]
 * holds, at the call or write, but unboxes one of a primitive type as it is evaluated.
 */
fun StmtConversionContext.operand(
    expression: FirExpression, expected: ConeKotlinType?, isDispatchReceiver: Boolean = false,
): CallOperand {
    val deferred = expected?.takeIf { isDispatchReceiver && !it.isPrimitive && needsPlatformNullCheck(expression, it) }
        ?: return CallOperand(expression, convertExpecting(expression, expected))
    freezeAt(expression, expected)
    val value = convert(expression)
    return CallOperand(expression, value, deferred.takeIf { value.type.isNullable })
}

/** [expression], a receiver or argument of [access], as an operand where the callable [access] resolves to declares its type. */
fun StmtConversionContext.operandOf(access: FirElement, expression: FirExpression): CallOperand {
    val qualified = access as? FirQualifiedAccessExpression
    val callable = qualified?.toResolvedCallableSymbol()
    val declared = callable?.let { qualified.declaredArgumentTypes(it, session)[expression] }
    val isDispatchReceiver = qualified != null && expression === qualified.boundDispatchReceiver
    return operand(expression, declared, isDispatchReceiver).copy(site = access)
}

/**
 * Whether passing [operand] needs a copy, because it reads a local `var` that one of [later] may assign. A copy
 * holds no ownership, so the assignment is rejected where the caller owns the object and does not give it up as a shared one.
 */
private fun StmtConversionContext.needsCopy(operand: CallOperand, later: List<CallOperand>): Boolean {
    val reassigned = operand.value.reassignedBy(later.filter { it.mayAssign }.map { it.value }) ?: return false
    val expression = operand.expression
    if (expression != null && operand.site?.let { checkedMode(it, expression) } != OperandMode.MayKeep && callerOwns(expression, operand.value)) {
        reportUnsupportedOwnership(expression.source, ConversionOwnershipCondition.ReassignedOperand(
            reassigned.name.sourceSpelling ?: reassigned.name.toString(),
        ))
    }
    return true
}

/**
 * An operand that [declaration] evaluates, or that is evaluated where [stored] is read when there is none. [stored] is its value
 * before the null check against [deferredCheck].
 */
internal data class BoundOperand(val declaration: Declare?, val stored: ExpEmbedding, val deferredCheck: ConeKotlinType?) {
    /** Runs checks on a stable variable at the operand's position, retaining its path for later reads. */
    fun atEvaluation(emit: (ExpEmbedding) -> Unit): BoundOperand {
        declaration?.let(emit)
        val root = stored.underlyingVariable ?: return this
        if (stored.ignoringMetaNodes() is VariableEmbedding) return this
        emit(stored)
        return BoundOperand(null, root.withType(stored.type), deferredCheck)
    }
}

/** The value of [operand] to pass on, which performs its deferred null check. */
internal fun StmtConversionContext.checkedValue(operand: BoundOperand): ExpEmbedding =
    operand.deferredCheck?.let { checkedCast(operand.stored, embedType(it)) } ?: operand.stored

/**
 * Binds [operand], which is read where a value of [type] is expected. A local `var` that holds an object is copied only when
 * [copy], or when one of the [later] operands may assign it.
 */
internal fun StmtConversionContext.bindOperand(
    operand: CallOperand,
    later: List<CallOperand> = emptyList(),
    type: TypeEmbedding = operand.value.type,
    copy: Boolean = false,
): BoundOperand {
    executionAudit.evaluate(operand.expression)
    val reassigned = needsCopy(operand, later)
    val storedType = if (operand.deferredCheck == null) type else operand.value.type
    val (declaration, usage) = argumentDeclaration(operand.value, storedType, snapshotMutableReference = copy || reassigned)
    val denotes = operand.expression?.let(::pathsDenotedBy)
    return BoundOperand(declaration?.copy(denotes = denotes), usage, operand.deferredCheck)
}

/**
 * The value of [operand] for a call or access that reads its operands in the order Kotlin evaluates them, once each. The value
 * performs the null check of the operand where it is read.
 */
internal fun StmtConversionContext.evaluateNext(operand: CallOperand): ExpEmbedding {
    executionAudit.evaluate(operand.expression)
    return checkedValue(BoundOperand(null, operand.value, operand.deferredCheck))
}

/**
 * The evaluated operands of one call or write, whose values are read only through [around]. Only the operand binders of this
 * file build one.
 */
sealed interface EvaluatedOperands {
    /** [use] of the values that pass the operands on, after the declarations that evaluate the operands. */
    fun around(use: (List<ExpEmbedding>) -> ExpEmbedding): ExpEmbedding
}

private class BoundOperands(private val declarations: List<ExpEmbedding>, private val values: List<ExpEmbedding>) : EvaluatedOperands {
    override fun around(use: (List<ExpEmbedding>) -> ExpEmbedding): ExpEmbedding =
        if (declarations.isEmpty()) use(values) else Block {
            addAll(declarations)
            add(use(values))
        }
}

/**
 * [operands], the operands of one call or write in the order Kotlin evaluates them, for a use that evaluates each value once and
 * in this order. When an operand defers its null check, [bindOperand] evaluates each operand first, and its value performs the check.
 */
fun StmtConversionContext.evaluateOperands(operands: List<CallOperand>): EvaluatedOperands {
    if (operands.any { it.deferredCheck != null }) return evaluateWith(operands) { index, operand ->
        bindOperand(operand, operands.drop(index + 1))
    }
    operands.forEach { executionAudit.evaluate(it.expression) }
    return BoundOperands(emptyList(), operands.map { it.value })
}

/**
 * Evaluates [operand] into a temporary of [type], also where it reads a variable, whose object the call may move. The
 * temporary holds no ownership unless the caller sets [Declare.targetOwned].
 */
internal fun StmtConversionContext.savedOperand(operand: CallOperand, type: TypeEmbedding = operand.value.type): Declare =
    declareAnonVar(type, evaluateNext(operand)).copy(denotes = operand.expression?.let(::pathsDenotedBy))

/** An adapter checks its target's inputs only after all the function arguments have run. */
internal fun StmtConversionContext.evaluateAdapterInputs(operands: List<CallOperand>): EvaluatedOperands {
    if (operands.size < 2) return evaluateOperands(operands)
    val snapshots = operands.map { savedOperand(it) }
    return BoundOperands(snapshots, snapshots.map { it.variable })
}

/** As [evaluateOperands], for a use that may read the values in any order and more than once. */
internal fun StmtConversionContext.evaluateInOrder(operands: List<CallOperand>): EvaluatedOperands =
    if (operands.all { it.value.isPure() }) evaluateOperands(operands)
    else evaluateWith(operands) { _, operand -> bindOperand(operand, copy = true) }

private fun StmtConversionContext.evaluateWith(
    operands: List<CallOperand>, bind: (Int, CallOperand) -> BoundOperand,
): EvaluatedOperands {
    val prelude = mutableListOf<ExpEmbedding>()
    val values = operands.mapIndexed { index, operand -> checkedValue(bind(index, operand).atEvaluation(prelude::add)) }
    return BoundOperands(prelude, values)
}

/** [read], converted from [access], with the throw of an unassigned `lateinit` property visible to an enclosing catch. */
fun StmtConversionContext.lateinitReadMayThrow(access: FirPropertyAccessExpression, read: ExpEmbedding): ExpEmbedding {
    val symbol = access.calleeReference.symbol as? FirPropertySymbol
    if (symbol?.resolvedStatus?.isLateInit != true) return read
    if (!mayThrow() && !typeResolver.sharedColumns.hasLawWrites) return read
    // A read of an unassigned `lateinit` property throws once its receiver is evaluated; a read that returns gives a
    // value of the property's type.
    val value = declareAnonVar(read.type, read)
    val typed = value.variable.withInvariants { proven = true }
    val mayExit = if (mayThrow()) NonDeterministically(exceptionalExit(KotlinCondition.ExceptionSource.THROW, throwEffect)) else CheckSharedLaws
    return blockOf(value, mayExit, typed)
}
