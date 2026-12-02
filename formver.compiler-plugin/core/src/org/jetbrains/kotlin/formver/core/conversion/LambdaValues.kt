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
import org.jetbrains.kotlin.formver.uniqueness.plugin.extendsLocalFlow
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.FirFunctionConversionKind
import org.jetbrains.kotlin.fir.expressions.FirFunctionTypeConversionExpression
import org.jetbrains.kotlin.fir.expressions.FirReturnExpression
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.expressions.unwrapSmartcastExpression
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
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.expressions.FirTypeOperatorCall
import org.jetbrains.kotlin.fir.expressions.FirOperation
import org.jetbrains.kotlin.fir.expressions.FirWhenBranch
import org.jetbrains.kotlin.fir.expressions.FirWhenSubjectExpression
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
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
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

/** The local `var`s declared outside this lambda that its body reads or assigns. */
val FirAnonymousFunction.capturedLocalVars: List<FirPropertySymbol>
    get() = capturedLocals.filterIsInstance<FirPropertySymbol>().filter { it.isVar }

/**
 * Collects the local `var`s captured by lambdas that may escape and by local functions and classes. A lambda argument of a call that the conversion runs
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
                if (element !in ranInPlace && element.mayEscape) captured.addAll(element.capturedLocalVars)
            is FirNamedFunction, is FirRegularClass ->
                captured.addAll((element as FirDeclaration).capturedLocals().filterIsInstance<FirPropertySymbol>().filter { it.isVar })
            else -> {}
        }
        element.acceptChildren(this)
    }

    private fun markRanInPlace(argument: FirExpression) {
        (argument.unwrapArgument() as? FirAnonymousFunctionExpression)?.let { ranInPlace.add(it.anonymousFunction) }
    }
}

private val FirFunctionCall.runsLambdaArguments: Boolean
    get() {
        val symbol = calleeReference.symbol as? FirCallableSymbol<*> ?: return false
        val id = symbol.callableId ?: return false
        return id.packageName == formverPluginPackage ||
                symbol is FirConstructorSymbol && id.packageName == StandardNames.BUILT_INS_PACKAGE_FQ_NAME &&
                id.className?.asString()?.endsWith("Array") == true
    }

private val formverPluginPackage = FqName("org.jetbrains.kotlin.formver.plugin")

/**
 * The local `var`s declared directly among these statements that a lambda in them that may escape, or a local function
 * or class in them, captures.
 */
private fun List<FirStatement>.varsCapturedByEscapingCode(isLifted: (FirExpression) -> Boolean): List<FirPropertySymbol> {
    val vars = filterIsInstance<FirProperty>().filter { it.isVar }.map { it.symbol }
    if (vars.isEmpty()) return emptyList()
    val collector = EscapingCaptureCollector(isLifted)
    forEach { it.accept(collector) }
    return vars.filter { it in collector.captured }
}

/** Embeds the lambda [function] as a [LambdaExp], with the flags and roots it shares if created as a value. */
fun StmtConversionContext.convertLambda(function: FirAnonymousFunction, samType: TypeEmbedding? = null): LambdaExp {
    val (signature, _) = function.symbol.toFunctionSignature()
    val captured = function.capturedLocals.filter { capturedAccess(it) == null }
    val vars = function.capturedLocalVars.filter { capturedAccess(it) == null }
    val roots = linkedMapOf<FirBasedSymbol<*>, ExpEmbedding>()
    captured.associateWithTo(roots) { embedLocalSymbol(it) }
    if (samType != null) {
        function.receiverReads(ReceiverReadPolicy.Enclosing).forEach { (symbol, receiver) ->
            if (capturedAccess(symbol) == null) roots[symbol] = convert(receiver)
        }
    }
    return LambdaExp(signature, function, this, function.symbol.label?.name, vars.associateWith { sharedLocalFlag(it) }, roots, samType)
}

/**
 * Converts [statements] with [convertStatement], after declaring, for each local `var` among them that a lambda value
 * or a local function or class may capture, a flag that is false until such a lambda or declaration is created. A read of the `var` gives an arbitrary value once
 * its flag holds.
 */
fun StmtConversionContext.convertStatements(
    statements: List<FirStatement>,
    convertStatement: StmtConversionContext.(FirStatement) -> ExpEmbedding = { convertReportingUnsupported(it) },
): ExpEmbedding {
    val flags = statements.varsCapturedByEscapingCode { liftedLambda(it) != null }.map { symbol ->
        declareAnonVar(buildType { boolean() }, BooleanLit(false)).also { registerSharedLocalFlag(symbol, it.variable) }
    }
    return (flags + statements.map { convertStatement(it) }).toBlock()
}

/** A local `var` that a lambda value may capture: its holder may write it whenever [flag] holds. */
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

data class CaptureTypeTest(val symbol: FirBasedSymbol<*>, val type: ConeKotlinType)

private fun FirExpression.stableTestSubject(): FirBasedSymbol<*>? = when (val subject = unwrapSmartcastExpression()) {
    is FirThisReceiverExpression -> subject.calleeReference.boundSymbol
    is FirPropertyAccessExpression -> when (val symbol = subject.calleeReference.symbol) {
        is FirValueParameterSymbol -> symbol
        is FirPropertySymbol -> symbol.takeIf { it.isLocal && it.isVal && !it.hasDelegate }
        else -> null
    }
    else -> null
}

