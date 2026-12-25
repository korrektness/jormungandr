/*
 * Copyright 2010-2025 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.purity

import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.LabelEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.*

/**
 * @param admitsInlinedCalls whether an inlined call counts as pure when its body is: its uninitialized result
 * variable, its body, the returns to its label and the invariants inhaled for its result. Only an expression that is
 * linearized as statements can hold one.
 */
internal open class ExprPurityVisitor(
    private val admitsInlinedCalls: Boolean = false,
    val declaredVariables: MutableSet<VariableEmbedding> = mutableSetOf(),
) : ExpVisitor<Boolean> {
    private val inlinedReturnLabels = mutableSetOf<LabelEmbedding>()

    /* ————— pure nodes ————— */
    override fun visitUnitLit(e: UnitLit) = true

    /** Pure, because it has no value and a specification, which runs no code, forgets nothing. */
    override fun visitForgetSharedState(e: ForgetSharedState) = true
    override fun visitCheckSharedLaws(e: CheckSharedLaws) = true
    override fun visitForgettingRead(e: ForgettingRead) = e.allChildrenPure(this)

    /** Pure so that a pure body or a specification with an unsupported construct reports only that construct. */
    override fun visitUnsupportedPlaceholder(e: UnsupportedPlaceholder) = true
    override fun visitOpaqueExpression(e: OpaqueExpression) = false
    override fun visitFunctionCall(e: FunctionCall) = e.allChildrenPure(this)
    override fun visitDeclare(e: Declare): Boolean {
        val pure = e.initializer?.accept(this) ?: admitsInlinedCalls
        if (pure) declaredVariables.add(e.variable)
        return pure
    }
    override fun visitLiteralEmbedding(e: LiteralEmbedding) = true
    override fun visitPermissionLit(e: PermissionLit) = true
    override fun visitExpWrapper(e: ExpWrapper) = true
    override fun visitRepresentationObserverCall(e: RepresentationObserverCall) = e.args.all { it.accept(this) }
    override fun visitVariableEmbedding(e: VariableEmbedding) = true
    override fun visitAssign(e: Assign): Boolean =
        e.lhs.ignoringMetaNodes() is VariableEmbedding && declaredVariables.contains(e.lhs.ignoringMetaNodes()) &&
                e.rhs.accept(this)

    /* ————— structural nodes without side effects ————— */
    override fun visitReturn(e: Return) =
        (!admitsInlinedCalls || e.target.label in inlinedReturnLabels) && e.allChildrenPure(this)
    override fun visitBlock(e: Block) = e.allChildrenPure(this)
    override fun visitBinaryOperatorExpEmbedding(e: BinaryOperatorExpEmbedding) = e.allChildrenPure(this)
    override fun visitSequentialAnd(e: SequentialAnd) = e.allChildrenPure(this)
    override fun visitSequentialOr(e: SequentialOr) = e.allChildrenPure(this)
    override fun visitEqCmp(e: EqCmp) = e.allChildrenPure(this)
    override fun visitNeCmp(e: NeCmp) = e.allChildrenPure(this)
    override fun visitIdentityCmp(e: IdentityCmp) = e.allChildrenPure(this)
    override fun visitObjectEquality(e: ObjectEquality) = e.specified.accept(this)
    override fun visitEqualsRelation(e: EqualsRelation) = e.allChildrenPure(this)
    override fun visitLawfulHash(e: LawfulHash) = e.allChildrenPure(this)
    override fun visitComparableOrder(e: ComparableOrder) = e.allChildrenPure(this)
    override fun visitFixedEqualityTest(e: FixedEqualityTest) = e.allChildrenPure(this)
    override fun visitPureCallbackApplication(e: PureCallbackApplication) = e.allChildrenPure(this)
    override fun visitFloatingOperation(e: FloatingOperation) = e.allChildrenPure(this)
    override fun visitUnaryOperatorExpEmbedding(e: UnaryOperatorExpEmbedding) = e.allChildrenPure(this)
    override fun visitWithPosition(e: WithPosition) = e.allChildrenPure(this)
    override fun visitInjectionBasedExpEmbedding(e: InjectionBasedExpEmbedding) = e.allChildrenPure(this)
    override fun visitSharingContext(e: SharingContext) = e.allChildrenPure(this)
    override fun visitIf(e: If) = e.allChildrenPure(this)
    override fun visitElvis(e: Elvis) = e.allChildrenPure(this)
    override fun visitFieldAccess(e: FieldAccess): Boolean = e.allChildrenPure(this)
    override fun visitUniqueValAccess(e: UniqueValAccess): Boolean = e.allChildrenPure(this)
    override fun visitPrimitiveFieldAccess(e: PrimitiveFieldAccess): Boolean = e.allChildrenPure(this)
    override fun visitIs(e: Is) = e.allChildrenPure(this)
    override fun visitCast(e: Cast): Boolean = e.allChildrenPure(this)
    override fun visitCheckedCast(e: CheckedCast): Boolean = e.allChildrenPure(this)
    override fun visitShared(e: Shared) = e.allChildrenPure(this)
    override fun visitForAllEmbedding(e: ForAllEmbedding) = e.allChildrenPure(this)
    override fun visitExistsEmbedding(e: ExistsEmbedding) = e.allChildrenPure(this)
    override fun visitOld(e: Old) = e.allChildrenPure(this)
    override fun visitGenericArraySize(e: GenericArraySize) = e.allChildrenPure(this)
    override fun visitGenericArrayAllNull(e: GenericArrayAllNull) = e.allChildrenPure(this)
    override fun visitGenericArrayGet(e: GenericArrayGet) = e.allChildrenPure(this)
    override fun visitArrayIndexOf(e: ArrayIndexOf) = e.allChildrenPure(this)
    override fun visitGenericArraySet(e: GenericArraySet): Boolean = false
    override fun visitArrayBulkUpdate(e: ArrayBulkUpdate): Boolean = false
    override fun visitPrimitiveArraySize(e: PrimitiveArraySize) = e.allChildrenPure(this)
    override fun visitPrimitiveArrayAllZero(e: PrimitiveArrayAllZero) = e.allChildrenPure(this)
    override fun visitOwnerMarkQuery(e: OwnerMarkQuery) = e.allChildrenPure(this)
    override fun visitIntArrayContents(e: IntArrayContents) = e.allChildrenPure(this)
    override fun visitIterationSequenceContains(e: IterationSequenceContains) = e.allChildrenPure(this)
    override fun visitIterationSequenceGet(e: IterationSequenceGet) = e.allChildrenPure(this)
    override fun visitUnmatchedWhen(e: UnmatchedWhen) = e.allChildrenPure(this)
    override fun visitIterationSequenceOf(e: IterationSequenceOf) = e.allChildrenPure(this)
    override fun visitMultisetOf(e: MultisetOf) = e.allChildrenPure(this)
    override fun visitPrimitiveArrayGet(e: PrimitiveArrayGet) = e.allChildrenPure(this)
    override fun visitStringBuilderLength(e: StringBuilderLength) = e.allChildrenPure(this)
    override fun visitStringBuilderToString(e: StringBuilderToString) = e.allChildrenPure(this)

    /* ————— impure nodes ————— */
    override fun visitSafeCast(e: SafeCast) = e.allChildrenPure(this)
    override fun visitFunctionExp(e: FunctionExp): Boolean {
        if (!admitsInlinedCalls || e.signature != null) return false
        inlinedReturnLabels.add(e.returnLabel)
        return e.allChildrenPure(this)
    }
    override fun visitInlineCall(e: InlineCall): Boolean {
        if (!admitsInlinedCalls) return false
        declaredVariables.add(e.returnVariable)
        return e.allChildrenPure(this)
    }
    override fun visitLambdaExp(e: LambdaExp) = false
    override fun visitCallableReferenceValue(e: CallableReferenceValue) = false
    override fun visitInvocation(e: Invocation): Boolean = when (val target = e.target) {
        InvocationTarget.FunctionValue, is InvocationTarget.Method -> false
        is InvocationTarget.Unmodelled ->
            target.sharedState != UnmodelledSharedState.Library && !target.mayWrite && e.exit == null && e.allChildrenPure(this)
    }
    override fun visitBindOwnedField(e: BindOwnedField): Boolean = false
    override fun visitAllocateObject(e: AllocateObject): Boolean = false
    override fun visitEstablishConstruction(e: EstablishConstruction): Boolean = false
    override fun visitInhaleDirect(e: InhaleDirect): Boolean = false
    override fun visitUnreachable(e: Unreachable) = false
    override fun visitThrowsConditionCheck(e: ThrowsConditionCheck) = false
    override fun visitUnmodeledEffect(e: UnmodeledEffect): Boolean = false
    override fun visitAssert(e: Assert): Boolean = false
    override fun visitRefute(e: Refute): Boolean = false
    override fun visitLemmaCall(e: LemmaCall): Boolean = false
    override fun visitFieldModification(e: FieldModification): Boolean = false
    override fun visitGoto(e: Goto): Boolean = false
    override fun visitGotoChainNode(e: GotoChainNode): Boolean = false
    override fun visitTryFinally(e: TryFinally): Boolean = false
    override fun visitWhile(e: While): Boolean = false
    override fun visitNonDeterministically(e: NonDeterministically): Boolean = false
    override fun visitInhaleInvariants(e: InhaleInvariants): Boolean =
        (admitsInlinedCalls || e.exp is SafeCast || e.exp.isSharedArrayElement()) && e.exp.accept(this)
    override fun visitFieldAccessPermissions(e: FieldAccessPermissions): Boolean = false
    override fun visitPredicateAccessPermissions(e: PredicateAccessPermissions): Boolean = false
    override fun visitLabelExp(e: LabelExp): Boolean = false
    override fun visitAccEmbedding(e: AccEmbedding): Boolean = false
    override fun visitFold(e: Fold): Boolean = false
    override fun visitUnfold(e: Unfold): Boolean = false
    override fun visitPrimitiveArraySet(e: PrimitiveArraySet): Boolean = false
    override fun visitPrimitiveArrayInit(e: PrimitiveArrayInit): Boolean = false
    override fun visitCollectionListAllocation(e: CollectionListAllocation): Boolean = false
    override fun visitUnconstrainedOwnedValue(e: UnconstrainedOwnedValue): Boolean = false
    override fun visitVarargArray(e: VarargArray): Boolean = false
    override fun visitStringBuilderAppend(e: StringBuilderAppend): Boolean = false
    override fun visitStringBuilderClear(e: StringBuilderClear): Boolean = false
}

/** Array predicates own slots, not the objects stored in them. */
internal fun ExpEmbedding.isSharedArrayElement(): Boolean = when (this) {
    is GenericArrayGet -> receiverOwned || held
    is Cast -> inner.isSharedArrayElement()
    is InhaleInvariants -> exp.isSharedArrayElement()
    is WithPosition -> inner.isSharedArrayElement()
    else -> false
}

internal fun ExpEmbedding.allChildrenPure(v: ExprPurityVisitor): Boolean =
    children().all { it.accept(v) }
