/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.formver.core.names.*
import org.jetbrains.kotlin.fir.resolve.dfa.controlFlowGraph
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.erasedCastTarget
import org.jetbrains.kotlin.formver.uniqueness.plugin.extendsLocalFlow
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirFunctionConversionKind
import org.jetbrains.kotlin.fir.expressions.FirFunctionTypeConversionExpression
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.FirVariableAssignment
import org.jetbrains.kotlin.fir.expressions.calleeReference
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.builtins.StandardNames
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirValueParameter
import org.jetbrains.kotlin.fir.declarations.InlineStatus
import org.jetbrains.kotlin.fir.expressions.FirStatement
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.isNothing
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.Declare
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.If
import org.jetbrains.kotlin.formver.core.embeddings.expression.LambdaExp
import org.jetbrains.kotlin.formver.core.embeddings.expression.InhaleDirect
import org.jetbrains.kotlin.formver.core.embeddings.expression.Is
import org.jetbrains.kotlin.formver.core.embeddings.expression.UnitLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.BooleanLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.expression.withType
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.uniqueness.attribute.uniquenessAttribute
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis

/**
 * Whether Kotlin may keep this lambda as a value: neither a calls-in-place contract nor inlining runs it during the
 * call it is passed to.
 */
val FirAnonymousFunction.mayEscape: Boolean
    get() = invocationKind == null && inlineStatus != InlineStatus.Inline

/** The locals and parameters declared outside this lambda that its body references, assignment targets included. */
val FirAnonymousFunction.capturedLocals: Set<FirVariableSymbol<*>>
    get() {
        val collector = CapturedLocalsCollector()
        accept(collector)
        return collector.referenced - collector.declared
    }

private class CapturedLocalsCollector : FirVisitorVoid() {
    val referenced = linkedSetOf<FirVariableSymbol<*>>()
    val declared = mutableSetOf<FirVariableSymbol<*>>()

    override fun visitElement(element: FirElement) {
        when (element) {
            is FirProperty -> declared.add(element.symbol)
            is FirValueParameter -> declared.add(element.symbol)
            is FirQualifiedAccessExpression -> when (val symbol = element.calleeReference.symbol) {
                is FirPropertySymbol -> if (symbol.isLocal) referenced.add(symbol)
                is FirValueParameterSymbol -> referenced.add(symbol)
                else -> {}
            }
        }
        element.acceptChildren(this)
    }
}

/** The local `var`s that code anywhere in [this], nested declarations included, assigns. */
internal fun FirElement.assignedLocals(): Set<FirPropertySymbol> {
    val assigned = mutableSetOf<FirPropertySymbol>()
    accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            if (element is FirVariableAssignment) {
                (element.calleeReference?.symbol as? FirPropertySymbol)?.takeIf { it.isLocal }?.let { assigned.add(it) }
            }
            element.acceptChildren(this)
        }
    })
    return assigned
}

/** The local `var`s declared outside this lambda that its body assigns. */
val FirAnonymousFunction.writtenCapturedVars: List<FirPropertySymbol>
    get() = assignedLocals().let { assigned -> capturedLocals.filterIsInstance<FirPropertySymbol>().filter { it.isVar && it in assigned } }

/** The local `var`s declared outside this local function or class that its code assigns. */
internal fun FirDeclaration.writtenCapturedVars(): List<FirPropertySymbol> {
    val assigned = assignedLocals()
    return capturedLocals().filterIsInstance<FirPropertySymbol>().filter { it.isVar && it in assigned }
}

/**
 * Collects the local `var`s assigned by lambdas that may escape and by local functions and classes. A lambda argument of a call that the conversion runs
 * in place, a specification or an array initializer, does not escape as a lambda value. Nor does a lambda that
 * [isLifted] finds lifted to a class with explicit capture storage.
 */
private class EscapingCaptureCollector(private val isLifted: (FirExpression) -> Boolean) : FirVisitorVoid() {
    val captured = mutableSetOf<FirPropertySymbol>()
    private val ranInPlace = mutableSetOf<FirAnonymousFunction>()

    override fun visitElement(element: FirElement) {
        when (element) {
            is FirFunctionCall ->
                if (element.runsLambdaArguments || isLifted(element)) element.arguments.forEach(::markRanInPlace)
            is FirFunctionTypeConversionExpression ->
                if (element.kind == FirFunctionConversionKind.Sam && isLifted(element)) markRanInPlace(element.expression)
            is FirAnonymousFunction ->
                if (element !in ranInPlace && element.mayEscape) captured.addAll(element.writtenCapturedVars)
            is FirNamedFunction, is FirRegularClass ->
                captured.addAll((element as FirDeclaration).writtenCapturedVars())
            else -> {}
        }
        element.acceptChildren(this)
    }

