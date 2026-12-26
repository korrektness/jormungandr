/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.isProperlyExhaustive
import org.jetbrains.kotlin.fir.expressions.impl.FirElseIfTrueCondition
import org.jetbrains.kotlin.fir.expressions.FirWhenExpression
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.fir.types.isNothing
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirLabel
import org.jetbrains.kotlin.fir.expressions.FirCatch
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirStatement
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.formver.common.attributingFailuresTo
import org.jetbrains.kotlin.formver.core.embeddings.HandlerLabels
import org.jetbrains.kotlin.formver.core.embeddings.LabelEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignatureWithContract
import org.jetbrains.kotlin.formver.core.names.BreakLabelName
import org.jetbrains.kotlin.formver.core.names.ContinueLabelName
import org.jetbrains.kotlin.formver.core.names.LoopEntryLabelName
import org.jetbrains.kotlin.formver.core.names.LoopHeadLabelName
import org.jetbrains.kotlin.formver.viper.SymbolicName

/**
 * Tracks the results of converting a block of statements.
 * Kotlin statements, declarations, and expressions do not map to Viper ones one-to-one.
 * Converting a statement with multiple function calls may require storing the
 * intermediate results, which requires introducing new names.  We thus need a
 * shared context for finding fresh variable names.
 *
 * NOTE: If you add parameters, be sure to update the `withResultFactory` function!
 */
