/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.types.carriesObject
import org.jetbrains.kotlin.formver.uniqueness.plugin.heldArraySymbol
import org.jetbrains.kotlin.formver.core.boundDispatchReceiver
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.core.contextAndExplicitArguments
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.TerminationCondition
import org.jetbrains.kotlin.formver.common.TerminationRule
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.FirLabel
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.isBoolean
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.FunctionBodyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.HandlerLabels
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.toLink
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureWithContract
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldSetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.ClassPropertyAccess
import org.jetbrains.kotlin.formver.core.embeddings.properties.AccessorCallPropertyAccess
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.NothingTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.asPropertyAccess
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.isArray
import org.jetbrains.kotlin.formver.locality.plugin.receiverTemporaryInitializer
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessState
import org.jetbrains.kotlin.formver.uniqueness.plugin.isCustom
import org.jetbrains.kotlin.formver.uniqueness.plugin.receiverRequiringModelOwnership
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveTerminalUniqueness
import org.jetbrains.kotlin.formver.readonly.plugin.isPure
import org.jetbrains.kotlin.formver.uniqueness.plugin.uncheckedModelResultUniqueness
import org.jetbrains.kotlin.formver.core.isInvariantBuilderFunctionNamed
import org.jetbrains.kotlin.formver.core.linearization.*
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.type.plugin.checkedReceiver
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode
import org.jetbrains.kotlin.utils.addIfNotNull
import org.jetbrains.kotlin.utils.addToStdlib.ifTrue
import org.jetbrains.kotlin.utils.filterIsInstanceAnd

/**
 * Interface for statement conversion.
 *
 * Naming convention:
 * - Functions that return a new `StmtConversionContext` should describe what change they make (`addResult`, `removeResult`...)
 * - Functions that take a lambda to execute should describe what extra state the lambda will have (`withResult`...)
 */
interface StmtConversionContext : MethodConversionContext {
    val whenSubject: VariableEmbedding?

    /**
     * In a safe call `callSubject?.foo()` we evaluate the call subject first to check for nullness.
     * In case it is not null, we evaluate the call to `callSubject.foo()`. Here we don't want to evaluate
     * the `callSubject` again to we store it in the `StmtConversionContext`.
     */
    val checkedSafeCallSubject: ExpEmbedding?
    val activeCatchLabels: List<HandlerLabels>

    /**
     * The throwing-condition check for an exception leaving the function, or `null` when there is no such check.
     */
    val exceptionEscape: ThrowsConditionCheck?
    val exceptionalPostconditions: Map<FirFunctionCall, ExceptionalPostcondition>

    val oldState: OldState

    /** Whether the code being converted, which can be an inlined body, is evaluated as part of a specification. */
    val inlinesIntoSpecification: Boolean
    fun <R> withExceptionEscape(escape: ThrowsConditionCheck?, action: StmtConversionContext.() -> R): R
    fun <R> withExceptionalPostconditions(
        postconditions: Map<FirFunctionCall, ExceptionalPostcondition>, action: StmtConversionContext.() -> R,
    ): R

    /**
     * Runs [action] where an operation has no exceptional exit: no enclosing `catch` receives one and none leaves the
     * function.
     */
    fun <R> withoutExceptionalExits(action: StmtConversionContext.() -> R): R
    fun <R> withOldState(state: OldState, action: StmtConversionContext.() -> R): R

    val allowsOpaqueExpression: Boolean

    /** Runs [action] on a specification expression, whose integer operations are checked. */
    fun <R> withSpecification(action: StmtConversionContext.() -> R): R

    /** The call being inserted, once its arguments are converted. Bodies inlined at it are bound there. */
    val callSite: FirElement?

    /**
     * The operands that the program writes at [callSite] for the call being inserted, in the order of the callee's formal
     * arguments, or `null` when the program does not write that call.
     */
    val writtenOperands: List<FirExpression?>?

    /** The lambda parameters whose value is an entry of a map that is owned or `@Immutable`, so that its getters are library code. */
    val libraryEntries: Set<FirValueParameterSymbol>
    fun <R> withLibraryEntry(parameter: FirValueParameterSymbol, action: StmtConversionContext.() -> R): R

    val creationPathFacts: List<ExpEmbedding>
    val creationPathAliases: Map<SymbolicName, ExpEmbedding>
    fun <R> withCreationPathFact(fact: ExpEmbedding, action: StmtConversionContext.() -> R): R

    fun continueLabelName(targetName: String? = null): SymbolicName
    fun breakLabelName(targetName: String? = null): SymbolicName

    /**
     * The head of the innermost loop, for a loop whose `continue` reaches a step before the head.
     */
    fun loopHeadLabelName(): SymbolicName

    /** The point just before the head of the innermost loop, where the loop is entered. */
    fun loopEntryLabelName(): SymbolicName
    fun addLoopName(targetName: String)
    fun convert(stmt: FirStatement): ExpEmbedding
    fun convertConstructionStorageReceiver(receiver: FirExpression): ExpEmbedding

    fun <R> withNewScope(action: StmtConversionContext.() -> R): R
    fun <R> withNoScope(action: StmtConversionContext.() -> R): R
    fun <R> withMethodCtx(factory: MethodContextFactory, action: StmtConversionContext.() -> R): R

    /** The index of the loop that an unlabelled `break` or `continue` targets. */
    val whileIndex: Int
    fun <R> withFreshWhile(label: FirLabel?, action: StmtConversionContext.() -> R): R

    /** Runs [action] with the loop of [index] as the target of an unlabelled `break` or `continue`. */
    fun <R> withLoopTarget(index: Int, action: StmtConversionContext.() -> R): R
    fun <R> withCallSite(call: FirElement, operands: List<FirExpression?>? = null, action: StmtConversionContext.() -> R): R
    fun <R> withWhenSubject(subject: VariableEmbedding?, value: ExpEmbedding? = null, action: StmtConversionContext.() -> R): R
    fun <R> withCheckedSafeCallSubject(subject: ExpEmbedding?, action: StmtConversionContext.() -> R): R
    fun <R> withActiveCatchLabels(labels: List<HandlerLabels>, action: StmtConversionContext.() -> R): R

    fun <R> withCatches(
        catches: List<FirCatch>,
        action: StmtConversionContext.(catchBlockListData: CatchBlockListData) -> R,
    ): Pair<CatchBlockListData, R>
}

internal fun StmtConversionContext.convertLocalProperty(property: FirProperty): ExpEmbedding {
    val symbol = property.symbol
    if (property.delegate != null) return declareLocalDelegate(symbol)
    if (!symbol.isLocal) throw SnaktInternalException(property.source, "Non-local property '${symbol.name}' reached local property conversion")

    // The declaration stands even when its initializer is unsupported, so later statements can use the name.
    val initializer = property.initializer?.let {
        freezeAt(it, symbol.resolvedReturnType)
        platformNullCheck(it, convertReportingUnsupported(it), symbol.resolvedReturnType)
    }
    val adapter = initializer?.ignoringMetaNodes() as? CallableReferenceValue
    if (symbol.isVal && adapter != null) {
        registerCallableReference(symbol, adapter.captured())
        return adapter.capture?.let { blockOf(it, UnitLit) } ?: UnitLit
    }
    val declaration = declareLocalProperty(symbol, initializer)
    val frame = ownershipFrame
    val declared =
        if (declaration.variable.viewSource != null || frame.analysis == null) declaration
        else declaration.copy(targetOwned = frame.ownsAfter(property, listOf(symbol)), denotes = property.initializer?.let(::pathsDenotedBy))
    if (initializer != null || declared.variable.type.pretype == NothingTypeEmbedding) return declared
    return blockOf(declared, declared.variable.withInvariants { proven = true }, UnitLit)
}

fun StmtConversionContext.declareLocalProperty(symbol: FirPropertySymbol, initializer: ExpEmbedding?): Declare {
    registerLocalProperty(symbol, initializer?.pureReadPath())
    val variable = embedLocalProperty(symbol)
    return Declare(variable, initializer?.withType(variable.type))
}

