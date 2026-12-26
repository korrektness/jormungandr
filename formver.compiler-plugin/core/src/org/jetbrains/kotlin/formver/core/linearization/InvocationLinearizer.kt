/*
 * Copyright 2010-2025 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.takesOwnership
import org.jetbrains.kotlin.formver.core.conversion.Evidence
import org.jetbrains.kotlin.formver.core.conversion.keepsSharedState
import org.jetbrains.kotlin.formver.core.conversion.sharesConstructed
import org.jetbrains.kotlin.formver.core.conversion.isInMarkedClass
import org.jetbrains.kotlin.formver.core.conversion.isTokenSlot
import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.embeddings.types.StringBuilderEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.CharTypeEmbedding
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.constructedOpen
import org.jetbrains.kotlin.formver.core.conversion.SharedAccess
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.*
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.callables.toMethodCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.ge
import org.jetbrains.kotlin.formver.viper.ast.le

/** Linearizes an [Invocation], whose operands [visitor] linearizes. */
internal class InvocationLinearizer(private val visitor: LinearizationVisitor) {
    private fun ExpEmbedding.linearize(): Linearizable = accept(visitor)

    fun invocation(e: Invocation): Linearizable = when (val target = e.target) {
        InvocationTarget.FunctionValue, is InvocationTarget.Method -> valuedInvocation(e)
        is InvocationTarget.Unmodelled -> unitInvocation(e) { UnmodelledSteps(e, target, it) }
        is InvocationTarget.PropertyWrite -> unitInvocation(e) {
            if (target.dropsWrite) SharedPropertyWriteSteps(e, target, it) else FieldWriteSteps(e, target, it)
        }
        is InvocationTarget.ElementWrite -> unitInvocation(e) { ElementWriteSteps(e, target, it) }
        is InvocationTarget.BuilderWrite -> returningInvocation(e) { BuilderWriteSteps(e, target, it) }
        is InvocationTarget.ArrayBulkWrite -> returningInvocation(e) { ArrayBulkWriteSteps(e, target, it) }
    }

    /** A store whose result is an operand or `Unit`, which runs whether or not the result is used. */
    private fun returningInvocation(e: Invocation, steps: (LinearizationContext) -> ReturningSteps): Linearizable =
        object : DirectResultLinearizable(e, visitor) {
            override fun toViper(ctx: LinearizationContext): Exp = steps(ctx).also { it.run() }.result

            override fun toViperUnusedResult(ctx: LinearizationContext) {
                toViper(ctx)
            }
        }

    private fun unitInvocation(e: Invocation, steps: (LinearizationContext) -> InvocationSteps): Linearizable =
        object : UnitResultLinearizable(e) {
            override fun toViperUnusedResult(ctx: LinearizationContext) = steps(ctx).run()
        }

    private fun valuedInvocation(e: Invocation): Linearizable = object : StoredResultLinearizable(e) {
        override fun toViper(ctx: LinearizationContext): Exp {
            val result = ctx.freshAnonVar(e.type)
            steps(ctx, result).run()
            return result.toViperExp(ctx)
        }

        override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) = when (e.target) {
            InvocationTarget.FunctionValue -> ctx.store(result, this)
            is InvocationTarget.Method, is InvocationTarget.Unmodelled, is InvocationTarget.Write,
            is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> steps(ctx, result).run()
        }

