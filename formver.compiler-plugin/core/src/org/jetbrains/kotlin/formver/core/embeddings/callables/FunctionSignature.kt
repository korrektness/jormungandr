/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.callables

import org.jetbrains.kotlin.formver.core.conversion.generated
import org.jetbrains.kotlin.formver.core.conversion.callUses
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperandUse
import org.jetbrains.kotlin.formver.core.conversion.generatedCallModes
import org.jetbrains.kotlin.formver.core.conversion.declaredPureModes
import org.jetbrains.kotlin.formver.core.conversion.declaredModes
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.formver.core.conversion.sharedStateAccess
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.fir.expressions.FirBlock
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.StmtConversionContext
import org.jetbrains.kotlin.formver.core.conversion.SubstitutedArgument
import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.conversion.Effect
import org.jetbrains.kotlin.formver.core.conversion.callEffect
import org.jetbrains.kotlin.formver.core.conversion.keepsSharedState
import org.jetbrains.kotlin.formver.core.conversion.markedConstructionEffect
import org.jetbrains.kotlin.formver.core.conversion.plainValueEffect
import org.jetbrains.kotlin.formver.core.conversion.dispatchReceiverRoot
import org.jetbrains.kotlin.formver.core.conversion.extensionReceiverSymbol
import org.jetbrains.kotlin.formver.core.conversion.InlineBody
import org.jetbrains.kotlin.formver.core.conversion.insertInlineFunctionCall
import org.jetbrains.kotlin.formver.core.conversion.exceptionalExit
import org.jetbrains.kotlin.formver.core.conversion.mayThrow
import org.jetbrains.kotlin.formver.core.conversion.ownedArguments
import org.jetbrains.kotlin.formver.core.names.ThrowsConditionName
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.Is
import org.jetbrains.kotlin.formver.core.embeddings.expression.PlaceholderVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.invokeMethod
import org.jetbrains.kotlin.formver.core.embeddings.types.FunctionTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.linearization.ReturnSites
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.*

interface FunctionSignature {
    val callableType: FunctionTypeEmbedding
    val dispatchReceiver: VariableEmbedding?
    val extensionReceiver: VariableEmbedding?

    val params: List<VariableEmbedding>

    val returns: VariableEmbedding

    val isPure: Boolean

    val labelName: String?
        get() = null

    val formalArgs: List<VariableEmbedding>
        get() = listOfNotNull(dispatchReceiver, extensionReceiver) + params
}

/** Each parameter of [symbol] with the variable this signature lists for it, in signature order. */
fun FunctionSignature.parameterVariables(symbol: FirFunctionSymbol<*>): List<Pair<FirValueParameterSymbol, VariableEmbedding>> {
    val symbols = symbol.signatureParameterSymbols
    check(symbols.size == params.size) {
        "The signature of ${symbol.callableId} lists ${params.size} parameters; the function has ${symbols.size}."
    }
    return symbols.zip(params)
}

data class FunctionSignatureImpl(
    override val callableType: FunctionTypeEmbedding,
    override val dispatchReceiver: VariableEmbedding?,
    override val extensionReceiver: VariableEmbedding?,
    override val params: List<VariableEmbedding>,
    override val returns: VariableEmbedding,
    override val isPure: Boolean,
    override val labelName: String? = null,
) : FunctionSignature


interface NamedFunctionSignature : FunctionSignature {
    val name: SymbolicName

    val symbol: FirFunctionSymbol<*>?

    override val labelName: String?
        get() = symbol?.name?.asString()
}

data class NamedFunctionSignatureImpl(
    val signature: FunctionSignature, override val name: SymbolicName, override val symbol: FirFunctionSymbol<*>?
) : NamedFunctionSignature, FunctionSignature by signature {
    override val labelName: String?
        get() = super<NamedFunctionSignature>.labelName
}


interface NamedFunctionSignatureWithContract : NamedFunctionSignature {
    /**
     * Preconditions of function in form of `ExpEmbedding`s with type `boolType()`.
     */
    val preconditions: List<ExpEmbedding>

    /**
     * Postconditions of function in form of `ExpEmbedding`s with type `boolType()`.
     */
    val postconditions: List<ExpEmbedding>