fun StmtConversionContext.declareLocalVariable(
    symbol: FirVariableSymbol<*>,
    initializer: ExpEmbedding?,
    type: TypeEmbedding = embedType(symbol.resolvedReturnType),
): Declare {
    registerLocalVariable(symbol, type)
    val variable = embedLocalVariable(symbol)
    return Declare(variable, initializer?.withType(variable.type))
}

/** A value of [type] known only through its type invariants, with shared access to it. */
fun StmtConversionContext.unconstrainedValue(type: TypeEmbedding): ExpEmbedding {
    val declaration = declareAnonVar(type, null)
    val value = declaration.variable.withInvariants {
        proven = true
    }
    return blockOf(declaration, value)
}

/** A value of [type] known only through its type invariants, owned with an unconstrained unique predicate. */
internal fun StmtConversionContext.unconstrainedOwnedValue(type: TypeEmbedding): ExpEmbedding {
    val declaration = declareAnonVar(type, null)
    val facts = declaration.variable.withInvariants { proven = true }
    return blockOf(declaration, facts, UnconstrainedOwnedValue(declaration.variable))
}

/** A named object's shared reference, or a shared value of the receiver type for an anonymous object. */
fun StmtConversionContext.objectInstance(symbol: FirClassSymbol<*>): ExpEmbedding =
    if (symbol is FirRegularClassSymbol) embedObjectInstance(symbol) else unconstrainedValue(embedType(symbol.defaultType()))

fun StmtConversionContext.declareAnonVar(type: TypeEmbedding, initializer: ExpEmbedding?): Declare {
    val variable = freshAnonVar(type)
    return Declare(variable, initializer?.withType(variable.type))
}


val FirIntersectionOverridePropertySymbol.propertyIntersections
    get() = intersections.filterIsInstanceAnd<FirPropertySymbol> { it.isVal == isVal }

/**
 * Tries to find final property symbol actually declared in some class instead of
 * (potentially) fake property symbol.
 * Note that if some property is found it is fixed since
 * 1. there can't be two non-abstract properties which don't subsume each other
 * in the hierarchy (kotlin disallows that) and final properties can't be abstract;
 * 2. final property can't subsume other final property as that means final property
 * is overridden.
 * //TODO: decide if we leave this lookup or consider it unsafe.
 */
fun FirPropertySymbol.findFinalParentProperty(): FirPropertySymbol? =
    if (this !is FirIntersectionOverridePropertySymbol)
        (isFinal && !isCustom).ifTrue { this }
    else propertyIntersections.firstNotNullOfOrNull { it.findFinalParentProperty() }


private fun StmtConversionContext.accessorArguments(
    access: FirPropertyAccessExpression, symbol: FirPropertySymbol,
    convertOperand: StmtConversionContext.(FirExpression, ConeKotlinType?) -> ExpEmbedding,
): List<ExpEmbedding> {
    check(access.contextArguments.size == symbol.contextParameterSymbols.size) {
        "Property ${symbol.callableId} takes ${symbol.contextParameterSymbols.size} context arguments, got ${access.contextArguments.size}"
    }
    return listOfNotNull(
        access.dispatchReceiver?.let { convertOperand(it, symbol.dispatchReceiverType) },
        access.extensionReceiver?.let { convertOperand(it, symbol.resolvedReceiverType) },
    ) + access.contextArguments.zip(symbol.contextParameterSymbols) { argument, parameter ->
        convertOperand(argument, parameter.resolvedReturnType)
    }
}

/** The capture or the constructor parameter that [access] stands for in the code being converted. */
private fun StmtConversionContext.substitutedAccess(access: FirPropertyAccessExpression): PropertyAccessEmbedding? =
    access.calleeReference.symbol?.let { capturedAccess(it) }
        ?: constructorParameterReadBy(access)?.let { embedParameter(it).asPropertyAccess() }

/**
 * This is a key function when looking up properties.
 * It translates a kotlin `receiver.field` expression to an `ExpEmbedding`.
 *
 * Note that in FIR this `field` may be represented as `FirIntersectionOverridePropertySymbol`
 * which is necessary when the property could hypothetically inherit from multiple sources.
 * However, we don't register such symbols in the context when traversing the class.
 * Hence, some advanced logic is needed here.
 *
 * First, we try to find an actual backing field somewhere in the parents of the field with a
 * dfs-like algorithm on `FirIntersectionOverridePropertySymbol`s (it also should be final).
 *
 * If final backing field is not found, we lazily create a getter/setter pair for this
 * `FirIntersectionOverrideProperty`.
 *
 * An explicit receiver is converted by [convertReceiver] where Kotlin expects the type the property declares for it.
 */
fun StmtConversionContext.embedPropertyAccess(
    accessExpression: FirPropertyAccessExpression,
    accessElement: FirElement = accessExpression,
    convertReceiver: StmtConversionContext.(FirExpression, ConeKotlinType?) -> ExpEmbedding = { receiver, expected ->
        evaluateNext(operand(receiver, expected))
    },
): PropertyAccessEmbedding {
    substitutedAccess(accessExpression)?.let {
        executionAudit.evaluate(accessExpression.dispatchReceiver)
        return it
    }
    return when (val calleeSymbol = accessExpression.calleeReference.symbol) {
        is FirValueParameterSymbol -> embedParameter(calleeSymbol).asPropertyAccess()
        is FirEnumEntrySymbol -> embedEnumEntry(calleeSymbol).asPropertyAccess()
        is FirPropertySymbol -> {
            val type = embedType(accessExpression.resolvedType)
            when {
                calleeSymbol.contextParameterSymbols.isNotEmpty() ||
                        accessExpression.dispatchReceiver != null && accessExpression.extensionReceiver != null -> {
                    val arguments = accessorArguments(accessExpression, calleeSymbol, convertReceiver)
                    val property = embedProperty(calleeSymbol)
                    val receivers = listOfNotNull(accessExpression.dispatchReceiver, accessExpression.extensionReceiver)
                    AccessorCallPropertyAccess(
                        arguments, property, type, calleeSymbol.accessEffect(session),
                        ownedArguments((property.getter as CustomGetter).getterMethod, accessElement, receivers + accessExpression.contextArguments),
                    )
                }

                accessExpression.dispatchReceiver != null -> {
                    val property = calleeSymbol.findFinalParentProperty()?.let {
                        embedProperty(it)
                    } ?: embedProperty(calleeSymbol)
                    val receiver = accessExpression.dispatchReceiver!!
                    val field = (property.getter as? BackingFieldGetter)?.field?.takeUnless { it.isLibraryState }
                    val constructing = constructionReceiver as? VariableEmbedding
                    val hasConstructionStorage = field != null || property.hasDefaultBehaviour && property.isVal
                    val uncast = receiver.withoutCasts()
                    val converted = if (constructing != null && hasConstructionStorage && uncast is FirThisReceiverExpression)
                        evaluateNext(CallOperand(receiver, convertConstructionStorageReceiver(receiver)))
                    else convertReceiver(receiver, calleeSymbol.dispatchReceiverType)
                    val usesConstructionStorage = hasConstructionStorage && constructionPhases?.phaseTwoBefore(accessElement) != true
                    val access = ClassPropertyAccess(
                        converted, property, type, ownsFor(accessElement, receiver, property),
                        sharedAccess(accessElement, receiver, property, calleeSymbol),
                        storedRead(accessElement, receiver, property, calleeSymbol),
                    )
                    if (constructing != null && converted.ignoringCastsAndMetaNodes() == constructing && usesConstructionStorage) {
                        object : PropertyAccessEmbedding {
                            override fun getValue(ctx: StmtConversionContext): ExpEmbedding = when {
                                field == null -> property.getter!!.getValue(converted, ctx.typeResolver, receiverOwned = true)
                                constructionShared -> access.getValue(ctx)
                                else -> PrimitiveFieldAccess(converted, field)
                            }
                            override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding =
                                constructionStore(constructing, property, value, ctx::storeUses)
                        }
                    } else access
                }

                accessExpression.extensionReceiver != null -> {
                    val property = embedProperty(calleeSymbol)
                    val receiver = accessExpression.extensionReceiver!!
                    val converted = convertReceiver(receiver, calleeSymbol.resolvedReceiverType)
                    ClassPropertyAccess(converted, property, type, ownsFor(accessElement, receiver, property),
                        sharedAccess(accessElement, receiver, property, calleeSymbol))
                }

                else -> topLevelAccess(calleeSymbol, accessExpression.source) ?: embedLocalProperty(calleeSymbol).let { variable ->
                    sharedLocalFlag(calleeSymbol)?.let { SharedLocalAccess(variable, it) } ?: variable
                }
            }.withThreadEffect(calleeSymbol, this)
        }

        is FirBackingFieldSymbol -> {
            if (calleeSymbol.propertySymbol.dispatchReceiverType == null) {
                throw UnsupportedFeatureException(accessExpression.source, "the backing field of a top-level property")
            }
            executionAudit.evaluate(accessExpression.dispatchReceiver)
            val field = embedBackingField(calleeSymbol.propertySymbol)
            val property = PropertyEmbedding(
                BackingFieldGetter(field), BackingFieldSetter(field), hasDefaultBehaviour = true,
                isUnique = field.isUnique, isVal = calleeSymbol.propertySymbol.isVal, type = field.type,
            )
            val receiver = resolveAccessorReceiver(calleeSymbol.propertySymbol)
                ?: calleeSymbol.propertySymbol.getContainingClassSymbol()?.let(::capturedAccess)?.getValue(this)
                ?: throw UnsupportedFeatureException(accessExpression.source, "`field` in a function or class nested in its accessor")
            ClassPropertyAccess(receiver, property, embedType(calleeSymbol.resolvedReturnType),
                sharedAccess = sharedBackingFieldAccess(calleeSymbol.propertySymbol, field))
        }

        is FirDelegateFieldSymbol -> delegateAccess(accessExpression, calleeSymbol)

        is FirFieldSymbol -> javaFieldAccess(accessExpression, calleeSymbol, convertReceiver)

        else ->
            error("Property access symbol $calleeSymbol has unsupported type.")
    }
}