/** The positive type test on a stable capture that [this] condition states, if it states one. */
private fun FirExpression.captureTypeTest(): CaptureTypeTest? {
    val check = this as? FirTypeOperatorCall ?: return null
    if (check.operation != FirOperation.IS) return null
    val argument = check.arguments.singleOrNull()?.unwrapSmartcastExpression()
    val subject = if (argument is FirWhenSubjectExpression)
        (argument.calleeReference.symbol as? FirPropertySymbol)?.resolvedInitializer else argument
    val symbol = subject?.stableTestSubject() ?: return null
    return CaptureTypeTest(symbol, check.conversionTypeRef.coneType)
}

/** The condition of a `kotlin.require` or `kotlin.check` call, which holds after the call returns. */
private fun FirStatement.requiredCondition(): FirExpression? {
    val call = this as? FirFunctionCall ?: return null
    val id = call.toResolvedCallableSymbol()?.callableId ?: return null
    if (id.packageName != StandardNames.BUILT_INS_PACKAGE_FQ_NAME || id.className != null) return null
    if (id.callableName.asString() !in listOf("require", "check")) return null
    return call.arguments.firstOrNull()?.unwrapArgument()
}

/**
 * Each written lambda and the positive type tests on stable captures that hold throughout its body: those of the
 * enclosing `if` and `when` branches, and those that a `require` or `check` earlier in an enclosing block establishes.
 */
fun FirFunction.lambdaCaptureTypeTests(): Map<FirAnonymousFunction, List<CaptureTypeTest>> = buildMap {
    accept(object : FirVisitorVoid() {
        var tests = emptyList<CaptureTypeTest>()

        override fun visitElement(element: FirElement) {
            if (element is FirAnonymousFunction) put(element, tests)
            element.acceptChildren(this)
        }

        override fun visitBlock(block: FirBlock) {
            val outer = tests
            for (statement in block.statements) {
                statement.accept(this)
                statement.requiredCondition()?.captureTypeTest()?.let { tests = tests + it }
            }
            tests = outer
        }

        override fun visitWhenBranch(whenBranch: FirWhenBranch) {
            val test = whenBranch.condition.captureTypeTest() ?: return visitElement(whenBranch)
            whenBranch.condition.accept(this)
            val outer = tests
            tests = outer + test
            whenBranch.result.accept(this)
            tests = outer
        }
    })
}

/**
 * The method that verifies the body of this lambda value, named [name]. Each captured `val`, parameter or receiver is
 * a shared value of its type, subject to [captureTests] for the same symbol. Each captured local `var` gives
 * an arbitrary value at each read, and its writes are lost.
 */
context(converter: ProgramConversionContext)
private fun FirAnonymousFunction.valueMethod(
    name: ScopedName, analysis: FunctionUniquenessAnalysis?, captureTests: List<CaptureTypeTest>,
): LambdaValueMethod {
    val (signature, target) = symbol.toFunctionSignature().toNamedSignature(name).toNonInlineSignature(null)
        .toCompleteSignature(source) { userFunctionContract() }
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
    for (variable in shared) entry.add(Declare(variable, context.unconstrainedValue(variable.type)))
    for (variable in sinks) entry.add(Declare(variable, null))
    for (test in captureTests) {
        val captured = captures[test.symbol] as? VariableEmbedding
        if (captured != null) entry.add(InhaleDirect(Is(captured, converter.embedType(test.type))))
    }
    val body = context.convertImpureBody(this, signature, target, entry)
        ?: throw SnaktInternalException(source, "Lambda value has no body")
    return LambdaValueMethod(signature, target, body)
}

/** The lambdas a program creates as function values, whose bodies are verified separately. */
interface LambdaValueRegistry {
    /** The lambdas [registerLambdaValue] recorded, in the order it met them. */
    val lambdaValues: Set<FirAnonymousFunction>

    /** Sets the lambda bodies the checker can schedule separately for this program. */
    fun setSchedulableLambdaValues(functions: Set<FirAnonymousFunction>)

    /** Whether this program's checker can schedule the body of [function] separately. */
    fun schedulesLambdaValue(function: FirAnonymousFunction): Boolean

    /** Records that the conversion creates [function] as a function value. */
    fun registerLambdaValue(function: FirAnonymousFunction)
}

class LambdaValueSet : LambdaValueRegistry {
    override val lambdaValues = linkedSetOf<FirAnonymousFunction>()
    private var schedulable = emptySet<FirAnonymousFunction>()

    override fun setSchedulableLambdaValues(functions: Set<FirAnonymousFunction>) {
        schedulable = functions
    }

    override fun schedulesLambdaValue(function: FirAnonymousFunction): Boolean = function in schedulable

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
 */
fun ProgramConverter.registerLambdaValueBody(
    function: FirAnonymousFunction, ownerName: ScopedName, index: Int, captureTests: List<CaptureTypeTest>,
) {
    val name = ScopedName(
        ClassScope(CallableScope(ownerName.scope, ownerName.name), ClassKotlinName(FqName("Lambda$index"))),
        PretypeName("invoke"),
    )
    val graph = function.controlFlowGraphReference?.controlFlowGraph
        ?: throw SnaktInternalException(function.source, "Lambda value has no control-flow graph")
    val outcome = if (graph.extendsLocalFlow) UniquenessOutcome(null, hasErrors = false) else uniquenessOutcomeOf(function)
    registerMethod(function, outcome.hasErrors) {
        with(this) { function.valueMethod(name, outcome.analysis, captureTests) }
    }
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
