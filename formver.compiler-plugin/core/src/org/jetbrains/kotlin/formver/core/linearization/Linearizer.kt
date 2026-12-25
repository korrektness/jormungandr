/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.ChangedObject
import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.embeddings.properties.UniqueValStep
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.AccessPolicy
import org.jetbrains.kotlin.formver.core.conversion.ReturnTarget
import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.embeddings.callables.SpecialMethods
import org.jetbrains.kotlin.formver.core.embeddings.expression.AnonymousVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.LoopVariant
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.toLink
import org.jetbrains.kotlin.formver.core.embeddings.toViperGoto
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.domains.NewObjectDomain
import org.jetbrains.kotlin.formver.core.domains.SharedStateDomain
import org.jetbrains.kotlin.formver.core.domains.PublishedDomain
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.PermExp
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.Var

/** The effect of a call on the shared state: with [changed], only these existing objects change. */
data class CallEffect(val changed: List<ChangedObject>?)

/**
 * Standard context for linearization.
 */
data class Linearizer(
    val state: SharedLinearizationState,
    val seqnBuilder: SeqnBuilder,
    override val source: KtSourceElement?,
    override val typeResolver: TypeResolver,
    override val foldState: FoldState? = null,
    val stmtModifierTracker: StmtModifierTracker? = null,
    override val equalityEvaluation: EqualityEvaluation = EqualityEvaluation.EXECUTED,
    /** The objects that the `changes` clause of the linearized function lists, or `null` without a clause. */
    val allowedChanges: List<Exp>? = null,
    private val callEffect: CallEffect? = null,
) : LinearizationContext {
    override fun forSpecification(): LinearizationContext = copy(equalityEvaluation = EqualityEvaluation.SPECIFIED)

    override val logicOperatorPolicy: LogicOperatorPolicy
        get() = LogicOperatorPolicy.CONVERT_TO_IF

    override val jumpInterceptors: MutableList<JumpInterceptor>
        get() = state.jumpInterceptors

    override val loopVariants: MutableMap<SymbolicName, LoopVariant>
        get() = state.loopVariants

    override val termination: MethodTermination?
        get() = state.termination

    override val returnSites: ReturnSites?
        get() = state.returnSites

    override fun freshAnonVar(type: TypeEmbedding): AnonymousVariableEmbedding {
        val variable = state.freshAnonVar(type)
        addDeclaration(variable.toLocalVarDecl())
        return variable
    }

    override fun freshViperVar(type: Type): Var = Var(state.freshAnonVar(buildType { unit() }).name, type)

    override fun asBlock(action: LinearizationContext.() -> Unit): Stmt.Seqn {
        val newBuilder = SeqnBuilder(source)
        copy(seqnBuilder = newBuilder).action()
        state.closedLocals += newBuilder.block.declaredVariables()
        return newBuilder.block
    }

    override fun asContinuation(block: Stmt.Seqn, action: LinearizationContext.() -> Unit): Stmt.Seqn {
        val reopened = block.declaredVariables()
        state.closedLocals -= reopened
        return asBlock(action).also { state.closedLocals += reopened }
    }

    private fun Stmt.Seqn.declaredVariables(): Set<SymbolicName> =
        scopedSeqnDeclarations.filterIsInstance<Declaration.LocalVarDecl>().mapTo(mutableSetOf()) { it.name }

    override fun isInScope(variable: VariableEmbedding): Boolean = variable.name !in state.closedLocals

    override fun <R> withPosition(newSource: KtSourceElement, action: LinearizationContext.() -> R): R =
        copy(source = newSource).action()

    override fun addStatement(buildStmt: LinearizationContext.() -> Stmt) {
        val addStatementContext = object : AddStatementContext {
            override val position: Position = source.asPosition
            override fun addImmediateStatement(statement: Stmt) {
                seqnBuilder.addStatement(statement)
            }
        }
        val newTracker = StmtModifierTracker()
        val stmt = copy(stmtModifierTracker = newTracker).buildStmt()
        newTracker.applyOnEntry(addStatementContext)
        seqnBuilder.addStatement(stmt)
        newTracker.applyOnExit(addStatementContext)
        if (stmt is Stmt.FieldAssign) forgetSharedVersion()
    }

    override fun addDeclaration(decl: Declaration) {
        seqnBuilder.addDeclaration(decl)
    }

    override fun store(lhs: VariableEmbedding, rhs: Linearizable) {
        val lhsViper = lhs.toViperExp(this)
        val rhsViper = rhs.toViper(this)
        addStatement { Stmt.assign(lhsViper, rhsViper, source.asPosition) }
    }

    override fun addReturn(returnExp: Linearizable, target: ReturnTarget) {
        returnExp.toViperStoringIn(target.variable, this)
        val returnLabel = target.label ?: throw SnaktInternalException(null, "Return target without label")
        addStatement { returnLabel.toLink().toViperGoto(this) }
    }

    override fun addBranch(
        condition: Linearizable,
        thenBranch: Linearizable,
        elseBranch: Linearizable,
        result: VariableEmbedding?
    ) =
        addStatement {
            val condViper = condition.toViperBuiltinType(this)
            val (thenViper, elseViper) = branchBlocks(
                { thenBranch.toViperMaybeStoringIn(result, this) },
                { elseBranch.toViperMaybeStoringIn(result, this) },
            )
            Stmt.If(condViper, thenViper, elseViper, source.asPosition)
        }

    override fun addFieldAccess(
        receiver: Linearizable,
        receiverType: TypeEmbedding,
        field: FieldEmbedding,
        receiverPath: OwnedPath?,
    ): Exp {
        val result = freshAnonVar(field.type)
        addFieldAccessStoringIn(receiver, receiverType, field, result, receiverPath)
        return result.toViperExp(this)
    }

    override val holdsSharedState: Boolean
        get() = typeResolver.sharedColumns.permissions.isNotEmpty()

    override val sharedOwned: Boolean
        get() = state.sharedOwned

    override val checksChanges: Boolean
        get() = allowedChanges != null

    override fun checkChange(subject: Exp) {
        val allowed = allowedChanges ?: return
        val pos = source.asPosition
        val isNew: Exp = NewObjectDomain.isNew.toFuncApp(listOf(subject), pos)
        val condition = allowed.fold(isNew) { any, target -> Exp.Or(any, Exp.EqCmp(subject, target, pos), pos) }
        addStatement { Stmt.Assert(condition, pos, SourceRole.Proof(KotlinCondition.ProofClause.CHANGES).asInfo) }
    }

    override fun checkUnknownChange() {
        if (allowedChanges == null) return
        addStatement {
            Stmt.Assert(Exp.BoolLit(false, source.asPosition), source.asPosition, SourceRole.Proof(KotlinCondition.ProofClause.UNKNOWN_CHANGE).asInfo)
        }
    }

    override fun assumeNew(value: Exp) {
        if (allowedChanges == null) return
        addStatement { Stmt.Inhale(NewObjectDomain.isNew.toFuncApp(listOf(value), source.asPosition), source.asPosition) }
    }

    override fun withCallEffect(changed: List<ChangedObject>?, action: LinearizationContext.() -> Unit) =
        copy(callEffect = CallEffect(changed)).action()

    override fun saveColumns(): (List<ChangedObject>) -> Unit {
        val frames = typeResolver.sharedColumns.frames { it.pretype.name in typeResolver.nominalClassChains }.map { (column, frame) ->
            saved(column) to frame
        }
        return { changed ->
            frames.forEach { (before, frame) -> addStatement { Stmt.Inhale(frame(before, changed), source.asPosition) } }
        }
    }

    override fun saveUnchangedColumns(): () -> Unit {
        val columns = typeResolver.sharedColumns.values.map { it to saved(it) }
        return { columns.forEach { (column, before) -> addStatement { Stmt.Inhale(Exp.EqCmp(column, before, source.asPosition), source.asPosition) } } }
    }

    override fun markSharedOwned() {
        state.sharedOwned = true
    }

    override fun forgetForOwned() {
        markSharedOwned()
        forgetColumns()
    }

    override fun forgetSharedState() {
        if (callEffect == null) checkUnknownChange()
        val frame = callEffect?.changed?.let { changed -> saveColumns() to changed }
        forgetColumns()
        frame?.let { (assumeFrame, changed) -> assumeFrame(changed) }
    }

    private fun forgetColumns() {
        val columns = typeResolver.sharedColumns
        val permissions = columns.permissions.reduceOrNull { left, right -> Exp.And(left, right) } ?: return
        checkSharedLaws()
        val grows = savePublished()
        addStatement { Stmt.Exhale(permissions, source.asPosition) }
        addStatement { Stmt.Inhale(permissions, source.asPosition) }
        (columns.lawConditions() + listOfNotNull(grows)).forEach { addStatement { Stmt.Inhale(it, source.asPosition) } }
    }

    override fun keepingSharedState(action: () -> Unit) {
        val position = source.asPosition
        val saved = typeResolver.sharedColumns.fieldsWithoutVersion.map { field ->
            val column = SharedStateDomain.root().fieldAccess(field, position)
            val before = freshViperVar(field.type)
            addDeclaration(before.decl())
            addStatement { Stmt.assign(before.use(), column, position) }
            column to before
        }
        action()
        saved.forEach { (column, before) -> addStatement { Stmt.FieldAssign(column, before.use(), position) } }
    }

    override fun forgetSharedVersion() {
        val access = typeResolver.sharedColumns.versionAccess(PermExp.FullPerm()) ?: return
        addStatement { Stmt.Exhale(access, source.asPosition) }
        addStatement { Stmt.Inhale(access, source.asPosition) }
    }

    override fun savePublished(): Exp? {
        val current = typeResolver.sharedColumns.published(source.asPosition) ?: return null
        val before = freshViperVar(PublishedDomain.setType)
        addDeclaration(before.decl())
        addStatement { Stmt.assign(before.use(), current, source.asPosition) }
        return PublishedDomain.grows(before.use(), current)
    }

    override fun checkSharedLaws() {
        typeResolver.sharedColumns.writtenLawConditions(state.lawWrites, source.asPosition).forEach { condition ->
            addStatement { Stmt.Assert(condition, source.asPosition, condition.info) }
        }
        typeResolver.sharedColumns.lawConsequences.forEach { addStatement { Stmt.Inhale(it, source.asPosition) } }
    }

    override fun recordSharedWrite(field: FieldEmbedding) {
        val columns = typeResolver.sharedColumns
        if (columns.isLawBound(field)) state.lawWrites += columns.columnNameOf(field) to source.asPosition
    }

    override fun recordSharedWrite(elements: ElementColumn) {
        val columns = typeResolver.sharedColumns
        if (columns.isLawBound(elements)) state.lawWrites += columns.columnNameOf(elements) to source.asPosition
    }

    override fun recordSharedConstruction(names: Set<SymbolicName>) {
        names.forEach { state.lawWrites += it to source.asPosition }
    }

    override fun publish(value: Exp, vararg types: TypeEmbedding) {
        val columns = typeResolver.sharedColumns
        if (types.any(columns::mayHaveLaws)) addStatement { Stmt.Inhale(columns.isPublished(value, source.asPosition), source.asPosition) }
    }

    override fun addSharedRead(receiver: Linearizable, field: FieldEmbedding, result: VariableEmbedding?): Exp? {
        if (!typeResolver.sharedColumns.tracks(field)) return null
        val receiverViper = receiver.toViper(this)
        field.containingClass?.let { publish(receiverViper, it.asTypeEmbedding()) }
        val target = result ?: freshAnonVar(field.type)
        val value = typeResolver.sharedColumns.valueOf(receiverViper, field, source.asPosition)
        addStatement { Stmt.assign(target.toLocalVarUse(), value, source.asPosition) }
        return target.toViperExp(this)
    }

    override fun addSharedElementRead(array: Exp, elements: ElementColumn, index: Exp, type: TypeEmbedding): Exp? {
        val value = typeResolver.sharedColumns.elementOf(array, elements, index, type, source.asPosition) ?: return null
        return inTemporary(value, type)
    }

    override fun addSharedArraySearch(array: Exp, arrayClass: PrimitiveArrayEmbedding?, value: Exp, elementType: TypeEmbedding): Exp? =
        typeResolver.sharedIndexOf(array, arrayClass, value, elementType, source.asPosition)?.let { inTemporary(it, buildType { int() }) }

    private fun inTemporary(value: Exp, type: TypeEmbedding): Exp {
        val result = freshAnonVar(type)
        addStatement { Stmt.assign(result.toLocalVarUse(), value, source.asPosition) }
        return result.toViperExp(this)
    }

    override fun addModifier(mod: StmtModifier) {
        stmtModifierTracker?.add(mod) ?: error("Not in a statement")
    }

    override fun addFieldAccessStoringIn(
        receiver: Linearizable,
        receiverType: TypeEmbedding,
        field: FieldEmbedding,
        result: VariableEmbedding,
        receiverPath: OwnedPath?,
    ) {
        addStatement {
            val accessIsManual = with(typeResolver) { (receiverType.pretype as? ClassTypeEmbedding)?.isManual ?: false }
            if (field.accessPolicy == AccessPolicy.BY_RECEIVER_UNIQUENESS && !accessIsManual && receiverPath == null) {
                receiver.toViperUnusedResult(this)
                SpecialMethods.havocMethod.toMethodCall(
                    listOf(field.type.runtimeType),
                    listOf(result.toLocalVarUse())
                )
            } else {
                val receiverViper = receiver.toViper(this)
                receiverPath?.let { foldState?.open(this, it, field) }
                Stmt.assign(
                    result.toLocalVarUse(), Exp.FieldAccess(receiverViper, field.toViper(), source.asPosition)
                )
            }
        }
    }

    override fun addUniqueValAccess(receiver: Linearizable, receiverType: TypeEmbedding, step: UniqueValStep, owned: Boolean, receiverPath: OwnedPath?): Exp =
        step.valueOf(receiver.toViper(this), source.asPosition)

    override fun addOwnedRead(predicate: Exp.PredicateAccess, value: Exp, type: TypeEmbedding, ownerPath: OwnedPath?, valueIsReference: Boolean): Exp {
        val result = freshAnonVar(type)
        if (ownerPath == null) {
            addStatement { SpecialMethods.havocMethod.toMethodCall(listOf(result.type.runtimeType), listOf(result.toLocalVarUse())) }
        } else {
            foldState?.openOwn(this, ownerPath)
            addStatement { Stmt.assign(result.toLocalVarUse(), if (valueIsReference) value else type.injection.toRef(value, pos = source.asPosition)) }
        }
        return result.toViperExp(this)
    }

    override fun resolveVariableName(name: SymbolicName): SymbolicName = name
}