/** Establishes laws when the construction receiver is used as a value rather than as backing storage. */
fun StmtConversionContext.establishBeforeExposure(value: ExpEmbedding): ExpEmbedding {
    val boundary = constructionBoundary ?: return value
    return if (value.ignoringCastsAndMetaNodes() == constructionReceiver) boundary.copy(result = value) else value
}

/**
 * The ownership on entry to [element] of what [expression] denotes. The checked subject of a safe call denotes what the
 * safe call's receiver does.
 */
fun StmtConversionContext.ownershipBefore(element: FirElement, expression: FirExpression): Ownership {
    val denoted = (expression as? FirCheckedSafeCallSubject)?.checkedReceiver ?: expression
    if (constructionReceiver != null) {
        val constructedPath = convert(denoted).ownedPath()
        if (constructedPath?.root == constructionReceiver) {
            if (constructionShared) return Ownership.NotOwned
            val analysis = ownershipFrame.analysis
            val path = ownershipFrame.pathOf(denoted)
            val owned = analysis == null || path == null || path.drop(1).all { analysis.declaredUniqueness(it) == Uniqueness.Unique }
            return if (owned) Ownership.Owned else Ownership.NotOwned
        }
    }
    return ownershipFrame.ownershipBefore(element, denoted)
}

/**
 * Whether [receiver] is owned at [element] in this frame. At a call or a property access of the analysed graph it is
 * owned by declaration ([FunctionUniquenessAnalysis.declaresOwnedReceiverAt]); at any other element, as [ownershipBefore]
 * says. A receiver that reads a shared capture or a released binding is not owned.
 */
fun StmtConversionContext.ownsReceiverBefore(element: FirElement, receiver: FirExpression): Boolean {
    if (!context(checkerContext) { ownershipFrame.canUseReceiverFacts(receiver) }) return false
    val analysis = ownershipFrame.analysis ?: return false
    if (analysis.accessInput(element) != null) return analysis.declaresOwnedReceiverAt(element, receiver)
    return ownershipBefore(element, receiver) == Ownership.Owned
}

/**
 * Converts [access] on the unchecked path if its external model requires a receiver that [ownsReceiverBefore] does not
 * find owned at [element]; returns `null` for any other access. The result has the ownership given by [uncheckedModelResultUniqueness], and
 * the `size` of a Collection or a Map is at least 0. An immutable receiver counts as owned. The operands
 * are used as [operandUses] says, with the modes of [unshownCalleeModes] where the checker gives none.
 */
fun StmtConversionContext.convertUnownedSpecifiedMember(
    access: FirQualifiedAccessExpression,
    element: FirElement = access,
): ExpEmbedding? {
    val callee = access.toResolvedCallableSymbol() ?: return null
    val receiver = context(checkerContext) { access.receiverRequiringModelOwnership(callee) } ?: return null
    convertImmutableMember(access, callee, receiver)?.let { return it }
    val checked = ownershipFrame.analysis?.takeIf { it.accessInput(access) != null }?.declaresOwnedReceiverAt(access, receiver)
    val uncheckedResult = context(checkerContext) { access.uncheckedModelResultUniqueness(callee) }
    val readWithoutAccessNode = checked == null && (callee.isPure(session) || element !== access) &&
            context(checkerContext) { access.resolveTerminalUniqueness() == uncheckedResult }
    if (checked == true || (readWithoutAccessNode && ownsReceiverBefore(element, receiver))) {
        if (!ownsReceiverBefore(element, receiver)) {
            throw UnsupportedFeatureException(access.source, "external model receiver ownership in this body")
        }
        return null
    }
    val member = callee.callableId?.asSingleFqName()?.asString() ?: callee.name.asString()
    reportWarning(Failure(FailureKind.UNCHECKED_LIBRARY_CALL, access.source, KotlinCondition.UncheckedLibraryCall(member)))
    val arguments = (access as? FirFunctionCall)?.contextAndExplicitArguments ?: access.contextArguments
    val expected = access.declaredArgumentTypes(callee, session)
    val operands = listOf(receiver) + arguments
    val evaluated = evaluateOperands(operands.map { operand(it, expected[it], it === access.boundDispatchReceiver) })
    val effect = access.callEffect(session)
    val isPure = callee.externalSpecificationSymbol(session).isPure(session)
    val uses = operandUses(access, operands, unshownCalleeModes(operands.size))
    val mayThrowHere = mayThrow() && (access as? FirFunctionCall)?.isExceptionFreeLibraryCall(session) != true
    return evaluated.around { values ->
        val passed = values.zip(uses, ::InvocationOperand)
        val invocation = invokeUnmodelled(
            InvocationTarget.Unmodelled(
                effect,
                mayWrite = access is FirFunctionCall && !isPure,
            ),
            passed,
            exceptionalExit(KotlinCondition.ExceptionSource.UNSPECIFIED_CALL, effect, callee)
                .takeIf { mayThrowHere },
        )
        val type = embedType(access.resolvedType)
        blockOf(
            invocation,
            when {
                uncheckedResult == Uniqueness.Unique -> unconstrainedOwnedValue(type)
                callee.name == SIZE && callee is FirPropertySymbol && isIntSized(receiver) -> nonNegativeValue(type)
                else -> unconstrainedValue(type)
            },
        )
    }
}

private val SIZE = Name.identifier("size")

/**
 * An `Int` value known only to be at least 0: the `size` of a Collection or a Map. It is a pure expression, so a
 * specification may read it.
 */
private fun StmtConversionContext.nonNegativeValue(type: TypeEmbedding): ExpEmbedding {
    val declaration = declareAnonVar(type, null)
    val value = declaration.variable
    val facts = value.withInvariants { proven = true }
    return blockOf(declaration, facts, If(OperatorExpEmbeddings.GeIntInt(value, IntLit(0)), value, IntLit(0), type))
}