        private fun steps(ctx: LinearizationContext, result: VariableEmbedding): InvocationSteps = when (val target = e.target) {
            InvocationTarget.FunctionValue -> FunctionValueSteps(e, ctx, result)
            is InvocationTarget.Method -> MethodSteps(e, target, ctx, result)
            is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> error("An invocation of $target has no value to store.")
        }
    }

    /**
     * Linearizes the [Invocation] [e] once, in the one order of its steps. A target fills in
     * the steps, and cannot reorder them:
     *
     * 1. [evaluateOperand] for each operand, whose value carries its null checks, from left to right;
     * 2. reject an operand that the callee may keep and that may have another owner by now;
     * 3. [checkPreconditions]: the class laws, or the bounds of an array;
     * 4. [forgetMoved]: what the callee may write through an object that has moved since it was read;
     * 5. [checkChanges] against the caller's `changes` clause;
     * 6. [exitBeforeHandOver]: a throw about which nothing is known;
     * 7. [handOver] the operands to the callee;
     * 8. [exitAfterHandOver]: a throw whose condition or effect needs step 7;
     * 9. [checkTermination]. The exits are nondeterministic and assume nothing where the call goes on, so the check covers
     *    every state in which the call is made;
     * 10. [perform] the call or the store: apply its effect, produce the result and take back what was lent.
     */
    private abstract inner class InvocationSteps(protected val e: Invocation, protected val ctx: LinearizationContext) {
        /** Returns what [operand] may denote before any of the [later] operands are evaluated. */
        protected abstract fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject>
        protected open fun checkPreconditions() {}
        protected open fun forgetMoved(denoted: List<List<DenotedObject>>) {}
        protected abstract fun checkChanges()
        protected abstract fun exitBeforeHandOver()
        protected open fun handOver(denoted: List<List<DenotedObject>>) {}
        protected open fun exitAfterHandOver() {}
        protected open fun checkTermination() {}
        protected abstract fun perform(denoted: List<List<DenotedObject>>)

        fun run() {
            val denoted = visitor.evaluateCallOperands(e.operands, ctx, ::evaluateOperand)
            checkPreconditions()
            forgetMoved(denoted)
            checkChanges()
            exitBeforeHandOver()
            handOver(denoted)
            exitAfterHandOver()
            checkTermination()
            perform(denoted)
        }
    }

    /** The value that [result] has before the call is what the function returns, so nothing may be known about it. */
    private inner class FunctionValueSteps(
        e: Invocation, ctx: LinearizationContext, private val result: VariableEmbedding,
    ) : InvocationSteps(e, ctx) {
        override fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> {
            if (operand.mode == OperandMode.Read) {
                operand.value.linearize().toViperUnusedResult(ctx)
                return emptyList()
            }
            val value = visitor.runUpdatesOfPath(operand.value, ctx)
            value.linearize().toViperUnusedResult(ctx)
            return ctx.objectsOf(value, operand.denotes)
        }

        override fun checkChanges() = ctx.checkUnknownChange()

        override fun exitBeforeHandOver() {
            e.exit?.let { NonDeterministically(it).linearize().toViperUnusedResult(ctx) }
        }

        override fun perform(denoted: List<List<DenotedObject>>) {
            ctx.forgetOwned(denoted.flatten())
            ctx.forgetSharedState()
            result.withInvariants {
                proven = true
            }.linearize().toViper(ctx)
        }
    }

    private inner class MethodSteps(
        e: Invocation, private val target: InvocationTarget.Method, ctx: LinearizationContext,
        private val result: VariableEmbedding,
    ) : InvocationSteps(e, ctx) {
        private val callable = target.callable
        private val formals = callable.formalArgs
        private val args = mutableListOf<ExpEmbedding>()
        private val values = mutableListOf<Exp>()
        private lateinit var effect: CallChanges
        private lateinit var freshLoans: List<Triple<Int, ClassTypeEmbedding, ClassTypeEmbedding>>
        private lateinit var heldArgs: List<HeldArgument>

        private fun lendsShared(formal: VariableEmbedding) = ctx.foldState?.lendsShared(formal) == true

        override fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> {
            val value = visitor.runUpdatesOfPath(operand.value, ctx)
            args += value
            val (argument, denoted) = visitor.evaluateCallArgument(operand, value, later, ctx)
            values += ctx.termination?.captureArgument(callable.symbol, argument, ctx) ?: argument
            return denoted
        }

        override fun checkPreconditions() = ctx.checkSharedLaws()

        override fun forgetMoved(denoted: List<List<DenotedObject>>) = ctx.forgetIfMoved(
            denoted.zip(formals).filter { (_, formal) -> !formal.isHeldFormal && lendsShared(formal) }.flatMap { it.first })

        override fun checkChanges() {
            effect = ctx.callChanges(target, args, values)
        }

        override fun exitBeforeHandOver() {
            if (callable.throwsCondition == null) e.exit?.let { exit ->
                effect.onException { NonDeterministically(exit).linearize().toViperUnusedResult(this) }
            }
        }

        override fun handOver(denoted: List<List<DenotedObject>>) {
            freshLoans = ctx.coerceFreshArguments(args, formals, values)
            val lentShared = args.zip(formals).filter { (_, formal) -> lendsShared(formal) }.map { it.first }
            lentShared.forEach { ctx.establishLaws(it) }
            e.operands.zip(formals).forEach { (operand, formal) -> if (formal.isHeldFormal) ctx.establishHolderLaws(operand) }
            heldArgs = ctx.heldPaths(e.operands.zip(args) { operand, value -> operand.copy(value = value) }, formals)
            for ((path, formal, mode) in heldArgs) {
                when {
                    mode.takesOwnership -> ctx.exposeFor(path, formal)
                    isLoan(formal, mode) -> if (ctx.foldState?.isConstructionRoot(path) == true) ctx.foldState?.tidy(ctx, path)
                        else ctx.foldState?.close(ctx, path)
                }
            }
            val sharedLoans = heldArgs.filter { !it.formal.isHeldFormal && lendsShared(it.formal) }.map { it.path }
            ctx.forgetYieldedOwned(lentShared, operands = e.operands.map { it.value }, stored = sharedLoans)
            heldArgs.filter { it.formal.isHeldFormal }.forEach { ctx.foldState?.shareHeldElements(ctx, it.path) }
            sharedLoans.forEach { ctx.foldState?.shareElements(ctx, it) }
            args.forEachIndexed { index, arg ->
                val formal = formals[index]
                if (!e.operands[index].mode.takesOwnership) ctx.publish(values[index], arg.type, formal.type)
                if (lendsShared(formal)) ctx.shareNewObject(arg, values[index])
            }
        }

        override fun exitAfterHandOver() {
            val throwsCondition = callable.throwsCondition ?: return
            val exit = e.exit ?: return
            ctx.addStatement {
                val choice = ctx.freshAnonVar { boolean() }
                val (thrown, skip) = ctx.branchBlocks({
                    addStatement {
                        Stmt.Inhale(Exp.FuncApp(throwsCondition, values, Type.Bool, source.asPosition,
                            SourceRole.ThrowsAssumption.asInfo), source.asPosition, SourceRole.ThrowsAssumption.asInfo)
                    }
                    effect.onException(this) { exit.linearize().toViperUnusedResult(this) }
                }, {})
                Stmt.If(choice.linearize().toViperBuiltinType(ctx), thrown, skip, ctx.source.asPosition)
            }
        }

        override fun checkTermination() {
            ctx.termination?.check(callable.symbol, values, ctx.source.asPosition)?.let { check -> ctx.addStatement { check } }
        }

        override fun perform(denoted: List<List<DenotedObject>>) {
            effect.around(result.toLocalVarUse()) {
                val emit = {
                    addStatement { callable.toMethodCall(values, result.toLocalVarUse(source.asPosition), source.asPosition) }
                }
                if (target.effect.keepsSharedState) keepingSharedState(emit) else emit()
            }
            freshLoans.forEach { (index, from, to) ->
                val restore = ctx.typeResolver.familyRestore(from, to)
                ctx.addFamilyCall(values[index], args[index].type.isNullable, restore)
            }
            if (target.exactConstruction) {
                val pos = ctx.source.asPosition
                ctx.addStatement {
                    Stmt.Inhale(Exp.EqCmp(RuntimeTypeDomain.typeOf(result.toLocalVarUse(pos)), e.type.pretype.runtimeType), pos)
                }
            }
            callable.constructedOpen?.let { constructed ->
                val shape = ctx.typeResolver.sharedColumns.marks.shapes[constructed].takeIf { callable.sharesConstructed }
                if (shape == null) ctx.foldConstructed(result, constructed) else ctx.shareConstructed(result.toLocalVarUse(), shape)
            }
            val consumed = denoted.indices.flatMap { index ->
                if (e.operands[index].mode == OperandMode.Give && !lendsShared(formals[index])) denoted[index] else emptyList()
            }
            ctx.foldState?.recordUnheldTransfer(consumed)
            ctx.takeBack(heldArgs, returnsOwned = callable.callableType.returnsUnique)
        }
    }

    private inner class UnmodelledSteps(
        e: Invocation, private val target: InvocationTarget.Unmodelled, ctx: LinearizationContext,
    ) : InvocationSteps(e, ctx) {
        override fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> {
            operand.value.linearize().toViperUnusedResult(ctx)
            return if (operand.mode == OperandMode.Read) emptyList() else ctx.objectsOf(operand)
        }

        override fun checkChanges() {}

        override fun exitBeforeHandOver() {}

        override fun handOver(denoted: List<List<DenotedObject>>) {
            ctx.forgetOwned(denoted.zip(e.operands).filter { (_, operand) -> operand.mode == OperandMode.Lend }
                .flatMap { it.first })
            when (target.effect.evidence) {
                Evidence.LIBRARY_CODE -> {
                    val shared = e.operands.drop(1).map { it.value }
                    shared.forEach {
                        ctx.assumeOwnedNew(it)
                        ctx.shareYieldedOwned(it, operands = shared)
                    }
                    ctx.forgetSharedVersion()
                }
                Evidence.GENERATED_COMPARISON -> {
                    val operands = e.operands.map { it.value }
                    operands.forEach { ctx.shareYieldedOwned(it, operands) }
                    ctx.giveUp(denoted.zip(e.operands).filter { (_, operand) -> operand.mode == OperandMode.MayKeep }.flatMap { it.first })
                }
                null, Evidence.PURE_TARGET, Evidence.PLAIN_CONSTRUCTION, Evidence.PLAIN_VALUES, Evidence.STORED_ACCESS, Evidence.THROW -> Unit
            }
        }

        override fun exitAfterHandOver() {
            e.exit?.let { NonDeterministically(it).linearize().toViperUnusedResult(ctx) }
        }

        override fun perform(denoted: List<List<DenotedObject>>) {
            when (target.effect.evidence) {
                null -> ctx.forgetSharedState()
                Evidence.LIBRARY_CODE -> ctx.checkSharedLaws()
                Evidence.PURE_TARGET, Evidence.PLAIN_CONSTRUCTION, Evidence.PLAIN_VALUES, Evidence.STORED_ACCESS, Evidence.THROW,
                Evidence.GENERATED_COMPARISON -> Unit
            }
        }
    }

    /** A write to a field that the program has access to. */
    private inner class FieldWriteSteps(
        e: Invocation, private val target: InvocationTarget.PropertyWrite, ctx: LinearizationContext,
    ) : InvocationSteps(e, ctx) {
        private val path = ctx.writtenReceiverPath(e.operands.first(), target.receiverOwned)
        private val targetOwned = path != null && target.field.isUnique
        private val values = mutableListOf<Exp>()
        private lateinit var newValue: ExpEmbedding
        private var source: OwnedPath? = null

        override fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> {
            if (values.isEmpty()) {
                values += visitor.snapshotBefore(operand.value.linearize().toViper(ctx), later, ctx)
                return emptyList()
            }
            newValue = visitor.runUpdatesOfPath(operand.value, ctx)
            source = ctx.moveSource(newValue, targetOwned)
            values += newValue.linearize().toViper(ctx)
            return ctx.objectsOf(newValue, operand.denotes)
        }

        override fun checkChanges() {
            if (path == null) ctx.checkChange(values.first())
        }

        override fun exitBeforeHandOver() {}

        override fun perform(denoted: List<List<DenotedObject>>) {
            val (receiver, value) = values
            path?.let { ctx.foldState?.open(ctx, it, target.field) }
            ctx.addStatement {
                Stmt.FieldAssign(Exp.FieldAccess(receiver, target.field.toViper()), value, ctx.source.asPosition)
            }
            ctx.finishMove(newValue, source, targetOwned, path?.plus(target.field), value, denoted.last())
            if (target.sharedAccess == SharedAccess.VOLATILE) ctx.forgetSharedState()
        }
    }

    /** A write to a property of an object that the function does not own, which changes at most the shared state. */
    private inner class SharedPropertyWriteSteps(
        e: Invocation, private val target: InvocationTarget.PropertyWrite, ctx: LinearizationContext,
    ) : InvocationSteps(e, ctx) {
        private val columns = ctx.typeResolver.sharedColumns
        private val field = target.field
        private val tracked = target.sharedAccess == SharedAccess.COLUMN && columns.tracks(field)
        private val elements = columns.lawElementsOf(field)
        private var receiver: Exp? = null
        private lateinit var newValue: ExpEmbedding
        private var source: OwnedPath? = null
        private var value: Exp? = null

        init {
            ctx.writtenReceiverPath(e.operands.first(), target.receiverOwned)
        }

        override fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> =
            if (operand === e.operands.first()) evaluateReceiver(operand, later) else evaluateValue(operand)

        private fun evaluateReceiver(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> {
            if (tracked || ctx.checksChanges) receiver = visitor.snapshotBefore(with(visitor) { operand.value.sharedReceiver() }.toViper(ctx), later, ctx)
            else operand.value.linearize().toViperUnusedResult(ctx)
            if (tracked) ctx.publish(receiver!!, operand.value.type)
            return ctx.objectsOf(operand)
        }

        private fun evaluateValue(operand: InvocationOperand): List<DenotedObject> {
            newValue = visitor.runUpdatesOfPath(operand.value, ctx)
            source = ctx.moveSource(newValue, targetOwned = false)
            if (tracked || newValue.isNewObject()) value = newValue.linearize().toViper(ctx)
            else newValue.linearize().toViperUnusedResult(ctx)
            return ctx.objectsOf(newValue, operand.denotes)
        }

        override fun forgetMoved(denoted: List<List<DenotedObject>>) = ctx.forgetIfMoved(denoted.first())

        override fun checkChanges() {
            receiver?.let(ctx::checkChange)
        }

        override fun exitBeforeHandOver() {}

        override fun handOver(denoted: List<List<DenotedObject>>) {
            if (tracked && elements != null) {
                val pos = ctx.source.asPosition
                ctx.addStatement { Stmt.Inhale(columns.holderOf(value!!, pos) eq receiver!!, pos) }
                source?.let { ctx.foldState?.shareHeldElements(ctx, it, holder = receiver!!) }
            }
            ctx.finishMove(newValue, source, targetOwned = false, target = null, stored = value, denoted.last())
        }

        override fun perform(denoted: List<List<DenotedObject>>) {
            val pos = ctx.source.asPosition
            if (receiver != null && value != null && newValue.isNewObject())
                ctx.addStatement { Stmt.Inhale(Exp.NeCmp(receiver!!, value!!, pos), pos) }
            if (tracked) writeColumn(receiver!!, value!!) else ctx.forgetSharedVersion()
            if (target.sharedAccess == SharedAccess.VOLATILE) ctx.forgetSharedState()
        }

        private fun writeColumn(receiver: Exp, value: Exp) {
            field.symbol?.takeIf { it.isInMarkedClass() }?.let { marked ->
                ctx.checkUnfrozen(receiver, marked)
                if (elements != null && source == null && newValue.yieldsFreshUnique()) ctx.shareNewElements(value, elements)
            }
            if (field.isTokenSlot) return ctx.replaceToken(receiver, field, value)
            ctx.addStatement { columns.write(receiver, field, value, ctx.source.asPosition) }
            ctx.recordSharedWrite(field)
        }
    }

    private inner class ElementWriteSteps(
        e: Invocation, private val target: InvocationTarget.ElementWrite, ctx: LinearizationContext,
    ) : InvocationSteps(e, ctx) {
        private val path = ctx.writtenReceiverPath(e.operands.first(), target.receiverOwned)
        private val values = mutableListOf<Exp>()
        private var source: OwnedPath? = null

        override fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> {
            values += when (values.size) {
                0 -> visitor.snapshotBefore(operand.value.linearize().toViper(ctx), later, ctx)
                1 -> visitor.atomicIndex(operand.value, ctx, later)
                else -> {
                    source = ctx.moveSource(target.sourceValue, targetOwned = false)
                    operand.value.linearize().let { if (target.arrayClass == null) it.toViper(ctx) else it.toViperBuiltinType(ctx) }
                }
            }
            return ctx.objectsOf(operand)
        }

        override fun checkPreconditions() =
            ctx.assertInBounds(values[0], values[1], target.arraySymbol, generic = target.arrayClass == null)

        override fun forgetMoved(denoted: List<List<DenotedObject>>) {
            if (path == null) ctx.forgetIfMoved(denoted.first())
        }

        override fun checkChanges() {
            if (path != null) return
            target.markedHolder?.let { ctx.checkUnfrozenHolder(values.first(), it) }
            ctx.checkChange(ctx.typeResolver.sharedColumns.changedBy(values.first(), column))
        }

        override fun exitBeforeHandOver() = visitor.leaveByStoreFailure(target.mayThrow, e.exit, ctx)

        override fun handOver(denoted: List<List<DenotedObject>>) =
            ctx.finishMove(target.sourceValue, source, targetOwned = false, target = null, stored = boxedValue, denoted.last())

        override fun perform(denoted: List<List<DenotedObject>>) {
            val (array, index, value) = values
            if (path == null) return ctx.writeSharedElement(array, column, index, boxedValue)
            ctx.foldState?.openOwn(ctx, path)
            val contents = if (target.arrayClass == null) GenericArrayEmbedding.contentsField else contentsField
            ctx.writeElement(array.fieldAccess(contents, ctx.source.asPosition), index, value, target.pointwise)
        }

        private val column get() = ElementColumn(target.arrayClass, target.held)

        private val boxedValue: Exp
            get() = target.arrayClass?.element?.type?.injection?.toRef(values.last(), pos = ctx.source.asPosition) ?: values.last()
    }

    private abstract inner class ReturningSteps(e: Invocation, ctx: LinearizationContext) : InvocationSteps(e, ctx) {
        /** What the call returns, once [run] has emitted it. */
        abstract val result: Exp
    }

    private inner class BuilderWriteSteps(
        e: Invocation, private val target: InvocationTarget.BuilderWrite, ctx: LinearizationContext,
    ) : ReturningSteps(e, ctx) {
        private val values = mutableListOf<Exp>()
        private var path: OwnedPath? = null
        private var update: Pair<Exp.FieldAccess, Exp>? = null

        override val result: Exp get() = values.first()

        override fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> {
            values += if (values.isEmpty()) visitor.snapshotBefore(operand.value.linearize().toViper(ctx), later, ctx)
                else operand.value.linearize().toViperBuiltinType(ctx)
            return emptyList()
        }

        override fun checkChanges() {
            path = ctx.writtenReceiverPath(e.operands.first(), target.receiverOwned)
            if (path == null) ctx.checkChange(values.first())
        }

        override fun exitBeforeHandOver() {}

        override fun handOver(denoted: List<List<DenotedObject>>) {
            val owned = path ?: return
            ctx.foldState?.openOwn(ctx, owned)
            val pos = ctx.source.asPosition
            val contents = StringBuilderEmbedding.contents(values.first(), pos)
            val appended = values.getOrNull(1)
            update = contents to when {
                appended == null -> Exp.EmptySeq(Type.Int, pos)
                e.operands[1].value.type.pretype == CharTypeEmbedding ->
                    Exp.SeqAppend(contents, Exp.ExplicitSeq(listOf(appended), pos), pos)
                else -> Exp.SeqAppend(contents, appended, pos)
            }
        }

        override fun exitAfterHandOver() {
            val (_, updated) = update ?: return
            val exit = e.exit ?: return
            val fits = Exp.LeCmp(Exp.SeqLength(updated), Exp.IntLit(Int.MAX_VALUE))
            val abnormal = ctx.withFoldStateRestored { asBlock { exit.linearize().toViperUnusedResult(this) } }
            ctx.addStatement { Stmt.If(Exp.Not(fits), abnormal, null, ctx.source.asPosition) }
        }

        override fun perform(denoted: List<List<DenotedObject>>) {
            val (contents, updated) = update ?: return ctx.forgetSharedVersion()
            ctx.addStatement { Stmt.FieldAssign(contents, updated, ctx.source.asPosition) }
        }
    }

    private inner class ArrayBulkWriteSteps(
        e: Invocation, private val target: InvocationTarget.ArrayBulkWrite, ctx: LinearizationContext,
    ) : ReturningSteps(e, ctx) {
        private val source = e.operands.first().value
        private val arguments = e.operands.drop(1).map { it.value }
        private val values = mutableListOf<Exp>()
        private var receiverPath: OwnedPath? = null
        private var destinationPath: OwnedPath? = null
        private lateinit var from: Exp
        private lateinit var count: Exp
        private lateinit var offset: Exp
        private lateinit var contents: Exp

        private val pos get() = ctx.source.asPosition
        private val array get() = values.first()
        private val destination get() = if (target.fills) array else value("destination")!!
        private val writtenPath get() = if (target.fills) receiverPath else destinationPath

        override val result: Exp get() = if (target.fills) RuntimeTypeDomain.unitValue(pos = pos) else destination

        private fun value(parameter: String): Exp? = target.parameters.indexOf(parameter).takeIf { it >= 0 }?.let { values[1 + it] }

        override fun evaluateOperand(operand: InvocationOperand, later: List<ExpEmbedding>): List<DenotedObject> {
            val (value, denoted) = visitor.evaluateCallArgument(operand, operand.value, later, ctx)
            values += value
            return denoted
        }

        override fun checkPreconditions() {
            fun index(parameter: String) = value(parameter)?.let { RuntimeTypeDomain.intInjection.fromRef(it) }
            from = index("startIndex") ?: index("fromIndex") ?: Exp.IntLit(0)
            val size = arraySizeOf(array, target.primitive, pos)
            val to = index("endIndex") ?: index("toIndex") ?: size
            ctx.assertArrayBounds(from ge Exp.IntLit(0), from le to, to le size)
            count = Exp.Sub(to, from, pos)
            offset = if (target.fills) from else index("destinationOffset") ?: Exp.IntLit(0)
            if (target.fills) return
            val destinationSize = arraySizeOf(destination, target.primitive, pos)
            ctx.assertArrayBounds(offset ge Exp.IntLit(0), offset le destinationSize, count le Exp.Sub(destinationSize, offset, pos))
        }

        override fun checkChanges() {
            receiverPath = if (target.fills) ctx.writtenReceiverPath(e.operands.first(), target.arrayOwned) else ctx.ownedReceiverPath(source, target.arrayOwned)
            if (!target.fills) destinationPath = ctx.writtenReceiverPath(target.argument(e.operands, "destination")!!, target.destinationOwned)
            if (writtenPath == null) ctx.checkChange(destination)
        }

        override fun exitBeforeHandOver() = visitor.leaveByStoreFailure(target.mayThrow, e.exit, ctx)

        override fun handOver(denoted: List<List<DenotedObject>>) {
            receiverPath?.let { ctx.foldState?.openOwn(ctx, it) }
            val readsUnowned = receiverPath == null && !target.fills && target.destinationOwned
            contents = if (readsUnowned) ctx.unownedContents(
                source, target.arrayOwned, array, arraySizeOf(array, target.primitive, pos),
                ElementColumn(target.primitive, target.arrayHeld), listOf(source) + arguments,
            ) else contentsOf(array, target.primitive, pos)
            destinationPath?.let { ctx.foldState?.openOwn(ctx, it) }
        }

        override fun perform(denoted: List<List<DenotedObject>>) {
            val element = if (target.fills) target.argument(e.operands, "element")?.value else null
            val moved = element?.let { ctx.moveSource(it, targetOwned = false) }
            val replacement = if (target.fills) repeated(value("element")!!, count, target.primitive, pos)
                else Exp.SeqTake(Exp.SeqDrop(contents, from, pos), count, pos)
            val column = ElementColumn(target.primitive)
            val written = writtenPath?.let { contentsOf(destination, target.primitive, pos) }
            written?.let { ctx.addStatement { Stmt.FieldAssign(it, it.withSlice(offset, count, replacement, pos), pos) } }
            if (written == null && ctx.typeResolver.sharedColumns.tracksElements(column)) {
                val stored = if (target.fills) repeated(value("element")!!, count, null, pos)
                    else Exp.SeqTake(Exp.SeqDrop(boxedSource(), from, pos), count, pos)
                ctx.writeSharedSlice(destination, column, offset, count, stored)
            } else ctx.forgetSharedVersion()
            receiverPath?.let { ctx.foldState?.close(ctx, it) }
            destinationPath?.let { ctx.foldState?.close(ctx, it) }
            if (element != null) ctx.finishMove(
                element, moved, targetOwned = false, target = null, stored = value("element"),
                denoted = denoted[1 + target.parameters.indexOf("element")], operands = arguments,
            )
        }

        private fun boxedSource(): Exp {
            if (receiverPath != null) return ctx.boxedContents(contents, target.primitive)
            val size = arraySizeOf(array, target.primitive, pos)
            val sourceColumn = ElementColumn(target.primitive, target.arrayHeld)
            if (target.arrayOwned || !ctx.typeResolver.sharedColumns.tracksElements(sourceColumn))
                return ctx.boxedContents(ctx.unknownArrayContents(size, target.primitive), target.primitive)
            ctx.forgetYieldedOwned(listOf(source), listOf(source) + arguments)
            return ctx.typeResolver.sharedColumns.elementsOf(array, sourceColumn, pos)
        }
    }
}