    private fun markRanInPlace(argument: FirExpression) {
        (argument.unwrapArgument() as? FirAnonymousFunctionExpression)?.let { ranInPlace.add(it.anonymousFunction) }
    }
}

internal val FirFunctionCall.runsLambdaArguments: Boolean
    get() {
        val symbol = calleeReference.symbol as? FirCallableSymbol<*> ?: return false
        val id = symbol.callableId ?: return false
        return id.packageName == formverPluginPackage ||
                symbol is FirConstructorSymbol && id.packageName == StandardNames.BUILT_INS_PACKAGE_FQ_NAME &&
                id.className?.asString()?.endsWith("Array") == true
    }

internal val formverPluginPackage = FqName("org.jetbrains.kotlin.formver.plugin")

/**
 * The local `var`s declared directly among these statements that a lambda in them that may escape, or a local function
 * or class in them, assigns.
 */
private fun List<FirStatement>.varsWrittenByEscapingCode(isLifted: (FirExpression) -> Boolean): List<FirPropertySymbol> {
    val vars = filterIsInstance<FirProperty>().filter { it.isVar }.map { it.symbol }
    if (vars.isEmpty()) return emptyList()
    val collector = EscapingCaptureCollector(isLifted)
    forEach { it.accept(collector) }
    return vars.filter { it in collector.captured }
}

internal fun FirAnonymousFunction.rejectDelegatedCaptures(captured: Collection<FirVariableSymbol<*>>) {
    val delegated = captured.firstOrNull { it is FirPropertySymbol && it.hasDelegate }
    if (delegated != null) throw UnsupportedFeatureException(source, "a lambda capturing delegated local '${delegated.name}'")
}

/**
 * Embeds the lambda [function] as a [LambdaExp], with the flags and roots it shares if created as a value. With
 * [runsInPlace], the conversion inserts its body where the call that receives the value runs it.
 */
fun StmtConversionContext.convertLambda(
    function: FirAnonymousFunction, samType: TypeEmbedding? = null, savedReceiver: VariableEmbedding? = null,
    runsInPlace: Boolean = false,
): LambdaExp {
    val (signature, _) = function.symbol.toFunctionSignature()
    val captured = function.capturedLocals.filter { capturedAccess(it) == null }
    function.rejectDelegatedCaptures(captured)
    val vars = function.writtenCapturedVars.filter { capturedAccess(it) == null }
    val roots = linkedMapOf<FirBasedSymbol<*>, ExpEmbedding>()
    if (savedReceiver == null) captured.associateWithTo(roots) { embedLocalSymbol(it) }
    else {
        val receiver = captured.singleOrNull()
            ?: throw SnaktInternalException(function.source, "Bound reference adapter has ${captured.size} captured variables")
        roots[receiver] = savedReceiver
    }
    if (samType != null) {
        function.receiverReads(ReceiverReadPolicy.Enclosing).forEach { (symbol, receiver) ->
            if (capturedAccess(symbol) == null) roots[symbol] = convert(receiver)
        }
    }
    return LambdaExp(signature, function, this, function.symbol.label?.name, vars.associateWith { sharedLocalFlag(it) }, roots, openLoopCount, samType, runsInPlace)
}

/**
 * Converts [statements] with [convertStatement], after declaring, for each local `var` among them that a lambda value
 * or a local function or class may assign, a flag that is false until such a lambda or declaration is created. A read of
 * the `var` gives an arbitrary value once its flag holds.
 */
fun StmtConversionContext.convertStatements(
    statements: List<FirStatement>,
    convertStatement: StmtConversionContext.(FirStatement) -> ExpEmbedding = { convertReportingUnsupported(it) },
): ExpEmbedding {
    val flags = statements.varsWrittenByEscapingCode { liftedLambda(it) != null }.map { symbol ->
        declareAnonVar(buildType { boolean() }, BooleanLit(false)).also { registerSharedLocalFlag(symbol, it.variable) }
    }
    return (flags + statements.map { convertStatement(it) }).toBlock()
}

/** A local `var` that a lambda value may assign: its holder may write it whenever [flag] holds. */
class SharedLocalAccess(private val variable: VariableEmbedding, private val flag: VariableEmbedding) :
    PropertyAccessEmbedding {
    override fun getValue(ctx: StmtConversionContext): ExpEmbedding =
        If(flag, ctx.unconstrainedValue(variable.type), variable, variable.type)

    override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding = variable.setValue(value, ctx)
}

/**
 * A local `var` as the body of a lambda value or local declaration that captures it sees it: each read is arbitrary,
 * and a write goes to [sink], which no read sees. [sink] is declared by the body's entry.
 */