/**
 * Whether [receiver] is owned for an access to [property] at [element]: the uniqueness checker finds its path `Unique`,
 * and the backing field of [property] or, for a `@Unique` `val`, the property itself is declared on the class chain of
 * the path's static type, so the path's predicate holds it. A property reached only through a cast to a subtype is
 * accessed as shared.
 */
internal fun StmtConversionContext.ownsFor(element: FirElement, receiver: FirExpression, property: PropertyEmbedding): Boolean {
    if (ownershipBefore(element, receiver) != Ownership.Owned) return false
    val step = (property.getter as? BackingFieldGetter)?.field ?: property.ownedStep ?: return true
    val uncast = receiver.withoutCasts()
    val source = (uncast as? FirQualifiedAccessExpression)?.calleeReference?.symbol
        ?.let { ownershipFrame.analysis?.borrowedSource(it) }?.lastOrNull()
    val heldType = when (source) {
        is FirVariableSymbol<*> -> source.resolvedReturnType
        is FirReceiverParameterSymbol -> source.resolvedType
        is FirClassSymbol<*> -> source.defaultType()
        else -> uncast.resolvedType
    }
    val static = embedType(heldType).pretype as? ClassTypeEmbedding ?: return true
    return typeResolver.declaresOnChain(static, step)
}

private fun FirExpression.withoutCasts(): FirExpression = when (this) {
    is FirSmartCastExpression -> originalExpression.withoutCasts()
    is FirCheckedSafeCallSubject -> checkedReceiver?.withoutCasts() ?: this
    is FirTypeOperatorCall -> when (operation) {
        FirOperation.AS, FirOperation.SAFE_AS -> argument.withoutCasts()
        else -> this
    }
    else -> this
}

/**
 * Warns at [write] when it stores through [receiver] without owning it and [receiver] reads a local initialized from
 * a constructor call. Such a local is `Shared` unless declared `@Unique`, so the write is dropped.
 */
fun StmtConversionContext.warnIfUntrackedWrite(write: FirElement, receiver: FirExpression, owned: Boolean) {
    if (!owned && receiver.readsConstructedLocal()) reportUntrackedWrite(write.source)
}

/**
 * Rejects a write through an owned receiver whose new value assigns a part of the receiver's path: the receiver is the
 * object the path denotes before the new value is evaluated, and no path denotes that object afterwards.
 */
internal fun Invocation.rejectReassignedReceiver(source: KtSourceElement?, context: StmtConversionContext) {
    if (propertyWrite()?.receiverOwned != true) return
    val written = operands.first().value.ownedPath() ?: return
    val reassigned = operands.last().value.subtree().any { node ->
        when (node) {
            is Assign -> node.lhs.name == written.root.name
            is Invocation -> node.propertyWrite()?.let { node.operands.first().value.ownedPath()?.plus(it.field) }?.let {
                it.root.name == written.root.name && written.fields.take(it.fields.size) == it.fields
            } == true
            is BindOwnedField -> false
            is FunctionCall, is RepresentationObserverCall, is InlineCall,
            is PureCallbackApplication, is LemmaCall, is OpaqueExpression, is ObjectEquality -> false
            is ForgetNode, is PlainNode -> false
        }
    }
    if (reassigned) context.reportUnsupportedOwnership(source, ConversionOwnershipCondition.ReassignedReceiver)
}

/** Warns as the other overload does, unless a column of the program holds the property that [target] writes. */
fun StmtConversionContext.warnIfUntrackedWrite(write: FirElement, receiver: FirExpression, target: InvocationTarget.PropertyWrite) {
    if (target.sharedAccess != SharedAccess.COLUMN) return warnIfUntrackedWrite(write, receiver, target.receiverOwned)
    if (receiver.readsConstructedLocal()) typeResolver.sharedColumns.recordWrite(target.field, write.source)
}

/**
 * Records a write to elements of [receiver], an array of [arrayClass]. A write to a held array of an object that the
 * function does not own goes to the column that the class laws read, and is rejected when a law that reads the array
 * cannot be checked for that object.
 */
fun StmtConversionContext.recordSharedElementWrite(
    write: FirElement, receiver: FirExpression, arrayClass: PrimitiveArrayEmbedding?, owned: Boolean,
) {
    val held = receiver.heldArraySymbol(session) as? FirPropertySymbol
        ?: return warnIfUntrackedElementWrite(write, receiver, arrayClass, owned)
    if (owned) return
    if (!context(checkerContext) { held.allowsSharedLawWrites() }) throw UnsupportedFeatureException(write.source, "See Class laws.")
    typeResolver.sharedColumns.recordHeldWrite(ElementColumn(arrayClass, held = true))
}

/** Warns as [warnIfUntrackedWrite] does about a write to elements of [receiver], an array of [arrayClass], unless these have a column. */
fun StmtConversionContext.warnIfUntrackedElementWrite(
    write: FirElement, receiver: FirExpression, arrayClass: PrimitiveArrayEmbedding?, owned: Boolean,
) {
    if (!owned && receiver.readsConstructedLocal()) typeResolver.sharedColumns.recordElementWrite(ElementColumn(arrayClass), write.source)
}

private fun FirExpression.readsConstructedLocal(): Boolean {
    val access = (this as? FirSmartCastExpression)?.originalExpression ?: this
    val symbol = (access as? FirPropertyAccessExpression)?.calleeReference?.symbol as? FirPropertySymbol ?: return false
    symbol.receiverTemporaryInitializer?.let { return it.readsConstructedLocal() }
    val initializer = symbol.resolvedInitializer as? FirFunctionCall ?: return false
    return symbol.isLocal && initializer.calleeReference.symbol is FirConstructorSymbol
}

/**
 * Whether the code being converted may run while a permission is held beyond a single expression. This holds when the
 * signature of its body carries `@Unique` or `@Borrowed`, when the uniqueness checker finds a path that is not `Shared`
 * somewhere in the body's function, and when either holds of a body that this one is inlined into. Paths below a local
 * declared in [exempt] do not count.
 */
fun StmtConversionContext.holdsOwnership(exempt: FirElement? = null): Boolean {
    if (signatureHoldsOwnership) return true
    val owned = ownershipFrame.ownedRootsOfRunningBodies
    if (exempt == null || owned.isEmpty()) return owned.isNotEmpty()
    val collector = DeclarationCollector()
    exempt.accept(collector)
    return !collector.declared.containsAll(owned)
}

/** Whether the signature of the body being converted, or of a body that it is inlined into, carries `@Unique` or `@Borrowed`. */
internal val StmtConversionContext.signatureHoldsOwnership: Boolean
    get() = ownershipFrame.runUnderOwningSignature || signature.formalArgs.any { it.isUnique || it.isBorrowed } ||
        signature.callableType.returnsUnique

private class DeclarationCollector : FirVisitorVoid() {
    val declared = mutableSetOf<FirBasedSymbol<*>>()

    override fun visitElement(element: FirElement) {
        if (element is FirDeclaration) declared.add(element.symbol)
        element.acceptChildren(this)
    }
}

/** Captures mutable value locals; reference locals retain their ownership roots unless [snapshotMutableReference] is set. */
fun StmtConversionContext.argumentDeclaration(
    arg: ExpEmbedding,
    callType: TypeEmbedding,
    snapshotMutableReference: Boolean = false,
): Pair<Declare?, ExpEmbedding> =
    when (arg.ignoringMetaNodes()) {
        is LambdaExp -> null to arg
        else -> {
            val argWithInvariants = arg.withNewTypeInvariants(callType) {
                proven = true
            }
            val variable = argWithInvariants.underlyingVariable
            val snapshotsLocal = ((variable as? FirVariableEmbedding)?.symbol as? FirPropertySymbol)?.isVar == true &&
                    (snapshotMutableReference || !variable.type.carriesObject)
            if (variable != null && !snapshotsLocal) null to argWithInvariants
            else declareAnonVar(callType, argWithInvariants).let {
                it to it.variable
            }
        }
    }

