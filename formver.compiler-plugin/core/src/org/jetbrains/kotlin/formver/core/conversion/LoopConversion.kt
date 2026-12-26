/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.Failure
import org.jetbrains.kotlin.formver.common.FailureKind
import org.jetbrains.kotlin.formver.common.TerminationCondition
import org.jetbrains.kotlin.formver.common.TerminationRule
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.expressions.*
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.isArray
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis
import org.jetbrains.kotlin.formver.uniqueness.plugin.UniquenessState
import org.jetbrains.kotlin.formver.core.linearization.*
import org.jetbrains.kotlin.formver.viper.SymbolicName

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
