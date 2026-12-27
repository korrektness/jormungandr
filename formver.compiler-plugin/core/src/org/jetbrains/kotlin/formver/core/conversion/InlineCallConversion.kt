/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.common.ConversionOwnershipCondition
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis
import org.jetbrains.kotlin.formver.core.linearization.*
import org.jetbrains.kotlin.utils.addIfNotNull

/** The body [block] that the function or lambda [owner] contributes to an inline call. */
data class InlineBody(val owner: FirFunctionSymbol<*>, val block: FirBlock)

private data class InlineParameter(val slot: SubstitutedArgument, val formal: VariableEmbedding, val root: FirBasedSymbol<*>?)

/** Parameters in call order. A function type takes context arguments before the extension receiver. */
private fun StmtConversionContext.inlineParameters(owner: FirFunctionSymbol<*>, signature: FunctionSignature): List<InlineParameter> {
    val slots = owner.formalSlots(dispatch = signature.dispatchReceiver != null)
    val parameters = slots.zip(signature.formalArgs) { slot, formal ->
        val root = when (slot) {
            SubstitutedArgument.DispatchThis -> owner.dispatchReceiverRoot
            is SubstitutedArgument.ExtensionThis -> slot.symbol
            is SubstitutedArgument.ValueParameter -> slot.symbol
        }
        InlineParameter(slot, formal, root)
    }
    if (owner !is FirAnonymousFunctionSymbol || signature.extensionReceiver == null || owner.contextParameterSymbols.isEmpty()) return parameters
    return parameters.toMutableList().apply { add(owner.contextParameterSymbols.size, removeAt(0)) }
}

/**
 * Inlines [inlined] at [callSite], binding [args] in call order. [analysis] holds the uniqueness facts for
 * the body. [parentCtx] is the context the body is written in, for a lambda. The body owns nothing below [sharedRoots].
 * [checked] is the function whose preconditions the call must meet.
 */
fun StmtConversionContext.insertInlineFunctionCall(
    inlined: InlineBody,
    calleeSignature: FunctionSignature,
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
    val parameters = inlineParameters(inlined.owner, calleeSignature)
    val callArgs = args.indices.map { index ->
        val formal = parameters[index].formal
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
        } else inlineArgumentDeclaration(arg, formal.type, mode, reassigned != null)
        declarations.addIfNotNull(declaration?.copy(denotes = uses[index].denotes))
        if (!formal.isUnused) usage.underlyingVariable?.let {
            bindings.add(RootBinding(parameters[index].root, formal, it, arg, mode, uses[index].denotes, familyUpcast))
        }
        usage
    }
    val paramNames = parameters.map { it.slot }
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
        inlinePreconditions(function, calleeSignature, paramNames, subs, returnTarget, frame, oldState)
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
    slots: List<SubstitutedArgument>,
    arguments: Map<SubstitutedArgument, ExpEmbedding>,
    returnTarget: ReturnTarget,
    frame: OwnershipFrame,
    oldState: OldState,
): List<ExpEmbedding> {
    val specification = function.checkedSpecification(session, checkerContext) ?: return emptyList()
    val block = specification.spec.precond ?: return emptyList()
    val holder = specification.holder.symbol
    val holderArguments = if (holder == function) arguments else arguments + slots.rebind(arguments, holder)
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