    val declarationSource: KtSourceElement?
}

interface NamedCallableEmbedding : NamedFunctionSignature, CallableEmbedding


interface NonInlineCallable : NamedCallableEmbedding {
    /** The Viper function giving this callable's `throwsOnlyIf` condition at its arguments, when it has one. */
    val throwsCondition: SymbolicName? get() = null

    /** The declaration that a call of this callable names when it raises an exception. */
    val callee: FirCallableSymbol<*>? get() = symbol

    override fun insertCall(args: List<ExpEmbedding>, ctx: StmtConversionContext): ExpEmbedding {
        if (isPure) {
            ctx.typeResolver.recordPureArguments(name, args)
            return FunctionCall(this, args, ctx.ownedArguments(this), ctx.callUses(declaredPureModes(args.size)))
        }
        symbol?.let { ctx.typeResolver.changes.recordCallee(name, it, ctx.session) }
        val exceptionalExit = if (ctx.mayThrow()) ctx.exceptionalExit(
            if (throwsCondition == null) KotlinCondition.ExceptionSource.UNSPECIFIED_CALL else KotlinCondition.ExceptionSource.THROWING_CALL,
            Effect.Unknown,
            callee,
        ) else null
        val exactConstruction = ctx.callSite is FirFunctionCall && symbol is FirConstructorSymbol &&
                callableType.returnType.pretype.name in ctx.typeResolver.nominalClassChains
        val effect = (ctx.callSite as? FirFunctionCall)?.callEffect(ctx.session) ?: Effect.Unknown
        return invokeMethod(args, effect, exceptionalExit, exactConstruction, ctx.callUses(declaredModes(args.size)))
    }

    // When the function does not need to be inlined, we do not need a context to call it. This is helpful, because
    // in some situations, we do not want to pass around the context (or we don't have access to it)
    fun insertCall(args: List<ExpEmbedding>, uses: List<OperandUse> = generatedCallModes(args.size).generated()): ExpEmbedding = if (isPure) {
        FunctionCall(this, args, operandUses = uses)
    } else {
        invokeMethod(args, Effect.Unknown, exit = null, uses = uses)
    }
}

data class NonInlineCallableImpl(
    val functionSignature: NamedFunctionSignature, override val symbol: FirFunctionSymbol<*>?
) : NonInlineCallable, NamedFunctionSignature by functionSignature {
    override val labelName: String? = ((symbol as? FirPropertyAccessorSymbol)?.propertySymbol ?: symbol)?.name?.asString()
}

fun NonInlineCallable.toMethodCall(
    parameters: List<Exp>,
    target: Exp.LocalVar,
    pos: Position = Position.NoPosition,
    info: Info = Info.NoInfo,
) = Stmt.MethodCall(name, parameters, listOf(target), pos, info)

fun NonInlineCallable.toFuncApp(
    parameters: List<Exp>,
    pos: Position = Position.NoPosition,
    info: Info = Info.NoInfo,
) = Exp.FuncApp(name, parameters, Type.Ref, pos, info)


/**
 * A call assumes [throwsOnlyIf] where it leaves by an exception. [accessedProperty] is the property whose accessor this
 * is, when the signature has no accessor symbol.
 */
data class NonInlineFunctionSignature(
    val signature: NamedFunctionSignature,
    override val preconditions: List<ExpEmbedding>,
    override val postconditions: List<ExpEmbedding>,
    override val declarationSource: KtSourceElement?,
    val openConstructedClass: ClassTypeEmbedding? = null,
    override val throwsOnlyIf: ExpEmbedding? = null,
    override val exceptionFree: Boolean = false,
    val accessedProperty: FirPropertySymbol? = null,
) : CompleteFunctionSignature, NonInlineCallable, NamedFunctionSignature by signature {
    override val throwsCondition: SymbolicName? get() = bodyThrowsCondition
    override val callee: FirCallableSymbol<*>? get() = symbol ?: accessedProperty
}


interface CompleteFunctionSignature : NamedFunctionSignatureWithContract, NamedCallableEmbedding {
    /**
     * The condition over the formal arguments, read in the entry state, that holds wherever an exception leaves the body:
     * the `throwsOnlyIf` block, or the default `false` of a declaration that is exception-free without one. `null` when
     * the body is checked against no condition.
     */
    val throwsOnlyIf: ExpEmbedding? get() = null