/** The local `var` read here if evaluating or running one of [later] assigns it. */
internal fun ExpEmbedding.reassignedBy(later: List<ExpEmbedding>): FirVariableEmbedding? {
    val variable = underlyingVariable as? FirVariableEmbedding ?: return null
    val assigned = later.asSequence().flatMap { it.subtree() }.any { node ->
        node.assignedVariable()?.name == variable.name || node is LambdaExp && variable.symbol in node.function.assignedLocals()
    }
    return variable.takeIf { assigned }
}

/** The state that `old` reads. */
sealed interface OldState {
    /** The value of [exp] in this state. */
    fun read(exp: ExpEmbedding): ExpEmbedding

    /** The state in which the method being converted starts. */
    data object MethodEntry : OldState {
        override fun read(exp: ExpEmbedding) = Old(exp)
    }

    /** The state in which `old` is evaluated. */
    data object Current : OldState {
        override fun read(exp: ExpEmbedding) = exp
    }

    /** The state in which an inline call enters its body, at [label]. */
    class InlineEntry(val label: SymbolicName) : OldState {
        /** Whether an expression reads this state, so that the call must place [label]. */
        var isRead: Boolean = false
            private set

        override fun read(exp: ExpEmbedding): ExpEmbedding {
            isRead = true
            return Old(exp, label)
        }
    }
}

/** The body [block] that the function or lambda [owner] contributes to an inline call. */
data class InlineBody(val owner: FirBasedSymbol<*>, val block: FirBlock)

/**
 * Inlines [inlined] at [callSite], with the parameters [paramNames] bound to [args]. [roots] are the symbols at which the
 * body's paths start for each parameter, `null` for a dispatch receiver, and [analysis] holds the uniqueness facts for
 * the body. [parentCtx] is the context the body is written in, for a lambda. The body owns nothing below [sharedRoots].
 * [checked] is the function whose preconditions the call must meet.
 */
fun StmtConversionContext.insertInlineFunctionCall(
    inlined: InlineBody,
    calleeSignature: FunctionSignature,
    paramNames: List<SubstitutedArgument>,
    roots: List<FirBasedSymbol<*>?>,
    args: List<ExpEmbedding>,
    returnTargetName: String?,
    analysis: FunctionUniquenessAnalysis?,
    parentCtx: StmtConversionContext? = null,
    sharedRoots: Set<FirBasedSymbol<*>> = emptySet(),
    checked: FirFunctionSymbol<*>? = null,
): ExpEmbedding {
    val call = callSite ?: throw SnaktInternalException(inlined.block.source, "An inline body is inserted outside a call.")
    // TODO: It seems like it may be possible to avoid creating a local here, but it is not clear how.
    val returnTarget = returnTargetProducer.getFresh(calleeSignature.callableType.returnType)
    assert(returnTarget.label != null) {
        "Return target label not found for function ${calleeSignature.callableType.name}"
    }
    val declarations = mutableListOf<Declare>()
    val bindings = mutableListOf<RootBinding>()
    val uses = callUses(args.map { inlinedArgumentMode })
    val callArgs = args.indices.map { index ->
        val formal = calleeSignature.formalArgs[index]
        val mode = bindingMode(call, formal, args[index])
        val arg = args[index]
        val from = arg.ownedPath()?.let { it.fields.lastOrNull()?.type ?: it.root.type }?.pretype as? ClassTypeEmbedding
        val to = formal.type.pretype as? ClassTypeEmbedding
        val reassigned = arg.reassignedBy(args.drop(index + 1) + args.filter { it.ignoringMetaNodes() is LambdaExp })
        if (reassigned != null && mode == BindingMode.Borrowed) reportUnsupportedOwnership(
            call.source, ConversionOwnershipCondition.ReassignedOperand(reassigned.name.sourceSpelling ?: reassigned.name.toString()),
        )
        val familyUpcast = mode == BindingMode.Borrowed && from != null && to != null && from != to && typeResolver.isFamilyView(to)
        val (declaration, usage) = if (familyUpcast) {
            val temporary = declareAnonVar(formal.type, arg).copy(targetOwned = null)
            temporary to temporary.variable
        } else inlineArgumentDeclaration(arg, calleeSignature.callableType.formalArgTypes[index], mode, reassigned != null)
        declarations.addIfNotNull(declaration?.copy(denotes = uses[index].denotes))
        if (!formal.isUnused) usage.underlyingVariable?.let { bindings.add(RootBinding(roots[index], formal, it, arg, mode, uses[index].denotes, familyUpcast)) }
        usage
    }
    val subs = paramNames.zip(callArgs).toMap()
    val frame = ownershipFrame.inlined(
        analysis, call, bindings, ownershipFrame.scopeWith(retrievePropertiesAndParameters().toList()), signatureHoldsOwnership, sharedRoots,
    )
    val methodCtxFactory = MethodContextFactory(
        calleeSignature,
        InlineParameterResolver(subs, returnTargetName, returnTarget),
        ownershipFrame = frame,
        parent = parentCtx,
    )

    val oldState = when {
        parentCtx != null -> parentCtx.oldState
        inlinesIntoSpecification -> OldState.Current
        else -> OldState.InlineEntry(inlineEntryLabelNameProducer.getFresh())
    }
    val preconditions = checked?.let { function ->
        inlinePreconditions(function, calleeSignature, subs, returnTarget, frame, oldState)
    }.orEmpty()

    return withMethodCtx(methodCtxFactory) {
        val body = executionAudit.body(inlined.owner, inlined.block) {
            withLoopTarget(parentCtx?.whileIndex ?: whileIndex) { withOldState(oldState) { convert(inlined.block) } }
        }
        val entry = (oldState as? OldState.InlineEntry)?.takeIf { parentCtx == null && it.isRead }?.let { InlineEntry(it.label) }
        InlineCall(
            bindings,
            declarations,
            FunctionExp(null, if (entry == null && preconditions.isEmpty()) body else (listOfNotNull(entry) + preconditions + body).toBlock(),
                returnTarget.label!!),
            returnTarget.variable,
            // if unit is what we return we might not guarantee it yet
            returnTarget.variable.withIsUnitInvariantIfUnit(),
            calleeSignature.callableType.returnsUnique,
        )
    }
}

/**
 * The checks that a call of the inline function [function] of signature [calleeSignature], whose parameters are bound by
 * [arguments], meets each precondition. The specification can be written in another function, whose parameters correspond
 * by position.
 */
private fun StmtConversionContext.inlinePreconditions(
    function: FirFunctionSymbol<*>,
    calleeSignature: FunctionSignature,
    arguments: Map<SubstitutedArgument, ExpEmbedding>,
    returnTarget: ReturnTarget,
    frame: OwnershipFrame,
    oldState: OldState,
): List<ExpEmbedding> {
    val specification = function.checkedSpecification(session, checkerContext) ?: return emptyList()
    val block = specification.spec.precond ?: return emptyList()
    val holder = specification.holder.symbol
    val holderArguments = arguments + buildMap {
        holder.extensionReceiverSymbol?.let { receiver ->
            function.extensionReceiverSymbol?.let { put(SubstitutedArgument.ExtensionThis(receiver), arguments.getValue(SubstitutedArgument.ExtensionThis(it))) }
        }
        holder.signatureParameterSymbols.zip(function.signatureParameterSymbols).forEach { (parameter, own) ->
            put(SubstitutedArgument.ValueParameter(parameter), arguments.getValue(SubstitutedArgument.ValueParameter(own)))
        }
    }
    val factory = MethodContextFactory(calleeSignature, InlineParameterResolver(holderArguments, labelName = null, returnTarget), frame)
    return withNoScope {
        withMethodCtx(factory) {
            withOldState(oldState) {
                collectPreconditions(function, block, block.statements.filter { it.decreasesCall() == null })
                    .withProofClause(KotlinCondition.ProofClause.PRECONDITION, function)
                    .map { InlinePrecondition(it, function) }
            }
        }
    }
}

/**
 * The temporary that stores [arg] for a parameter of type [formalType] bound in [mode], when [arg] needs a snapshot, as
 * it does when it reads a `var` that is [reassigned] before the body last reads the parameter,
 * and the expression the inlined body reads for the parameter. A temporary for a parameter that holds its argument
 * takes the predicate of a fresh value here, and that of a path on entry to the body, after the later arguments
 * ([RootBinding.takenPath]). A path is stored at its own type, so that the temporary takes its predicate whole, including
 * what belongs to a subclass of [formalType].
 */