data class StmtConverter(
    private val methodCtx: MethodConversionContext,
    override val whileIndex: Int = 0,
    override val whenSubject: VariableEmbedding? = null,
    override val checkedSafeCallSubject: ExpEmbedding? = null,
    private val scopeIndex: ScopeIndex = ScopeIndex.Indexed(0),
    override val activeCatchLabels: List<HandlerLabels> = listOf(),
    override val exceptionEscape: ThrowsConditionCheck? = null,
    override val exceptionalPostconditions: Map<FirFunctionCall, ExceptionalPostcondition> = emptyMap(),
    override val oldState: OldState = OldState.MethodEntry,
    override val inlinesIntoSpecification: Boolean = false,
    override val callSite: FirElement? = null,
    override val writtenOperands: List<FirExpression?>? = null,
    override val lacksCheckedModes: Boolean = false,
    override val libraryEntries: Set<FirValueParameterSymbol> = emptySet(),
    override var creationPathFacts: List<ExpEmbedding> =
        (methodCtx.signature as? NamedFunctionSignatureWithContract)?.preconditions.orEmpty().toList(),
    override val creationPathAliases: Map<SymbolicName, ExpEmbedding> = emptyMap(),
    private val suppressConstructionExposure: Boolean = false,
    private val inSpecification: Boolean = false,
) : StmtConversionContext, MethodConversionContext by methodCtx {
    private val isOverflowSite: Boolean get() = (callSite as? FirFunctionCall)?.let { session.overflowSites.isChecked(it) } == true
    override val checksOverflow: Boolean get() = inSpecification || methodCtx.checksOverflow || isOverflowSite
    override val allowsOpaqueExpression: Boolean get() = !inSpecification && !signature.isPure && typeResolver.classLawExpansion == null
    override val wrapsIntArithmetic: Boolean get() = methodCtx.wrapsIntArithmetic && !isOverflowSite
    override val wrapsLongArithmetic: Boolean get() = methodCtx.wrapsLongArithmetic && !isOverflowSite
    override val wrapsNarrowing: Boolean get() = methodCtx.wrapsNarrowing && !isOverflowSite

    override fun convert(stmt: FirStatement): ExpEmbedding =
        attributingFailuresTo(stmt.source) {
            convertNode(stmt)
        }.also { converted ->
            rememberContinuationFacts(stmt, converted)
        }.let { converted ->
            if (stmt is FirThisReceiverExpression && !suppressConstructionExposure) establishBeforeExposure(converted) else converted
        }.withPosition(stmt.source)

    override fun convertConstructionStorageReceiver(receiver: FirExpression): ExpEmbedding =
        copy(suppressConstructionExposure = true).convert(receiver)

    /**
     * Records what holds after [statement] because a branch of it cannot complete. Kotlin gives type `Nothing` to such a
     * branch. A context is one straight-line region and nested regions use copies, so a fact recorded here holds on every
     * later path through this context.
     */
    private fun rememberContinuationFacts(statement: FirStatement, converted: ExpEmbedding) {
        val whenExpression = statement as? FirWhenExpression ?: return
        val branches = whenExpression.branches
        val root = converted.ignoringCastsAndMetaNodes()
        val choice = root as? If
            ?: (root as? Block)?.takeIf { it.placedLabels().isEmpty() }?.exps?.singleOrNull { it.ignoringCastsAndMetaNodes() is If }
                ?.ignoringCastsAndMetaNodes() as? If
            ?: return
        val others = branches.drop(1)
        if (branches.first().result.resolvedType.isNothing) creationPathFacts = creationPathFacts + OperatorExpEmbeddings.Not(choice.condition)
        val coversEveryCase = branches.last().condition is FirElseIfTrueCondition || whenExpression.isProperlyExhaustive
        if (coversEveryCase && others.isNotEmpty() && others.all { it.result.resolvedType.isNothing }) creationPathFacts = creationPathFacts + choice.condition
    }

    override fun <R> withNewScope(action: StmtConversionContext.() -> R): R = withNewScopeImpl { action() }
    override fun <R> withNoScope(action: StmtConversionContext.() -> R): R =
        withNewScopeImpl(needsScope = false, action)

    override fun <R> withMethodCtx(factory: MethodContextFactory, action: StmtConversionContext.() -> R): R {
        return copy(methodCtx = factory.create(this, scopeIndex), callSite = null, writtenOperands = null, lacksCheckedModes = false, inSpecification = false).run {
            if (scopeIndex is ScopeIndex.Indexed) withNewScope(action)
            else withScopeImpl(ScopeIndex.NoScope) { action() }
        }
    }

    private fun resolveWhileIndex(targetName: String?) =
        if (targetName != null) {
            resolveLoopIndex(targetName)
        } else {
            whileIndex
        }

    override fun continueLabelName(targetName: String?): SymbolicName {
        val index = resolveWhileIndex(targetName)
        return ContinueLabelName(index)
    }

    override fun breakLabelName(targetName: String?): SymbolicName {
        val index = resolveWhileIndex(targetName)
        return BreakLabelName(index)
    }

    override fun loopHeadLabelName(): SymbolicName = LoopHeadLabelName(whileIndex)

    override fun loopEntryLabelName(): SymbolicName = LoopEntryLabelName(whileIndex)

    override fun addLoopName(targetName: String) {
        methodCtx.addLoopIdentifier(targetName, whileIndex)
    }

    override fun <R> withFreshWhile(label: FirLabel?, action: StmtConversionContext.() -> R): R =
        withNewScopeImpl {
            val freshIndex = whileIndexProducer.getFresh()
            val ctx = copy(whileIndex = freshIndex)
            label?.let { ctx.addLoopName(it.name) }
            ctx.action()
        }

    override fun <R> withLoopTarget(index: Int, action: StmtConversionContext.() -> R): R = copy(whileIndex = index).action()

    override fun <R> withCreationPathFact(fact: ExpEmbedding, action: StmtConversionContext.() -> R): R =
        copy(creationPathFacts = creationPathFacts + fact).action()

    override fun <R> withCallSite(
        call: FirElement, operands: List<FirExpression?>?, action: StmtConversionContext.() -> R,
    ): R = copy(callSite = call, writtenOperands = operands).action()

    override fun <R> withLibraryEntry(parameter: FirValueParameterSymbol, action: StmtConversionContext.() -> R): R =
        copy(libraryEntries = libraryEntries + parameter).action()

    override fun <R> withWhenSubject(subject: VariableEmbedding?, value: ExpEmbedding?, action: StmtConversionContext.() -> R): R =
        copy(whenSubject = subject, creationPathAliases =
            if (subject != null && value != null) creationPathAliases + (subject.name to value) else creationPathAliases).action()

    override fun <R> withCheckedSafeCallSubject(subject: ExpEmbedding?, action: StmtConversionContext.() -> R): R =
        copy(checkedSafeCallSubject = subject).action()

    override fun <R> withExceptionEscape(escape: ThrowsConditionCheck?, action: StmtConversionContext.() -> R): R =
        copy(exceptionEscape = escape).action()

    override fun <R> withExceptionalPostconditions(
        postconditions: Map<FirFunctionCall, ExceptionalPostcondition>, action: StmtConversionContext.() -> R,
    ): R = copy(exceptionalPostconditions = postconditions).action()

    override fun <R> withoutExceptionalExits(action: StmtConversionContext.() -> R): R =
        copy(activeCatchLabels = emptyList(), exceptionEscape = null, exceptionalPostconditions = emptyMap()).action()

    override fun <R> withOldState(state: OldState, action: StmtConversionContext.() -> R): R = copy(oldState = state).action()

    override fun <R> withoutCheckedModes(action: StmtConversionContext.() -> R): R = copy(lacksCheckedModes = true).action()

    override fun <R> withSpecification(action: StmtConversionContext.() -> R): R =
        copy(inSpecification = true, inlinesIntoSpecification = true).action()

    override fun <R> withActiveCatchLabels(labels: List<HandlerLabels>, action: StmtConversionContext.() -> R): R =
        copy(activeCatchLabels = activeCatchLabels + labels).action()

    override fun <R> withCatches(
        catches: List<FirCatch>,
        action: StmtConversionContext.(catchBlockListData: CatchBlockListData) -> R,
    ): Pair<CatchBlockListData, R> {
        val newCatchLabels = catches.map { LabelEmbedding(catchLabelNameProducer.getFresh()) }
        val exitLabel = LabelEmbedding(tryExitLabelNameProducer.getFresh())
        val ctx = copy(activeCatchLabels = activeCatchLabels + newCatchLabels.map { HandlerLabels(it) })
        val catchBlockListData =
            CatchBlockListData(
                exitLabel,
                newCatchLabels.zip(catches).map { (label, firCatch) -> CatchBlockData(label, firCatch) })
        val result = ctx.action(catchBlockListData)
        return Pair(catchBlockListData, result)
    }

    private fun <R> withNewScopeImpl(needsScope: Boolean = true, action: StmtConverter.() -> R): R {
        val newScopeIndex = if (needsScope) scopeIndexProducer.getFresh() else ScopeIndex.NoScope
        val inner = copy(scopeIndex = newScopeIndex)
        var result: R? = null
        inner.withScopeImpl(newScopeIndex) { result = inner.action() }
        return result!!
    }
}