class DetachedVarAccess(private val sink: VariableEmbedding) : PropertyAccessEmbedding {
    override fun getValue(ctx: StmtConversionContext): ExpEmbedding = ctx.unconstrainedValue(sink.type)

    override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding = blockOf(sink.setValue(value, ctx), UnitLit)
}

/**
 * A read that Kotlin smart-casts to [type] of the local `var` [access], which is shared or captured detached: an
 * arbitrary value of [type] for a [DetachedVarAccess] and whenever the sharing flag of the `var` holds, and [tracked]
 * while that flag is false. `null` when [access] is not a local `var`, or is neither detached nor has a sharing flag.
 */
fun StmtConversionContext.smartCastSharedRead(
    access: FirPropertyAccessExpression, type: ConeKotlinType, tracked: () -> ExpEmbedding,
): ExpEmbedding? {
    val symbol = access.calleeReference.symbol as? FirPropertySymbol ?: return null
    if (!symbol.isLocal || !symbol.isVar) return null
    val castType = embedType(type)
    fun arbitrary() = unconstrainedValue(embedType(type.erasedCastTarget(session))).withType(castType)
    if (capturedAccess(symbol) is DetachedVarAccess) return arbitrary()
    val flag = sharedLocalFlag(symbol) ?: return null
    return If(flag, arbitrary(), tracked(), castType)
}

/** The literal and reference sites whose callback bodies this function's checker can schedule. */
fun FirFunction.writtenLambdas(): WrittenLambdaBodies = listOf(this).writtenLambdas()

/** The literal and reference sites in these elements. */
fun List<FirElement>.writtenLambdas(): WrittenLambdaBodies = WrittenLambdaBodies().also { sites -> forEach { it.accept(sites) } }

class WrittenLambdaBodies : FirVisitorVoid() {
    private val lambdas = linkedSetOf<FirAnonymousFunction>()
    private val references = mutableSetOf<FirCallableReferenceAccess>()
    private val adapters = mutableMapOf<FirCallableReferenceAccess, FirAnonymousFunction>()

    operator fun contains(function: FirAnonymousFunction): Boolean = function in lambdas || isAdapter(function)

    fun isAdapter(function: FirAnonymousFunction): Boolean = function in adapters.values

    fun adapter(site: FirCallableReferenceAccess, body: () -> FirAnonymousFunction): FirAnonymousFunction? =
        if (site in references) adapters.getOrPut(site, body) else null

    override fun visitElement(element: FirElement) {
        if (element is FirAnonymousFunction) lambdas.add(element)
        if (element is FirCallableReferenceAccess) references.add(element)
        element.acceptChildren(this)
    }
}

/**
 * The method that verifies the body of this lambda value, named [name]. Each captured `val`, parameter or receiver is
 * a shared value of its type, and it and the member paths below it have the types Kotlin knows on entry
 * ([captureTypesOnEntry]). Each captured local `var` gives an arbitrary value at each read, and its writes are lost.
 */
context(converter: ProgramConversionContext)
private fun FirAnonymousFunction.valueMethod(
    name: ScopedName, analysis: FunctionUniquenessAnalysis?,
): LambdaValueMethod {
    val isReferenceAdapter = converter.schedulableBodies?.isAdapter(this) == true
    val (signature, target) = symbol.toFunctionSignature().toNamedSignature(name).toNonInlineSignature(null)
        .toCompleteSignature(source) {
            if (isReferenceAdapter) {
                preconditions { args { provenInvariants() } }
                postconditions { returns { provenInvariants() } }
            } else userFunctionContract()
        }.let { it.copy(signature = converter.withLambdaThrowsCondition(this, it.signature)) }
    val shared = mutableListOf<VariableEmbedding>()
    val sinks = mutableListOf<VariableEmbedding>()
    val captureTypes: List<Pair<FirBasedSymbol<*>, ConeKotlinType>> =
        capturedLocals.map { it to it.resolvedReturnType } + capturedReceivers().map { it.key to it.value }
    val captures = linkedMapOf<FirBasedSymbol<*>, PropertyAccessEmbedding>()
    val captureSymbols = mutableSetOf<FirBasedSymbol<*>>()
    for ((symbol, coneType) in captureTypes) {
        captureSymbols.add(symbol)
        val type = converter.embedType(coneType)
        if (symbol is FirPropertySymbol && symbol.isVar) {
            val sink = converter.freshAnonVar(type)
            sinks.add(sink)
            captures[symbol] = DetachedVarAccess(sink)
        } else {
            val variable = converter.freshAnonVar(type)
            shared.add(variable)
            captures[symbol] = variable
        }
    }
    val resolver = RootParameterResolver(signature, symbol, symbol.label?.name, target)
    val context = MethodConverter(converter, signature, resolver, converter.scopeIndexProducer.getFresh(),
        OwnershipFrame.lambdaValue(analysis, captureSymbols), captures = captures).statementCtxt()
    val entry = mutableListOf<ExpEmbedding>()
    for (variable in shared) {
        if (isReferenceAdapter) {
            entry.add(Declare(variable, null))
            entry.add(InhaleDirect(Is(variable, variable.type)))
        } else entry.add(Declare(variable, context.unconstrainedValue(variable.type)))
    }
    for (variable in sinks) entry.add(Declare(variable, null))
    if (!isReferenceAdapter) entry += captureTypesOnEntry(captures.mapNotNull { (symbol, access) -> (access as? VariableEmbedding)?.let { symbol to it } }.toMap())
    val body = context.withExceptionEscape(signature.exceptionEscape(symbol)) { convertImpureBody(this@valueMethod, signature, target, entry) }
        ?: throw SnaktInternalException(source, "Lambda value has no body")
    return LambdaValueMethod(signature, target, body)
}