private fun StmtConversionContext.inlineArgumentDeclaration(
    arg: ExpEmbedding,
    formalType: TypeEmbedding,
    mode: BindingMode,
    reassigned: Boolean,
): Pair<Declare?, ExpEmbedding> {
    val holds = mode != BindingMode.Released
    val isPath = arg.ownedPath() != null
    if (holds && arg.underlyingVariable == null && isPath) {
        val declaration = declareAnonVar(arg.type, arg).copy(targetOwned = null)
        return declaration to declaration.variable.withNewTypeInvariants(formalType) {
            proven = true
        }
    }
    val (declaration, usage) = argumentDeclaration(arg, formalType, snapshotMutableReference = reassigned)
    return declaration?.copy(targetOwned = true.takeIf { holds && !isPath }) to usage
}

/**
 * How [formal] holds [arg] in a body inlined at [call]: a `@Borrowed` parameter holds what the caller owns, and a
 * plain one holds nothing.
 */
private fun StmtConversionContext.bindingMode(call: FirElement, formal: VariableEmbedding, arg: ExpEmbedding) =
    when {
        formal.isUnique && formal.isBorrowed -> BindingMode.Borrowed
        formal.isUnique -> BindingMode.Consumed
        formal.isBorrowed && callerOwns(call, arg) -> BindingMode.Borrowed
        else -> BindingMode.Released
    }

/**
 * Whether the caller owns the path [arg] reads at [call], a call or an operand of one: its root is declared to own its
 * object ([OwnershipFrame.declaresOwned]), or is a local of inferred uniqueness that the flow analysis finds owned on entry
 * to [call] with nothing moved out of the path.
 */
internal fun StmtConversionContext.callerOwns(call: FirElement, arg: ExpEmbedding): Boolean {
    val path = arg.ownedPath() ?: return false
    val fields = path.fields.map { it.symbol ?: return false }
    ownershipFrame.declaresOwned(path.root)?.let { return it }
    val holes = ownershipFrame.movedBelowOwned(path.root) { it.stateBefore(call) } ?: return false
    return holes.none { hole -> fields.take(hole.size) == hole }
}

internal fun StmtConversionContext.insertQuantifierFunctionCall(
    symbol: FirValueParameterSymbol,
    block: FirBlock,
    buildEmbedding: (VariableEmbedding, List<ExpEmbedding>, List<ExpEmbedding>) -> ExpEmbedding,
): ExpEmbedding {
    val anonVar = freshAnonBuiltinVar(embedType(symbol.resolvedReturnType))
    val methodCtxFactory = MethodContextFactory(
        signature,
        InlineParameterResolver(
            substitutions = mapOf(SubstitutedArgument.ValueParameter(symbol) to anonVar),
            labelName = null,
            // TODO: ideally, there shouldn't be a return target since return is prohibited
            defaultResolvedReturnTarget = defaultResolvedReturnTarget,
        ),
        ownershipFrame = ownershipFrame,
        parent = this,
    )
    return withNoScope {
        withMethodCtx(methodCtxFactory) {
            val (invariants, triggers) = collectInvariantsAndTriggers(block)
            buildEmbedding(anonVar, invariants, triggers)
        }
    }
}


/** Converts the body of [declaration], preceded by [entry]. */
fun StmtConversionContext.convertImpureBody(
    declaration: FirFunction,
    signature: NamedFunctionSignatureWithContract,
    returnTarget: ReturnTarget,
    entry: List<ExpEmbedding> = emptyList(),
): ConvertedMethodBody? {
    val firBody = declaration.body ?: return null
    val body = executionAudit.body(declaration.symbol, firBody) {
        val exceptional = embedExceptionalPostconditions(declaration, signature, returnTarget)
        withExceptionalPostconditions(exceptional) {
            if (entry.isEmpty()) convert(firBody) else (entry + convert(firBody)).toBlock()
        }
    }
    val returnLabel = returnTarget.label ?: throw SnaktInternalException(
        declaration.source, "Return target label not found for method ${declaration.symbol}"
    )
    val bodyExp = FunctionExp(signature, body, returnLabel)
    return ConvertedMethodBody(bodyExp, returnTarget, firBody.source)
}

fun StmtConversionContext.convertPureBody(declaration: FirFunction): ExpEmbedding {
    val firBody = declaration.body ?: throw UnsupportedFeatureException(declaration.source, "`@Pure` on an abstract member of a class")
    return executionAudit.body(declaration.symbol, firBody) { convert(firBody) }
}

fun ProgramConversionContext.linearizeImpureBody(
    source: KtSourceElement?,
    converted: ConvertedMethodBody,
    tracksOwnership: Boolean,
    termination: MethodTermination? = null,
): FunctionBodyEmbedding {
    val seqnBuilder = SeqnBuilder(source)
    val foldState = if (tracksOwnership) FoldState(typeResolver) else null
    val bodyExp = converted.bodyExp
    val postconditions = bodyExp.signature?.postconditions.orEmpty().filter { it.userPostconditionRole != null }
    val returnSites = if (postconditions.isEmpty()) null else ReturnSites.of(bodyExp.body, bodyExp.returnLabel,
        converted.bodySource ?: source) { freshAnonBuiltinVar(buildType { int() }).name }
    val entry = Linearizer(SharedLinearizationState(anonVarProducer, returnSites, termination), seqnBuilder, source, typeResolver, foldState)
    val allowedChanges = bodyExp.signature?.let { typeResolver.changes[it.name] }?.objects(typeResolver)?.map { entry.saved(it.value) }
    if (allowedChanges != null) typeResolver.changes.checked = true
    val linearizer = entry.copy(allowedChanges = allowedChanges)
    returnSites?.declare(linearizer)
    bodyExp.toLinearizable(source).toViperUnusedResult(linearizer)
    // note: we must guarantee somewhere that returned value is Unit
    // as we may not encounter any `return` statement in the body
    converted.returnTarget.variable.withIsUnitInvariantIfUnit()
        .toLinearizable(source).toViperUnusedResult(linearizer)
    converted.exitChecks.forEach { it.toLinearizable(source).toViperUnusedResult(linearizer) }
    linearizer.checkSharedLaws()
    bodyExp.signature?.takeUnless { it.callableType.returnsUnique }?.let { linearizer.publish(it.returns.toLocalVarUse(), it.returns.type) }
    returnSites?.assertPostconditions(postconditions, typeResolver, linearizer)
    return FunctionBodyEmbedding(seqnBuilder.block, returnSites)
}

fun ProgramConversionContext.linearizePureBody(
    signature: CompleteFunctionSignature,
    body: ExpEmbedding,
): Exp {
    val source = signature.declarationSource
    val pureFunBodyLinearizer = PureFunBodyLinearizer(
        source,
        SharedLinearizationState(anonVarProducer),
        SsaConverter(source),
        typeResolver,
        parameterPictures = typeResolver.pictures.variablesOf(signature),
        fixedLocals = if (typeResolver.pictures.parametersOf(signature).isEmpty()) emptySet() else body.fixedLocals().keys,
    )
    body.toLinearizable(source).toViperUnusedResult(pureFunBodyLinearizer)
    return pureFunBodyLinearizer.constructExpression()
}

private fun FirStatement.requireInvariant() {
    if (this !is FirExpression || !resolvedType.isBoolean) {
        throw UnsupportedFeatureException(source, "Every statement in invariant block must be a pure boolean invariant.")
    }
}

data class InvariantsAndTriggers(
    val invariants: List<ExpEmbedding>,
    val triggers: List<ExpEmbedding>
)

private fun FirBlock.isEmptyLambdaBody(): Boolean {
    if (statements.isEmpty()) return false
    return (statements.size == 1 && (statements.first() as? FirReturnExpression)?.result?.resolvedType?.isUnit ?: false)
}

