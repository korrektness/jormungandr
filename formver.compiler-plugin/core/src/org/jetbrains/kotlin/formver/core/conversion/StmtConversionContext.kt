/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.types.carriesObject
import org.jetbrains.kotlin.formver.uniqueness.plugin.heldArraySymbol
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.FirLabel
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.isBoolean
import org.jetbrains.kotlin.fir.types.isUnit
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.FunctionBodyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.HandlerLabels
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.toLink
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureWithContract
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.NothingTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.locality.plugin.receiverTemporaryInitializer
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.core.isInvariantBuilderFunctionNamed
import org.jetbrains.kotlin.formver.core.linearization.*
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.type.plugin.checkedReceiver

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

internal fun FirExpression.withoutCasts(): FirExpression = when (this) {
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