/** The lambdas a program creates as function values, whose bodies are verified separately. */
interface LambdaValueRegistry {
    /** The lambdas [registerLambdaValue] recorded, in the order it met them. */
    val lambdaValues: Set<FirAnonymousFunction>

    /** Sets the lambda bodies the checker can schedule separately for this program. */
    var schedulableBodies: WrittenLambdaBodies?

    /** Whether this program's checker can schedule the body of [function] separately. */
    fun schedulesLambdaValue(function: FirAnonymousFunction): Boolean

    /** Records that the conversion creates [function] as a function value. */
    fun registerLambdaValue(function: FirAnonymousFunction)
}

class LambdaValueSet : LambdaValueRegistry {
    override val lambdaValues = linkedSetOf<FirAnonymousFunction>()
    override var schedulableBodies: WrittenLambdaBodies? = null

    override fun schedulesLambdaValue(function: FirAnonymousFunction): Boolean = schedulableBodies?.contains(function) == true

    override fun registerLambdaValue(function: FirAnonymousFunction) {
        if (function in lambdaValues) return
        function.accept(NonLocalReturnChecker())
        lambdaValues += function
    }
}

data class LambdaValueMethod(val signature: NonInlineFunctionSignature, val target: ReturnTarget, val body: ConvertedMethodBody)

/**
 * Embeds the body of the lambda value [function], written in the declaration named [ownerName], as a method of its
 * own. [index] tells it apart from the other lambdas of that declaration. A lambda whose control flow extends its
 * creator's, one Kotlin marks as called in place, has no uniqueness analysis, and its body owns nothing.
 *
 * A function type does not state that an input is owned, so a call of the value may pass one object twice. A lambda
 * whose receiver or parameter is `@Unique` is therefore unsupported.
 */
fun ProgramConverter.registerLambdaValueBody(
    function: FirAnonymousFunction, ownerName: ScopedName, index: Int,
) {
    function.rejectOwnedInputs()
    val name = ScopedName(
        ClassScope(CallableScope(ownerName.scope, ownerName.name), ClassKotlinName(FqName("Lambda$index"))),
        PretypeName("invoke"),
    )
    val outcome = if (schedulableBodies?.isAdapter(function) == true) UniquenessOutcome(null, hasErrors = false) else {
        val graph = function.controlFlowGraphReference?.controlFlowGraph
            ?: throw SnaktInternalException(function.source, "Lambda value has no control-flow graph")
        if (graph.extendsLocalFlow) UniquenessOutcome(null, hasErrors = false) else uniquenessOutcomeOf(function)
    }
    registerMethod(function, { outcome.hasErrors }) {
        with(this) { function.valueMethod(name, outcome.analysis) }
    }
}

private fun FirAnonymousFunction.rejectOwnedInputs() {
    val inputs = listOfNotNull(symbol.receiverParameterSymbol?.let { "receiver" to it.resolvedType }) +
            symbol.signatureParameterSymbols.map { "parameter '${it.name}'" to it.resolvedReturnType }
    val (input, type) = inputs.firstOrNull { (_, type) -> type.attributes.uniquenessAttribute != null } ?: return
    throw UnsupportedFeatureException(source, "a function value with $input of type $type, which its function type does not state")
}

private class NonLocalReturnChecker : FirVisitorVoid() {
    private val localTargets = mutableSetOf<FirFunction>()

    override fun visitElement(element: FirElement) {
        if (element is FirFunction) localTargets.add(element)
        if (element is FirReturnExpression && !element.result.resolvedType.isNothing &&
            !localTargets.contains(element.target.labeledElement)
        ) {
            throw UnsupportedFeatureException(element.source, "a non-local return from a lambda lowered as a function value")
        }
        element.acceptChildren(this)
    }
}