/** Converts [statements], by default all of [block]'s, as invariants. */
fun StmtConversionContext.collectInvariants(block: FirBlock, statements: List<FirStatement> = block.statements): List<ExpEmbedding> =
    withSpecification { convertInvariants(block, statements) }

private fun StmtConversionContext.convertInvariants(block: FirBlock, statements: List<FirStatement>) = buildList {
    if (block.isEmptyLambdaBody()) {
        return@buildList
    }
    if (statements.any { it is org.jetbrains.kotlin.fir.declarations.FirProperty }) {
        val converted = statements.map { stmt ->
            if (stmt is org.jetbrains.kotlin.fir.declarations.FirProperty && ownershipFrame.analysis?.borrowedSource(stmt.symbol) != null)
                convert(stmt)
            else {
                stmt.requireInvariant()
                convert(stmt).withPosition(stmt.source)
            }
        }
        val expression = converted.dropLast(1).asReversed().fold(converted.last()) { tail, head ->
            if (head.ignoringMetaNodes() is Declare) blockOf(head, tail) else OperatorExpEmbeddings.And(head, tail)
        }
        add(expression)
    } else statements.forEach { stmt ->
        stmt.requireInvariant()
        add(convertNode(stmt).withPosition(stmt.source))
    }
}

/**
 * Attempts to extract trigger expressions from a triggers() function call.
 * Returns the list of trigger expressions if this is a triggers() call, or null otherwise.
 */
private fun StmtConversionContext.tryExtractTriggers(stmt: FirStatement): List<ExpEmbedding>? {
    if (stmt !is FirFunctionCall) return null

    val symbol = stmt.toResolvedCallableSymbol() as? FirFunctionSymbol<*>
    if (symbol?.isInvariantBuilderFunctionNamed("triggers") != true) return null

    val varargs = stmt.arguments.firstOrNull() as? FirVarargArgumentsExpression
        ?: throw IllegalArgumentException("triggers() function must have a single varargs parameter.")

    // TODO: check whether trigger is valid in Viper.
    return varargs.arguments.map { expr ->
        convertNode(expr)
    }
}

fun StmtConversionContext.collectInvariantsAndTriggers(block: FirBlock): InvariantsAndTriggers =
    withSpecification { convertInvariantsAndTriggers(block) }

private fun StmtConversionContext.convertInvariantsAndTriggers(block: FirBlock): InvariantsAndTriggers {
    val invariants = mutableListOf<ExpEmbedding>()
    val triggers = mutableListOf<ExpEmbedding>()

    block.statements.forEach { stmt ->
        val extractedTriggers = tryExtractTriggers(stmt)
        if (extractedTriggers != null) {
            for (trigger in extractedTriggers) triggers.add(trigger)
            return@forEach
        }

        // Otherwise, treat as invariant
        stmt.requireInvariant()
        invariants.add(convertNode(stmt).withPosition(stmt.source))
    }

    return InvariantsAndTriggers(invariants, triggers)
}

/**
 * Converts [stmt], reporting an unsupported construct in it and standing in a placeholder,
 * so that the rest of the function still converts and reports its own errors.
 */
fun StmtConversionContext.convertReportingUnsupported(stmt: FirStatement): ExpEmbedding =
    try {
        convert(stmt)
    } catch (e: UnsupportedFeatureException) {
        if (typeResolver.classLawExpansion != null) throw e
        reportUnsupportedFeature(e.source ?: stmt.source, e.message, e.reason)
        UnsupportedPlaceholder.withPosition(stmt.source)
    }

/**
 * Leaves by an exception, which may be caught by any enclosing catch of this function, whatever its declared type,
 * or leave the function, in which case normal postconditions do not apply. [source] is what raises the exception, and
 * [callee] the called declaration that raises it, when a call does; a bound external specification model stands for the
 * declaration it is bound to. [effect] is that of the operation up to the point where it raises the exception.
 */
fun StmtConversionContext.exceptionalExit(
    source: KotlinCondition.ExceptionSource, effect: Effect, callee: FirCallableSymbol<*>? = null,
    thrown: Pair<ClassId, VariableEmbedding>? = null,
): ExpEmbedding = Block {
    add(if (effect.keepsSharedState) CheckSharedLaws else ForgetSharedState)
    activeCatchLabels.forEach { add(NonDeterministically(Goto(it.exception.toLink()))) }
    exceptionEscape?.let { add(it.at(source, callee?.let { session.externalSpecifications?.boundTarget(it) ?: it })) }
    if (exceptionalPostconditions.isNotEmpty()) {
        if (thrown == null) add(Assert(BooleanLit(false), SourceRole.Proof(KotlinCondition.ProofClause.UNKNOWN_EXCEPTION_CLASS)))
        else exceptionalPostconditions.values.filter { it.exceptionClass == thrown.first }.forEach { clause ->
            addAll(clause.checks(thrown.second))
        }
    }
    add(Unreachable)
}

/**
 * Leaves by resource exhaustion, such as the `OutOfMemoryError` of a String longer than `Int.MAX_VALUE`: any enclosing
 * catch of this function may receive it. Its escape from the function is outside the verification claim
 * (SPECIFICATIONS.md, "Exceptions boundary"), so no `throwsOnlyIf` condition is checked there, nor after a `finally`
 * block that it runs on the way.
 */
fun StmtConversionContext.resourceExhaustionExit(): ExpEmbedding = Block {
    activeCatchLabels.forEach { add(NonDeterministically(Goto(it.exhaustion.toLink()))) }
    add(Unreachable)
}

/**
 * Rethrows, after a `finally` block, an exception raised in its `try`. An exception-free function checks no escape
 * here: its condition is the constant `false`, so the exit that raised the exception already failed its check.
 */
fun StmtConversionContext.finallyRethrow(): ExpEmbedding = Block {
    activeCatchLabels.forEach { add(NonDeterministically(Goto(it.exception.toLink()))) }
    exceptionEscape?.takeUnless { it.exceptionFree }?.let { add(it.at(KotlinCondition.ExceptionSource.THROW)) }
    add(Unreachable)
}

/**
 * Whether conversion models the exceptional exits of operations that may throw: inside a `try`, and everywhere in a
 * function with a throwing condition or exceptional postconditions.
 */
fun StmtConversionContext.mayThrow(): Boolean =
    activeCatchLabels.isNotEmpty() || exceptionEscape != null || exceptionalPostconditions.isNotEmpty()

/**
 * A loop whose head carries the proven invariants of the variables in scope, including those of the calls that run an
 * inlined body, then [boundInvariants], then the user's [userInvariants], then the [callerInvariants], then the
 * invariants of the paths retained by inlined calls in progress, as [loopOverUsedRoots] builds it. A `decreases` call
 * among [userInvariants] gives the loop's variant; a loop of a termination-checked function needs one unless [boundInvariants] bound it. [condition]
 * is converted after the variables in scope are taken, so the temporaries it declares carry no invariant at the head.
 * The body is converted in the loop's own context and receives the converted condition; [headLabelName] names the
 * head there. [exitGuard] is the [While]'s.
 */
fun StmtConversionContext.convertLoop(
    loop: FirLoop,
    condition: StmtConversionContext.() -> ExpEmbedding,
    userInvariants: FirBlock?,
    boundInvariants: List<ExpEmbedding> = emptyList(),
    headLabelName: StmtConversionContext.() -> SymbolicName = { continueLabelName() },
    exitGuard: ExpEmbedding? = null,
    prefix: Pair<FirValueParameterSymbol, VariableEmbedding>? = null,
    body: StmtConversionContext.(condition: ExpEmbedding) -> ExpEmbedding,
): ExpEmbedding {
    val inScope = ownershipFrame.scopeWith(retrievePropertiesAndParameters().toList())
    val ran: LambdasWithInvariants = linkedMapOf()
    val convertedCondition = insideLoop(ran) { condition() }
    val typeInvariants = inScope.flatMap { it.provenInvariants() }
    val (variantCalls, invariantStatements) = userInvariants?.statements.orEmpty().partition { it.decreasesCall() != null }
    val (invariants, variant) = withLoopPrefix(prefix) {
        val clauses = userInvariants?.let {
            withScopeImpl(ScopeIndex.NoScope) { collectInvariants(it, invariantStatements) }
        }.orEmpty()
        val measure = withScopeImpl(ScopeIndex.NoScope) {
            loopVariant(loop, variantCalls.mapNotNull { it.decreasesCall() }, boundInvariants.isNotEmpty())
        }
        (boundInvariants + clauses) to measure
    }
    val headShapes = ownedShapes({ it.stateAtLoopHead(loop) }, inScope)
    val exitShapes = ownedShapes({ it.stateAfter(loop) }, inScope)
    return withFreshWhile(loop.label) {
        val convertedBody = insideLoop(ran) { body(convertedCondition) }
        loopOverUsedRoots(
            convertedCondition, convertedBody, headLabelName(), typeInvariants, invariants + callerInvariants(ran),
            headShapes, exitShapes, exitGuard, variant,
        )
    }
}