    /** Whether [throwsOnlyIf] is the default `false` of a declaration without a `throwsOnlyIf` block. */
    val exceptionFree: Boolean get() = false

    /** The Viper function giving [throwsOnlyIf] at the arguments, when the body is checked against a condition. */
    val bodyThrowsCondition: SymbolicName? get() = throwsOnlyIf?.let { ThrowsConditionName(name) }
}

/** Type guards for instantiated arguments whose contract carries an erased generic type. */
fun CompleteFunctionSignature.argumentTypeGuards(actual: CompleteFunctionSignature): List<ExpEmbedding> =
    actual.formalArgs.zip(formalArgs).drop(if (dispatchReceiver != null) 1 else 0).flatMap { (concrete, abstract) ->
        PlaceholderVariableEmbedding(abstract.name, concrete.type).provenInvariants().filter { invariant ->
            invariant !is Is || preconditions.none { pre ->
                pre is Is && (pre.inner as? VariableEmbedding)?.name == abstract.name &&
                    pre.comparisonType.runtimeType == invariant.comparisonType.runtimeType
            }
        }
    }

fun CompleteFunctionSignature.toViperMethod(ctx: TypeResolver, body: Stmt.Seqn?, returnSites: ReturnSites? = null): Method {
    require(!isPure) {
        "Pure functions should not be converted to methods"
    }
    val columns = ctx.sharedColumns.takeUnless { ((this as? NonInlineCallable)?.callee ?: symbol)?.plainValueEffect()?.keepsSharedState == true }
    val keepsColumns = ctx.sharedColumns.marks.used && (symbol as? FirConstructorSymbol)?.let { it.markedConstructionEffect(it.moduleData.session).keepsSharedState } == true
    return UserMethod(
        name,
        formalArgs.map { it.toLocalVarDecl() },
        returns.toLocalVarDecl(),
        columns?.entryState(formalArgs).orEmpty() + preconditions.pureToViper(toBuiltin = true, ctx),
        columns?.exitState(returns.takeUnless { callableType.returnsUnique }).orEmpty() + (if (keepsColumns) ctx.sharedColumns.unchanged() else emptyList()) + postconditions.map { post -> post.pureToViper(toBuiltin = true, ctx).let { returnSites?.tagged(post, it) ?: it } },
        body,
        declarationSource.asPosition
    )
}

/**
 * The function [CompleteFunctionSignature.bodyThrowsCondition] names: the `throwsOnlyIf` condition at the arguments, in
 * a state where the precondition holds. `null` when the signature has no such condition.
 */
fun CompleteFunctionSignature.throwsConditionFunction(ctx: TypeResolver): UserFunction? {
    val condition = throwsOnlyIf ?: return null
    return UserFunction(
        ThrowsConditionName(name),
        formalArgs.map { it.toLocalVarDecl() },
        Type.Bool,
        ctx.sharedColumns.entryState(formalArgs) + preconditions.pureToViper(toBuiltin = true, ctx),
        emptyList(),
        condition.pureToViper(toBuiltin = true, ctx),
        declarationSource.asPosition,
    )
}

/**
 * [extraPostconditions] are added to the postconditions of the signature. A function with a [body] also ensures the class laws of
 * each argument whose unique predicate it requires, which the body proves by unfolding the predicate. A caller that holds the
 * predicate folded knows the laws from the application.
 */
fun CompleteFunctionSignature.toViperFunction(
    ctx: TypeResolver,
    body: Exp?,
    extraPostconditions: List<Exp> = emptyList(),
): UserFunction {
    require(isPure) {
        "Impure functions should not be converted to functions"
    }
    val view = (dispatchReceiver?.type?.pretype as? ClassTypeEmbedding)?.takeIf(ctx::isInterface)
    val observerReceiver = view?.let { it to dispatchReceiver!!.toLocalVarUse() }
    val pictures = ctx.pictures.variablesOf(this)
    val requires = ctx.sharedStateAccess(this) + ctx.pictures.rootConditions(this) + ctx.pictures.lawConditions(this, ctx.sharedColumns::holdsForAll) + preconditions.pureToViper(toBuiltin = true, ctx, observerReceiver = observerReceiver, pictures = pictures).map { pre ->
        if (pre is Exp.PredicateAccess && pre.predicateName == view?.uniquePredicateName)
            pre.copy(predicateName = view!!.footprintPredicateName)
        else pre
    }
    val heldLaws = if (body == null) emptyList() else requires.mapNotNull { heldClassLaws(it, ctx) }
    return UserFunction(
        name,
        formalArgs.map { it.toLocalVarDecl() } + pictures.values.map { Declaration.LocalVarDecl(it.name, it.type) },
        // TODO: Be explicit about the return types of functions instead of boxing them into a Ref
        Type.Ref,
        requires,
        postconditions.pureToViper(toBuiltin = true, ctx, observerReceiver = observerReceiver, pictures = pictures) + extraPostconditions + heldLaws,
        body,
        declarationSource.asPosition
    )
}

private fun CompleteFunctionSignature.heldClassLaws(precondition: Exp, ctx: TypeResolver): Exp? = when (precondition) {
    is Exp.Implies -> heldClassLaws(precondition.right, ctx)?.let { precondition.copy(right = it) }
    is Exp.PredicateAccess -> formalArgs.firstNotNullOfOrNull { formal ->
        val cls = formal.type.pretype as? ClassTypeEmbedding
        val holdsFormal = (precondition.formalArgs.singleOrNull() as? Exp.LocalVar)?.name == formal.name
        if (cls == null || !holdsFormal || precondition.predicateName != cls.uniquePredicateName) null
        else ctx.lawsUnder(precondition, cls, formal.toLocalVarUse())
    }
    else -> null
}

private fun TypeResolver.lawsUnder(held: Exp.PredicateAccess, cls: ClassTypeEmbedding, subject: Exp): Exp? {
    val own = classLawAssertion(cls, subject).takeIf { classLawAssertions(cls, subject).isNotEmpty() }
    val inherited = superClass(cls)?.let { lawsUnder(held.copy(predicateName = it.uniquePredicateName), it, subject) }
    val laws = listOfNotNull(own, inherited).reduceOrNull<Exp, Exp> { all, law -> Exp.And(all, law) } ?: return null
    return Exp.Unfolding(held, laws)
}

data class InlineNamedFunction(
    val signature: NamedFunctionSignature,
    val firBody: FirBlock,
    override val preconditions: List<ExpEmbedding>,
    override val postconditions: List<ExpEmbedding>,
    override val symbol: FirFunctionSymbol<*>,
    override val throwsOnlyIf: ExpEmbedding? = null,
    override val exceptionFree: Boolean = false,
) : CompleteFunctionSignature, NamedCallableEmbedding, NamedFunctionSignature by signature {
    override fun insertCall(
        args: List<ExpEmbedding>,
        ctx: StmtConversionContext,
    ): ExpEmbedding {
        val paramNames = buildList {
            if (callableType.dispatchReceiverType != null) add(SubstitutedArgument.DispatchThis)
            symbol.extensionReceiverSymbol?.let { add(SubstitutedArgument.ExtensionThis(it)) }
            addAll(symbol.signatureParameterSymbols.map { SubstitutedArgument.ValueParameter(it) })
        }
        val roots = paramNames.map {
            when (it) {
                SubstitutedArgument.DispatchThis -> with(ctx) { symbol.dispatchReceiverRoot }
                is SubstitutedArgument.ExtensionThis -> it.symbol
                is SubstitutedArgument.ValueParameter -> it.symbol
            }
        }
        val analysis = ctx.uniquenessAnalysisOf(symbol)
        if (analysis == null) {
            ctx.reportUnsupportedOwnership(
                ctx.callSite?.source, ConversionOwnershipCondition.MissingFacts(
                    ConversionOwnershipCondition.MissingFactsRule.INLINE_FUNCTION, symbol, symbol.source,
                )
            )
        }
        return ctx.insertInlineFunctionCall(InlineBody(symbol, firBody), signature, paramNames, roots, args, signature.labelName, analysis,
            checked = symbol)
    }

    override val declarationSource: KtSourceElement?
        get() = symbol.source
}