/** A `while` or a desugared `for` loop, whose invariants are evaluated before the loop condition. */
fun StmtConversionContext.convertWhileLoop(whileLoop: FirWhileLoop): ExpEmbedding {
    val statements = whileLoop.block.statements
    val condition = whileLoop.condition as? FirFunctionCall
    val invariants = if (condition != null && isSharedIteratorStep(condition)) {
        val loopBody = statements.drop(1)
        val userBody = (loopBody.singleOrNull() as? FirBlock)?.statements ?: loopBody
        extractLoopInvariants(userBody)?.also { invariants ->
            (statements.firstOrNull() as? FirProperty)?.symbol?.let { invariants.rejectLoopElementReads(it) }
        }
    } else extractLoopInvariants(statements)
    return convertLoop(whileLoop, { convertCondition(whileLoop.condition) }, invariants) {
        withCreationPathFact(it) { convert(whileLoop.block) }
    }
}

internal fun FirBlock.rejectLoopElementReads(elementSymbol: FirPropertySymbol) {
    accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            if (element is FirQualifiedAccessExpression && element.calleeReference.symbol == elementSymbol) {
                throw UnsupportedFeatureException(element.source, "reference to the iterator element in a loop invariant")
            }
            element.acceptChildren(this)
        }
    })
}

private fun StmtConversionContext.loopVariant(loop: FirLoop, calls: List<FirFunctionCall>, bounded: Boolean): LoopVariant? {
    fun report(kind: FailureKind, source: KtSourceElement?, rule: TerminationRule) =
        reportTerminationFailure(Failure(kind, source, TerminationCondition(rule)))
    if (calls.size > 1) return null.also { report(FailureKind.INVALID_TERMINATION_MEASURE, calls[1].source, TerminationRule.DUPLICATE) }
    val call = calls.singleOrNull() ?: return null.also {
        if (checksTermination && !bounded) report(FailureKind.MISSING_TERMINATION_MEASURE, loop.source, TerminationRule.MISSING_VARIANT)
    }
    return typeResolver.convertMeasure(call, this, intOnly = true) { source, rule ->
        report(FailureKind.INVALID_TERMINATION_MEASURE, source, rule)
    }?.parts?.map { it.measure }?.let { measures ->
        LoopVariant(measures, measures.map { anonBuiltinVarProducer.getFresh(buildType { int() }) }, loop.source)
    }
}

/**
 * A loop that holds only the owned roots it uses: those that [condition], [body] or [invariants] name. [headShapes]
 * are the shapes at the head of the roots in scope that are owned there, and [exitShapes] those after the loop. The
 * roots the loop does not use are left out of its invariant, so Viper keeps their permissions and the values below
 * them across the loop. [typeInvariants] are facts about the types of variables; they need no permission and are not
 * uses. For each path retained by an inlined call in progress whose root the loop uses, an invariant says that the
 * path still reads its temporary. [exitGuard] and [variant] are the [While]'s; the variant is a use too. The held
 * non-nullable arrays that [condition] and [body] only read keep their contents across the loop.
 */
fun StmtConversionContext.loopOverUsedRoots(
    condition: ExpEmbedding,
    body: ExpEmbedding,
    headLabelName: SymbolicName,
    typeInvariants: List<ExpEmbedding>,
    invariants: List<ExpEmbedding>,
    headShapes: List<OwnedShape>,
    exitShapes: List<OwnedShape>,
    exitGuard: ExpEmbedding? = null,
    variant: LoopVariant? = null,
): While {
    val used = (listOf(condition, body) + invariants + variant?.measures.orEmpty()).flatMapTo(mutableSetOf()) { it.usedVariableNames() }
    val (held, framed) = headShapes.partition { it.root.name in used }
    val unchanged = held.map { it.root }.filter { root ->
        !root.type.isNullable && root.type.isArray && condition.onlyReads(root.name) && body.onlyReads(root.name)
    }
    return While(
        condition,
        body,
        breakLabelName(),
        headLabelName,
        typeInvariants + invariants + retainedPathInvariants(used),
        held,
        framed,
        exitShapes.filter { it.root.name in used },
        exitGuard,
        variant,
        loopEntryLabelName().takeIf { unchanged.isNotEmpty() },
        unchanged,
    )
}

/**
 * Whether this expression uses the variable [root] only as the array that an element or length read, or a pure function
 * call, reads.
 */
private fun ExpEmbedding.onlyReads(root: SymbolicName): Boolean {
    if (this is VariableEmbedding) return name != root
    val reads: List<ExpEmbedding> = when (this) {
        is PrimitiveArrayGet -> listOf(array)
        is PrimitiveArraySize -> listOf(array)
        is GenericArrayGet -> listOf(array)
        is ArrayIndexOf -> listOf(array)
        is GenericArraySize -> listOf(array)
        is FunctionCall -> args
        else -> emptyList()
    }
    val inhaled = if (this is InhaleInvariants) sequenceOf(exp) else emptySequence()
    return (inhaled + children()).all { child ->
        reads.any { it === child } && (child.ignoringCastsAndMetaNodes() as? VariableEmbedding)?.name == root ||
            child.onlyReads(root)
    }
}

/**
 * That each path retained by an inlined call in progress whose root is in [used] still reads the temporary holding
 * it. The loop holds the permission to the path's last field, so without this the field's value is unknown after the
 * loop, and the temporary's predicate could not be handed back to the path.
 */
private fun StmtConversionContext.retainedPathInvariants(used: Set<SymbolicName>): List<ExpEmbedding> =
    ownershipFrame.activeBindings.mapNotNull { binding ->
        val path = binding.retainedPath?.takeIf { it.root.name in used } ?: return@mapNotNull null
        EqCmp(path.fields.fold(path.root as ExpEmbedding) { receiver, step -> step.valueOf(receiver) }, binding.variable)
    }.toList()

/**
 * The shapes of the variables among [roots], and of the variables in scope at the calls that run this body, that are
 * owned at the point [point] gives, with a hole at each path below them that is `Moved` there. See
 * [OwnershipFrame.movedBelowOwned] for which frame answers for a variable.
 *
 * A moved path that does not run through tracked `@Unique` properties alone is left out: the fold state tracks no
 * move of it either, so the root's predicate is not opened for it.
 */
fun StmtConversionContext.ownedShapes(
    point: (FunctionUniquenessAnalysis) -> UniquenessState,
    roots: List<VariableEmbedding>,
): List<OwnedShape> = ownershipFrame.scopeWith(roots).mapNotNull { root ->
    val moved = ownershipFrame.movedBelowOwned(root, point) ?: return@mapNotNull null
    OwnedShape(root, moved.mapNotNull { path ->
        path.map { symbol ->
            val property = symbol as? FirPropertySymbol ?: return@mapNotNull null
            embedProperty(property).ownedStep ?: return@mapNotNull null
        }
    })
} + ownershipFrame.storageShapes(point) + listOfNotNull((constructionReceiver as? VariableEmbedding)?.let { receiver ->
    OwnedShape(receiver).takeUnless { ownershipFrame.storageShapes(point).any { it.root == receiver } }
})
