/*
 * Copyright 2010-2025 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.givesUp
import org.jetbrains.kotlin.formver.core.conversion.takesOwnership
import org.jetbrains.kotlin.formver.core.conversion.Evidence
import org.jetbrains.kotlin.formver.core.conversion.keepsSharedState
import org.jetbrains.kotlin.formver.core.conversion.readsSharedState
import org.jetbrains.kotlin.formver.core.embeddings.expression.OwnerMarkQuery
import org.jetbrains.kotlin.formver.core.conversion.sharesConstructed
import org.jetbrains.kotlin.formver.core.conversion.isInMarkedClass
import org.jetbrains.kotlin.formver.core.conversion.isTokenSlot
import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.core.embeddings.types.carriesObject
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.formver.core.purity.isSharedArrayElement
import org.jetbrains.kotlin.formver.core.conversion.columnName
import org.jetbrains.kotlin.formver.core.conversion.isLibraryState
import org.jetbrains.kotlin.formver.core.conversion.isElementColumnType

import org.jetbrains.kotlin.formver.core.embeddings.types.StringBuilderEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.CharTypeEmbedding
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.FoldOwnershipCondition
import org.jetbrains.kotlin.formver.common.FoldOwnershipRule
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.attributingFailuresTo
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.constructedOpen
import org.jetbrains.kotlin.formver.core.embeddings.callables.NamedFunctionSignature
import org.jetbrains.kotlin.formver.core.conversion.SharedAccess
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.domains.SharedStateDomain
import org.jetbrains.kotlin.formver.core.domains.CastDefinedness
import org.jetbrains.kotlin.formver.core.domains.InjectionImageFunction
import org.jetbrains.kotlin.formver.core.domains.IntegerBounds
import org.jetbrains.kotlin.formver.core.embeddings.types.StringTypeEmbedding
import org.jetbrains.kotlin.formver.core.domains.SeqMultisetDomain
import org.jetbrains.kotlin.formver.core.domains.ComparableOrderDomain
import org.jetbrains.kotlin.formver.core.domains.PureCallbackDomain
import org.jetbrains.kotlin.formver.core.domains.EqualsRelationDomain
import org.jetbrains.kotlin.formver.core.domains.FixedEquality
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.core.embeddings.*
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.callables.toFuncApp
import org.jetbrains.kotlin.formver.core.embeddings.callables.toMethodCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.viper.ast.PermExp
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.NothingTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.formver.core.embeddings.types.fillHoles
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.core.embeddings.types.injectionOrNull
import org.jetbrains.kotlin.formver.core.names.sourceSpelling
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.names.AnonymousBuiltinName
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Field
import org.jetbrains.kotlin.formver.viper.ast.Label
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.viper.ast.Method
import org.jetbrains.kotlin.formver.viper.ast.Exp.Companion.toConjunction
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.viperLiteral
import org.jetbrains.kotlin.formver.viper.ast.ge
import org.jetbrains.kotlin.formver.viper.ast.le

data class LinearizationVisitor(
    val source: KtSourceElement? = null,
) : ExpVisitor<Linearizable> {

    /**
     * Linearize a child expression, propagating visitor state (including position).
     */
    private fun ExpEmbedding.linearize(): Linearizable = accept(this@LinearizationVisitor)

    private fun getQuantifierParts(
        variable: VariableEmbedding,
        conditions: List<ExpEmbedding>,
        triggerExpressions: List<ExpEmbedding>,
        ctx: LinearizationContext,
    ): Pair<Exp, List<Exp.Trigger>> {
        val lawView = when (ctx) {
            is PureFunBodyLinearizer -> ctx.lawView
            is PureExpLinearizer -> ctx.lawView
            else -> null
        }
        val variableNames = (conditions + triggerExpressions).flatMap { it.usedVariableNames() }.associateWith(ctx::resolveVariableName)
        // The functions the conditions apply to unique arguments are reported to [ctx], whose `unfolding`s must not
        // rise over them.
        val predicateParameters = mutableSetOf<PredicateParameter>()
        val conjunction = if (lawView != null) {
            val lawContext = PureExpLinearizer(ctx.source, ctx.typeResolver, predicateParameters = predicateParameters, lawView = lawView,
                variableNames = variableNames)
            conditions.map { it.linearize().toViperBuiltinType(lawContext) }.toConjunction()
        } else if (ctx is PureExpLinearizer && ctx.observerReceiver != null) {
            conditions.map { it.linearize().toViperBuiltinType(ctx) }.toConjunction()
        } else {
            conditions.pureToViper(true, ctx.typeResolver, ctx.source, variableNames = variableNames,
                predicateParameters = predicateParameters, pictures = ctx.pictures)
                .toConjunction()
        }
        predicateParameters.forEach { ctx.addPredicateParameter(it) }
        if (triggerExpressions.isEmpty()) return conjunction to derivedTriggers(variable.name, conjunction)
        val triggerContext = if (ctx is PureExpLinearizer) ctx.copy(isTrigger = true)
        else PureExpLinearizer(ctx.source, ctx.typeResolver, isTrigger = true, variableNames = variableNames, pictures = ctx.pictures)
        val viperTriggers = triggerExpressions.map { triggerExpr ->
            Exp.Trigger(listOf(triggerExpr.linearize().toViperBuiltinType(triggerContext).withoutTriggerUnfoldings().withoutElementProjections()))
        }
        return conjunction to viperTriggers
    }

    // region Control Flow

    override fun visitBlock(e: Block): Linearizable = object : OptionalResultLinearizable(e) {
        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            if (e.exps.isEmpty()) return
            for (exp in e.exps.take(e.exps.size - 1)) {
                exp.linearize().toViperUnusedResult(ctx)
            }
            e.exps.last().linearize().toViperMaybeStoringIn(result, ctx)
        }

        private fun value(ctx: LinearizationContext, builtinType: TypeEmbedding?): Exp =
            ctx.addBlock(e.exps.dropLast(1).map { it.linearize() }, e.exps.last().linearize(), e.type, builtinType)

        override fun toViper(ctx: LinearizationContext): Exp =
            if (e.exps.isEmpty()) super.toViper(ctx) else value(ctx, builtinType = null)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            if (e.exps.isEmpty()) super.toViperBuiltinType(ctx) else value(ctx, e.type)

        override fun toViperBuiltinTypeAs(type: TypeEmbedding, ctx: LinearizationContext): Exp =
            if (e.exps.isEmpty()) super.toViperBuiltinTypeAs(type, ctx) else value(ctx, type)
    }

    override fun visitIf(e: If): Linearizable = object : OptionalResultLinearizable(e) {
        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            ctx.addBranch(e.condition.linearize(), e.thenBranch.linearize(), e.elseBranch.linearize(), result)
        }

        override fun toViper(ctx: LinearizationContext): Exp =
            ctx.addConditional(e.condition.linearize(), e.thenBranch.linearize(), e.elseBranch.linearize(), e.type)
    }

    override fun visitWhile(e: While): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            val foldState = ctx.foldState
            val headShapes = foldState?.enterLoop(
                ctx, e.continueLabel.name, e.headShapes, e.framedShapes, e.breakLabel.name, e.exitShapes,
            ).orEmpty()
            ctx.requireFoldedReads(e.invariants, headShapes + e.exitShapes)
            // The permissions come first, since the user's invariants may read through them.
            val headPermissions = headShapes.mapNotNull { foldState?.permission(it) }
            val sharedPermissions = ctx.typeResolver.sharedColumns.permissions
            val unchanged = e.entryLabelName?.let { entry ->
                ctx.addLabel(Label(entry, emptyList()))
                e.unchangedContents.map { unchangedContents(it, entry) }
            }.orEmpty()
            ctx.checkSharedLaws()
            val headLaws = ctx.typeResolver.sharedColumns.lawConditions(ctx.source.asPosition) + listOfNotNull(ctx.savePublished())
            val head = e.continueLabel.copy(invariants = headPermissions + e.continueLabel.invariants).toViper(ctx, e.invariants)
            ctx.addLabel(head.copy(invariants = sharedPermissions + headLaws + head.invariants + unchanged))
            var conditionHeld: VariableEmbedding? = null
            withinScope(ctx, e.placedLabels(), leave = { _, state -> state.leaveLoop(e.breakLabel.name) }) {
                val forgetsColumns = sharedPermissions.isNotEmpty() &&
                    e.condition.subtree().any { it.forgetsColumns() }
                val conditionChangesState = !e.condition.isPure() || forgetsColumns
                if (conditionChangesState) e.variant?.save(ctx)
                val condVar = ctx.freshAnonVar { boolean() }
                e.condition.linearize().toViperStoringIn(condVar, ctx)
                if (conditionChangesState) conditionHeld = condVar
                ctx.addStatement {
                    ctx.foldState?.normalize(ctx)
                    val bodyBlock = ctx.withFoldStateRestored {
                        asBlock {
                            if (!conditionChangesState) e.variant?.save(this)
                            e.variant?.let { loopVariants?.put(e.continueLabel.name, it) }
                            e.body.linearize().toViperUnusedResult(this)
                            checkSharedLaws()
                            addStatement { e.continueLabel.toLink().toViperGoto(this) }
                            loopVariants?.remove(e.continueLabel.name)
                        }
                    }
                    Stmt.If(condVar.linearize().toViperBuiltinType(ctx), bodyBlock, els = Stmt.Seqn(), ctx.source.asPosition)
                }
            }
            ctx.addLabel(e.breakLabel.toViper(ctx, e.invariants))

            val exitGuard = listOfNotNull(e.exitGuard, conditionHeld).reduceOrNull { a, b -> OperatorExpEmbeddings.And(a, b) }
            e.invariants.forEach {
                val invariant = exitGuard?.let { guard -> OperatorExpEmbeddings.Implies(guard, it).withPosition((it as? WithPosition)?.source) } ?: it
                ctx.addStatement {
                    Stmt.Assert(invariant.pureToViper(toBuiltin = true, ctx.typeResolver),
                        info = SourceRole.Proof(KotlinCondition.ProofClause.LOOP_INVARIANT).asInfo)
                }
            }
        }
    }

    override fun visitGoto(e: Goto): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.addStatement { e.target.toViperGoto(ctx) }
        }
    }

    override fun visitLabelExp(e: LabelExp): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.addLabel(e.label.toViper(ctx))
        }
    }

    override fun visitTryFinally(e: TryFinally): Linearizable = FinallyLinearizable(e, this)

    override fun visitGotoChainNode(e: GotoChainNode): Linearizable = object : OptionalResultLinearizable(e) {
        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            e.label?.let { ctx.addLabel(it.toViper(ctx)) }
            ctx.addStatement {
                e.exp.linearize().toViperMaybeStoringIn(result, ctx)
                e.next.toViperGoto(ctx)
            }
        }
    }

    override fun visitNonDeterministically(e: NonDeterministically): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.addStatement {
                val choice = ctx.freshAnonVar { boolean() }
                val (expViper, skipViper) = ctx.branchBlocks({ e.exp.linearize().toViper(this) }, {})
                Stmt.If(choice.linearize().toViperBuiltinType(ctx), expViper, skipViper, ctx.source.asPosition)
            }
        }
    }

    override fun visitRepresentationObserverCall(e: RepresentationObserverCall): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp {
                val value = e.expand(e.args.evaluatedInOrder(ctx))
                if (!ctx.holdsSharedState || !ctx.typeResolver.readsSharedState(e)) return value
                val result = ctx.freshAnonVar(e.type)
                ctx.addStatement { Stmt.assign(result.toViperExp(this), value, source.asPosition) }
                return result.toViperExp(ctx)
            }
        }

    override fun visitFunctionCall(e: FunctionCall): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            // Evaluating a discarded observation still checks its domain.
            toViperStoringIn(ctx.freshAnonVar(e.type), ctx)
        }

        override fun toViper(ctx: LinearizationContext): Exp {
            val argsViper = mutableListOf<Exp>()
            evaluateCallOperands(e.args.zip(e.operandUses, ::InvocationOperand), ctx) { operand, later ->
                val (value, denoted) = evaluateCallArgument(operand, operand.value, later, ctx)
                argsViper += value
                denoted
            }
            if ((e.function.callee as? FirPropertySymbol)?.isInMarkedClass() == true) ctx.publish(argsViper.first(), e.args.first().type)
            val lawView = when (ctx) {
                is PureFunBodyLinearizer -> ctx.lawView
                is PureExpLinearizer -> ctx.lawView
                else -> null
            }
            if (lawView != null) {
                val binding = if (ctx.typeResolver.isInterface(lawView)) ctx.typeResolver.observerBinding(lawView, e.function.name)
                else ctx.typeResolver.observerImplementation(lawView, e.function.name)
                if (binding != null) return if (ctx.typeResolver.isInterface(lawView)) binding.trigger(argsViper, ctx.source.asPosition)
                else binding.application(argsViper, ctx.source.asPosition)
            }
            if (ctx is PureExpLinearizer) {
                ctx.contractObserverApplication(e.function.name, argsViper)?.let { return it }
                val view = e.args.firstOrNull()?.type?.pretype as? ClassTypeEmbedding
                val binding = view?.let { ctx.typeResolver.observerBinding(it, e.function.name) }
                if (binding != null) {
                    val trigger = binding.trigger(argsViper)
                    binding.signature.formalArgs.forEachIndexed { index, formal ->
                        if (formal.isUnique) ctx.addPredicateParameter(PredicateParameter(trigger.functionName, index))
                    }
                    return binding.application(argsViper, ctx.source.asPosition)
                }
            }
            val view = e.args.firstOrNull()?.type?.pretype as? ClassTypeEmbedding
            val viewBinding = view?.let { receiverType -> ctx.typeResolver.observerBinding(receiverType, e.function.name) }
            val formals = if (viewBinding == null) e.function.formalArgs else e.function.formalArgs.mapIndexed { index, formal ->
                if (index == 0) PlaceholderVariableEmbedding(formal.name, view!!.asTypeEmbedding(),
                    isUnique = formal.isUnique || ctx.typeResolver.isInterface(view)) else formal
            }
            val pictures = pictureArguments(e, argsViper, ctx)
            val exposed = ctx.heldPaths(e.args.zip(e.operandUses, ::InvocationOperand), formals).filter { it.formal.isUnique }
            for ((path, formal) in exposed) ctx.exposeFor(path, formal)
            val app = viewBinding?.application(argsViper, ctx.source.asPosition)
                ?: e.function.toFuncApp(argsViper + pictures, ctx.source.asPosition)
            if (app is Exp.FuncApp) e.function.formalArgs.forEachIndexed { index, formal ->
                if (formal.isUnique) ctx.addPredicateParameter(PredicateParameter(app.functionName, index))
            }
            val readsSharedState = pictures.isNotEmpty() || ctx.typeResolver.readsSharedState(e)
            if (exposed.isEmpty() && (!readsSharedState || !ctx.holdsSharedState)) return app
            // The application is evaluated here, where the predicates its preconditions take are folded and the shared
            // state is that of the call: a later operand of the enclosing expression may change both.
            val result = ctx.freshAnonVar(e.type)
            ctx.addStatement { Stmt.assign(result.toViperExp(this), app, source.asPosition) }
            for ((path, formal) in exposed) {
                val state = ctx.foldState ?: continue
                val cls = state.trackedClass(formal.type) ?: continue
                val own = state.trackedClass(path.fields.lastOrNull()?.type ?: path.root.type)
                if (own != cls && ctx.typeResolver.isFamilyView(cls)) state.restoreBorrowed(ctx, path, cls)
            }
            return result.toViperExp(ctx)
        }
    }

    /** The pictures that the function called by [e] takes, in the state after the arguments have been evaluated to [values]. */
    private fun pictureArguments(e: FunctionCall, values: List<Exp>, ctx: LinearizationContext): List<Exp> =
        ctx.typeResolver.pictures.readsOf(e.function.name).map { (index, reads) ->
            val argument = e.args[index]
            val pictures = ctx.typeResolver.pictures
            val takesTree = pictures.takesTree(e.function.name, index)
            val known = if (takesTree) ctx.treeOf(argument) else ctx.pictureOf(argument)
            known ?: if (ctx.ownsArgument(e, index)) {
                if (takesTree) throw UnsupportedFeatureException(ctx.source,
                    "passing an owned object to the `@Pure` function '${e.function.labelName}', which reads a held array or another object through it")
                ownedPicture(argument, values[index], reads, ctx)
            } else {
                ctx.shareYieldedOwned(argument, operands = e.args)
                ctx.publish(values[index], if (takesTree) pictures.treeRoots.first().asTypeEmbedding() else argument.type)
                if (pictures.requiresLawfulTree(e.function.name)) ctx.checkSharedLaws()
                val pos = ctx.source.asPosition
                pictures.treeFor(e.function.name, index, values[index], ctx.typeResolver.sharedColumns, pos)
                    ?: pictures.picture(pos) { ctx.typeResolver.sharedColumns.stored(values[index], it, pos) }
            }
        }

    /** Checks the class laws of shared objects if a call in a quantifier of [condition] requires lawful trees. */
    private fun LinearizationContext.checkLawsForQuantifiedCalls(condition: ExpEmbedding) {
        val quantified = condition.subtree().filter { it is ForAllEmbedding || it is ExistsEmbedding }.flatMap { it.subtree() }
        if (quantified.any { requiresLawfulTree(it) }) checkSharedLaws()
    }

    private fun LinearizationContext.requiresLawfulTree(exp: ExpEmbedding): Boolean = when (exp) {
        is FunctionCall -> typeResolver.pictures.requiresLawfulTree(exp.function.name)
        is RepresentationObserverCall, is Invocation, is InlineCall, is PureCallbackApplication,
        is LemmaCall, is OpaqueExpression, is ObjectEquality -> false
        is WriteNode, is ForgetNode, is PlainNode -> false
    }

    private fun LinearizationContext.ownsArgument(e: FunctionCall, index: Int): Boolean {
        foldState?.let { state -> return e.args[index].ownedPath()?.let(state::holds) == true }
        return e.ownedArguments[index] ?: throw UnsupportedFeatureException(
            source, "a call in a specification whose argument for '${e.function.formalArgs[index].name.sourceSpelling ?: "this"}' has a `var` that the `@Pure` function '${e.function.labelName}' reads and an ownership that the call does not tell")
    }

    /** The picture of the object that the function owns as [argument], which has been evaluated to [value]. It has no known properties if [value] is null. */
    private fun ownedPicture(argument: ExpEmbedding, value: Exp, reads: List<FieldEmbedding>, ctx: LinearizationContext): Exp {
        val path = ctx.ownedReceiverPath(argument, receiverOwned = true)
        val held = (path?.presentationType ?: argument.type).pretype as? ClassTypeEmbedding
        val receiver = evaluated(argument) { value }
        return ctx.typeResolver.pictures.picture(ctx.source.asPosition) { field ->
            val read = evaluated(argument) { addFieldAccess(receiver, argument.type, field, path) }
            when {
                held != null && ctx.typeResolver.isSubtype(held, field.containingClass!!) ->
                    if (!argument.type.isNullable) read.toViper(ctx)
                    else ctx.addConditional(evaluated(argument) { Exp.NeCmp(value, RuntimeTypeDomain.nullValue(), source.asPosition) }, read,
                        evaluated(argument) { RuntimeTypeDomain.nullValue() }, field.type)
                reads.none { it.columnName == field.columnName } -> RuntimeTypeDomain.nullValue()
                else -> throw UnsupportedFeatureException(ctx.source,
                    "passing an owned object to a `@Pure` function that reads its property '${field.symbol?.name}', declared in a subclass of its type")
            }
        }
    }

    /** What [value] gives for [exp], which has been evaluated. */
    private fun evaluated(exp: ExpEmbedding, value: LinearizationContext.() -> Exp): Linearizable = object : DirectResultLinearizable(exp, this) {
        override fun toViper(ctx: LinearizationContext): Exp = ctx.value()
        override fun toViperBuiltinType(ctx: LinearizationContext): Exp = ctx.value()
        override fun toViperUnusedResult(ctx: LinearizationContext) {}
    }

    override fun visitInvocation(e: Invocation): Linearizable = when (val target = e.target) {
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
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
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
     * Evaluates operands left to right, then rejects any second owner of an object the callee or the store may keep, and any object
     * that the callee owns and a later operand moved or shared.
     */
    private inline fun evaluateCallOperands(
        operands: List<InvocationOperand>, ctx: LinearizationContext,
        evaluate: (InvocationOperand, List<ExpEmbedding>) -> List<DenotedObject>,
    ): List<List<DenotedObject>> {
        val expressions = operands.map { it.value }
        val denoted = operands.mapIndexed { index, operand -> evaluate(operand, expressions.subList(index + 1, expressions.size)) }
        val byMode = denoted.zip(operands).groupBy({ (_, operand) -> operand.mode }, { it.first }).mapValues { it.value.flatten() }
        ctx.checkStillOwned(byMode[OperandMode.Give].orEmpty() + byMode[OperandMode.LendOwned].orEmpty())
        val kept = byMode[OperandMode.MayKeep].orEmpty()
        ctx.checkNoOtherOwner(kept + expressions.flatMap(ctx::retainedVarargElements))
        ctx.foldState?.share(kept)
        return denoted
    }

    /** Gives the value of [operand], which [argument] computes, and the objects it may denote before the next operand is evaluated. */
    private fun evaluateCallArgument(
        operand: InvocationOperand, argument: ExpEmbedding, later: List<ExpEmbedding>, ctx: LinearizationContext,
    ): Pair<Exp, List<DenotedObject>> =
        snapshotBefore(argument.linearize().toViper(ctx), later, ctx) to ctx.objectsOf(argument, operand.denotes)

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
            val denoted = evaluateCallOperands(e.operands, ctx, ::evaluateOperand)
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
            val value = runUpdatesOfPath(operand.value, ctx)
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
            val value = runUpdatesOfPath(operand.value, ctx)
            args += value
            val (argument, denoted) = evaluateCallArgument(operand, value, later, ctx)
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
                values += snapshotBefore(operand.value.linearize().toViper(ctx), later, ctx)
                return emptyList()
            }
            newValue = runUpdatesOfPath(operand.value, ctx)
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
            if (tracked || ctx.checksChanges) receiver = snapshotBefore(operand.value.sharedReceiver().toViper(ctx), later, ctx)
            else operand.value.linearize().toViperUnusedResult(ctx)
            if (tracked) ctx.publish(receiver!!, operand.value.type)
            return ctx.objectsOf(operand)
        }

        private fun evaluateValue(operand: InvocationOperand): List<DenotedObject> {
            newValue = runUpdatesOfPath(operand.value, ctx)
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
                0 -> snapshotBefore(operand.value.linearize().toViper(ctx), later, ctx)
                1 -> atomicIndex(operand.value, ctx, later)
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

        override fun exitBeforeHandOver() = leaveByStoreFailure(target.mayThrow, e.exit, ctx)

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
            values += if (values.isEmpty()) snapshotBefore(operand.value.linearize().toViper(ctx), later, ctx)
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
            val (value, denoted) = evaluateCallArgument(operand, operand.value, later, ctx)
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

        override fun exitBeforeHandOver() = leaveByStoreFailure(target.mayThrow, e.exit, ctx)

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

    override fun visitFunctionExp(e: FunctionExp): Linearizable = object : OptionalResultLinearizable(e) {
        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            val foldState = ctx.foldState
            val signature = e.signature
            if (foldState != null && signature != null) {
                signature.formalArgs.filter { it.isUnique }.forEach { foldState.acquire(ctx, OwnedPath(it)) }
                if (!signature.callableType.returnsUnique) foldState.shareResult(signature.returns)
            }
            foldState?.endAt(e.returnLabel.name, e.body.declaredVariables())
            e.body.linearize().toViperMaybeStoringIn(result, ctx)
            ctx.returnSites?.leaveAtEnd(e.returnLabel, ctx)
            ctx.addLabel(e.returnLabel.toViper(ctx))
            if (foldState != null && signature != null) {
                if (!signature.callableType.returnsUnique) foldState.release(ctx, OwnedPath(signature.returns))
                signature.formalArgs.filter { it.isUnique && it.isBorrowed }.forEach { foldState.close(ctx, OwnedPath(it)) }
                val receiver = signature.dispatchReceiver
                val receiverClass = receiver?.type?.pretype as? ClassTypeEmbedding
                if (receiver?.isUnique == true && !receiver.isBorrowed &&
                    receiverClass?.let(ctx.typeResolver::hasClassLaws) == true) {
                    val path = OwnedPath(receiver)
                    if (foldState.holds(path)) foldState.close(ctx, path)
                }
                if (signature.callableType.returnsUnique) {
                    foldState.close(ctx, OwnedPath(signature.returns))
                    val constructed = (signature as? NamedFunctionSignature)?.constructedOpen
                    // A manual class's construction holds its fields unfolded throughout.
                    if (constructed != null && !with(ctx.typeResolver) { constructed.isManual }) {
                        val returned = signature.returns.toLocalVarUse()
                        for (cls in generateSequence(constructed, ctx.typeResolver::superClass)) {
                            ctx.addStatement { Stmt.Unfold(hierarchyPredicateAccess(returned, cls, ctx.source), ctx.source.asPosition) }
                        }
                    }
                }
            }
        }
    }

    /**
     * The temporaries for the arguments, the entry operation of each binding, the body, the exit operation of each
     * binding and the fold of the result when the callee returns it `@Unique`, then the result, as a block.
     */
    override fun visitInlineCall(e: InlineCall): Linearizable = object : OptionalResultLinearizable(e) {
        /** What the arguments of the parameters that hold nothing denote on entry. */
        private var lent: List<Pair<RootBinding, List<DenotedObject>>> = emptyList()

        private val steps: List<Linearizable> = buildList {
            add(Declare(e.returnVariable, null).linearize())
            e.declarations.forEach { add(it.linearize()) }
            add(foldOperations(e) { ctx, state ->
                ctx.checkNoOtherOwner(e.bindings.flatMap { ctx.retainedVarargElements(it.variable) })
                lent = e.bindings.filter { it.mode == BindingMode.Released }.map { it to ctx.denotedObjects(it.variable) }
                e.bindings.forEach { ctx.enterBinding(it, state) }
                if (!e.returnsUnique) state.shareResult(e.returnVariable)
            })
            add(object : UnitResultLinearizable(e) {
                override fun toViperUnusedResult(ctx: LinearizationContext) {
                    withinScope(ctx, e.body.placedLabels(), leave = { jumpCtx, state ->
                        e.bindings.forEach { jumpCtx.exitBinding(it, state) }
                        if (e.abandonConstructionOnExit) state.release(jumpCtx, OwnedPath(e.returnVariable))
                    }) { e.body.linearize().toViperUnusedResult(ctx) }
                }
            })
            add(foldOperations(e) { ctx, state ->
                for ((binding, objects) in lent) if (objects.any { state.placesAfterMove(it) != null }) throw UnsupportedFeatureException(
                    ctx.source, "an inline call whose arguments or lambdas move the object passed for '${binding.formal.name.sourceSpelling ?: "this"}'",
                )
                e.bindings.forEach { ctx.exitBinding(it, state) }
                val returned = OwnedPath(e.returnVariable)
                if (e.returnsUnique) state.close(ctx, returned) else state.release(ctx, returned)
            })
        }

        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            steps.forEach { it.toViperUnusedResult(ctx) }
            e.result.linearize().toViperMaybeStoringIn(result, ctx)
        }

        private fun value(ctx: LinearizationContext, builtinType: TypeEmbedding?): Exp =
            ctx.addBlock(steps, e.result.linearize(), e.type, builtinType)

        override fun toViper(ctx: LinearizationContext): Exp = value(ctx, builtinType = null)
        override fun toViperBuiltinType(ctx: LinearizationContext): Exp = value(ctx, e.type)
        override fun toViperBuiltinTypeAs(type: TypeEmbedding, ctx: LinearizationContext): Exp = value(ctx, type)
    }

    /**
     * Runs [action] inside a scope whose labels are [labels], when there is a fold state: a jump to another label first
     * runs [leave] with the jump's context and the fold state.
     */
    private fun withinScope(
        ctx: LinearizationContext,
        labels: Set<SymbolicName>,
        leave: (LinearizationContext, FoldState) -> Unit,
        action: () -> Unit,
    ) {
        val state = ctx.foldState ?: return action()
        state.withinScope(labels, { leave(it, state) }, action)
    }

    /** A step of [e] that runs [operations] on the fold state, when there is one. */
    private fun foldOperations(e: ExpEmbedding, operations: (LinearizationContext, FoldState) -> Unit): Linearizable =
        object : UnitResultLinearizable(e) {
            override fun toViperUnusedResult(ctx: LinearizationContext) {
                ctx.foldState?.let { operations(ctx, it) }
            }
        }

    override fun visitElvis(e: Elvis): Linearizable = object : StoredResultLinearizable(e) {
        private fun conditional(ctx: LinearizationContext): Linearizable {
            val leftWrapped = ExpWrapper(e.left.linearize().toViper(ctx), e.left.type)
            return If(leftWrapped.notNullCmp(), leftWrapped.withType(e.type), e.right.withType(e.type), e.type).linearize()
        }

        override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
            conditional(ctx).toViperStoringIn(result, ctx)
        }

        override fun toViper(ctx: LinearizationContext): Exp = conditional(ctx).toViper(ctx)
    }

    override fun visitReturn(e: Return): Linearizable = object : OptionalResultLinearizable(e) {
        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            val returnExp = runUpdatesOfPath(e.returnExp, ctx)
            val source = ctx.moveSource(returnExp, targetOwned = true)
            val value = returnExp.linearize()
            ctx.addReturn(object : Linearizable by value {
                override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
                    value.toViperStoringIn(result, ctx)
                    ctx.finishReturn(returnExp, source, e.target.variable)
                    ctx.returnSites?.leaveThroughReturn(e.target, this@LinearizationVisitor.source, ctx)
                }
            }, e.target)
        }
    }

    // endregion

    // region Literals

    override fun visitLiteralEmbedding(e: LiteralEmbedding): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp =
            if (e is NullLit) RuntimeTypeDomain.nullValue(pos = ctx.source.asPosition)
            else if (e is StringLit) ctx.typeResolver.stringLiteral(e.value)
                .toFuncApp(emptyList(), pos = ctx.source.asPosition, info = e.sourceRole.asInfo)
            else e.type.injection.toRef(
                if (e is UnsignedLit) IntegerBounds.literal(e.value)
                else e.value.viperLiteral(ctx.source.asPosition, e.sourceRole.asInfo),
                pos = ctx.source.asPosition,
                info = e.sourceRole.asInfo,
            )
    }

    override fun visitUnitLit(e: UnitLit): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) = Unit
    }

    override fun visitUnmodeledEffect(e: UnmodeledEffect): Linearizable = UnitLit.linearize()

    // endregion

    // region Variables

    override fun visitVariableEmbedding(e: VariableEmbedding): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            val exp = e.toViperExp(ctx)
            return if (exp is Exp.Result && ctx is PureExpLinearizer) ctx.functionResult ?: exp else exp
        }
    }

    // endregion

    // region Special

    override fun visitExpWrapper(e: ExpWrapper): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp = e.value
    }

    override fun visitUnreachable(e: Unreachable): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.addStatement { Stmt.Inhale(Exp.BoolLit(false, ctx.source.asPosition), ctx.source.asPosition) }
            ctx.foldState?.kill()
        }
    }

    override fun visitUnsupportedPlaceholder(e: UnsupportedPlaceholder): Linearizable =
        throw SnaktInternalException(source, "A function with an unsupported construct reached linearization.")

    override fun visitOpaqueExpression(e: OpaqueExpression): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            val array = runEffectsCapturingArray(ctx)
            val variable = ctx.freshAnonVar(e.type)
            val result = variable.withInvariants {
                proven = true
            }.linearize().toViper(ctx)
            if (array != null) {
                InhaleDirect(OperatorExpEmbeddings.And(
                    OperatorExpEmbeddings.GeIntInt(variable, IntLit(-1)),
                    OperatorExpEmbeddings.LtIntInt(variable, GenericArraySize(array)),
                )).linearize().toViperUnusedResult(ctx)
            }
            return result
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            runEffectsCapturingArray(ctx)
        }

        private fun runEffectsCapturingArray(ctx: LinearizationContext): VariableEmbedding? {
            if (ctx.equalityEvaluation != EqualityEvaluation.EXECUTED) throw e.rejection
            e.reportRecovery()
            val indexed = e.indexedArray
            var array: VariableEmbedding? = null
            for (effect in e.effects) {
                if (indexed != null && effect === indexed.value) {
                    array = ctx.freshAnonVar(effect.type).also { effect.linearize().toViperStoringIn(it, ctx) }
                    if (indexed.mode != OperandMode.Read) ctx.foldState?.share(ctx.objectsOf(indexed))
                } else effect.linearize().toViperUnusedResult(ctx)
            }
            return array
        }
    }

    override fun visitAssert(e: Assert): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            if (e.needsFoldedOwnership) ctx.foldState?.normalize(ctx)
            ctx.checkLawsForQuantifiedCalls(e.exp)
            ctx.addStatement { Stmt.Assert(e.exp.linearize().toViperBuiltinType(ctx.forSpecification()), ctx.source.asPosition, e.role.asInfo) }
        }
    }

    override fun visitInlinePrecondition(e: InlinePrecondition): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.foldState?.normalize(ctx)
            ctx.checkLawsForQuantifiedCalls(e.condition)
            ctx.checkCondition(e.condition.linearize().toViperBuiltinType(ctx.forSpecification()),
                SourceRole.Proof(KotlinCondition.ProofClause.PRECONDITION, e.declaration, site = ctx.source.asPosition).asInfo)
        }
    }

    override fun visitInlineEntry(e: InlineEntry): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.foldState?.normalize(ctx)
            ctx.addLabel(Label(e.label, emptyList()))
        }
    }

    override fun visitThrowsConditionCheck(e: ThrowsConditionCheck): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            val pos = ctx.source.asPosition
            val condition = Exp.FuncApp(e.function, e.args.map { it.toLocalVarUse(pos) }, Type.Bool, pos)
            ctx.addStatement {
                val role = if (e.exceptionFree) SourceRole.ExceptionEscape(e.source, e.declaration, e.callee)
                    else SourceRole.Proof(org.jetbrains.kotlin.formver.common.KotlinCondition.ProofClause.THROWS_ONLY_IF, e.declaration)
                Stmt.Assert(Exp.Old(condition, pos), pos, role.asInfo)
            }
        }
    }

    override fun visitRefute(e: Refute): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.checkLawsForQuantifiedCalls(e.exp)
            ctx.addStatement { Stmt.Refute(e.exp.linearize().toViperBuiltinType(ctx.forSpecification()), ctx.source.asPosition,
                SourceRole.Proof(org.jetbrains.kotlin.formver.common.KotlinCondition.ProofClause.REFUTATION).asInfo) }
        }
    }

    override fun visitLemmaCall(e: LemmaCall): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) = e.call.linearize().toViperUnusedResult(ctx.forSpecification())
    }

    override fun visitBindOwnedField(e: BindOwnedField): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.foldState?.transfer(ctx, OwnedPath(e.value), OwnedPath(e.receiver) + e.step)
        }
    }

    override fun visitAllocateObject(e: AllocateObject): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            val result = e.result.toLocalVarUse()
            ctx.addStatement { Stmt.New(result, e.fields.map { it.toViper() }, ctx.source.asPosition) }
            ctx.foldState?.acquireConstruction(ctx, OwnedPath(e.result), e.constructed)
            ctx.addStatement {
                val runtimeType = e.constructed.runtimeType
                val fact = if (e.exact) Exp.EqCmp(RuntimeTypeDomain.typeOf(result), runtimeType) else result isOf runtimeType
                Stmt.Inhale(fact, ctx.source.asPosition)
            }
        }
    }

    override fun visitEstablishConstruction(e: EstablishConstruction): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            ctx.foldState?.establishConstruction(ctx, OwnedPath(e.receiver), e.declaring)
            return e.result.linearize().toViper(ctx)
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.foldState?.establishConstruction(ctx, OwnedPath(e.receiver), e.declaring)
            e.result.linearize().toViperUnusedResult(ctx)
        }
    }

    override fun visitInhaleDirect(e: InhaleDirect): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.addStatement { Stmt.Inhale(e.exp.linearize().toViperBuiltinType(ctx.forSpecification()), ctx.source.asPosition) }
        }
    }

    // endregion

    // region Type Operations

    private fun LinearizationContext.isPureCastContext() = equalityEvaluation != EqualityEvaluation.EXECUTED

    private fun LinearizationContext.rejectUndecidedInPureContext(undecided: UndecidedCheck?) {
        if (undecided != null && isPureCastContext()) throw UnsupportedFeatureException(source, undecided.description)
    }

    override fun visitIs(e: Is): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            ctx.rejectUndecidedInPureContext(e.undecided)
            val hasType = RuntimeTypeDomain.isSubtype(
                RuntimeTypeDomain.typeOf(e.inner.linearize().toViper(ctx), pos = ctx.source.asPosition),
                e.comparisonType.runtimeType,
                pos = ctx.source.asPosition,
                info = e.sourceRole.asInfo
            )
            val passes = if (e.undecided == null) hasType else {
                val choice = ctx.freshAnonVar { boolean() }
                Exp.And(hasType, choice.linearize().toViperBuiltinType(ctx), ctx.source.asPosition)
            }
            return RuntimeTypeDomain.boolInjection.toRef(passes, pos = ctx.source.asPosition, info = e.sourceRole.asInfo)
        }
    }

    override fun visitCast(e: Cast): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp = e.inner.linearize().toViper(ctx)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp = toViperBuiltinTypeAs(e.type, ctx)

        override fun toViperBuiltinTypeAs(type: TypeEmbedding, ctx: LinearizationContext): Exp =
            e.inner.linearize().toViperInBuiltinForm(e.inner.type, type, ctx)
    }

    override fun visitCheckedCast(e: CheckedCast): Linearizable {
        val imperative = e.imperative.linearize()
        val pure = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp {
                ctx.rejectUndecidedInPureContext(e.undecided)
                val helper = if (e.nonNull) CastDefinedness.nonNull else CastDefinedness.checkedType
                ctx.typeResolver.castDefinednessFunctions.add(helper)
                val value = e.inner.linearize().toViper(ctx)
                val args = if (e.nonNull) listOf(value) else listOf(value, e.checkedType.runtimeType)
                val condition = if (e.nonNull) KotlinCondition.NullAssertion else KotlinCondition.CastFailure(e.targetName)
                return helper.toFuncApp(args, ctx.source.asPosition, SourceRole.CastCheck(condition).asInfo)
            }

            override fun toViperUnusedResult(ctx: LinearizationContext) {
                if (ctx is PureFunBodyLinearizer) ctx.store(ctx.freshAnonVar(e.type), this)
                else ctx.evaluateUnused(toViper(ctx))
            }
        }
        fun chosen(ctx: LinearizationContext) = if (ctx.isPureCastContext()) pure else imperative
        return object : Linearizable {
            override fun toViper(ctx: LinearizationContext) = chosen(ctx).toViper(ctx)
            override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) =
                chosen(ctx).toViperStoringIn(result, ctx)
            override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) =
                chosen(ctx).toViperMaybeStoringIn(result, ctx)
            override fun toViperBuiltinType(ctx: LinearizationContext) = chosen(ctx).toViperBuiltinType(ctx)
            override fun toViperBuiltinTypeAs(type: TypeEmbedding, ctx: LinearizationContext) =
                chosen(ctx).toViperBuiltinTypeAs(type, ctx)
            override fun toViperUnusedResult(ctx: LinearizationContext) = chosen(ctx).toViperUnusedResult(ctx)
        }
    }

    override fun visitSafeCast(e: SafeCast): Linearizable = object : StoredResultLinearizable(e) {
        override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
            conditional(ctx).toViperStoringIn(result, ctx)
        }

        override fun toViper(ctx: LinearizationContext): Exp = conditional(ctx).toViper(ctx)

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            when {
                ctx is PureFunBodyLinearizer -> ctx.store(ctx.freshAnonVar(e.type), this)
                ctx.isPureCastContext() -> ctx.evaluateUnused(toViper(ctx))
                else -> super.toViperUnusedResult(ctx)
            }
        }

        private fun conditional(ctx: LinearizationContext): Linearizable {
            ctx.rejectUndecidedInPureContext(e.undecided)
            val expWrapped = ExpWrapper(e.exp.linearize().toViper(ctx), e.exp.type)
            val target = if (ctx.isPureCastContext()) e.checkedType else e.targetType
            return If(Is(expWrapped, target, undecided = e.undecided), expWrapped.withType(e.type), NullLit.withType(e.type), e.type).linearize()
        }
    }

    override fun visitInhaleInvariants(e: InhaleInvariants): Linearizable {
        val inhaling = inhalingInvariants(e)
        val value = e.exp.linearize()
        val typedElement = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViperUnusedResult(ctx: LinearizationContext) =
                ctx.evaluateUnused(value.toViper(ctx))

            override fun toViper(ctx: LinearizationContext): Exp {
                ctx.typeResolver.collectionElementTypes.add(e.type)
                return RuntimeTypeDomain.typedCollectionElement(value.toViper(ctx), e.type.runtimeType, pos = ctx.source.asPosition)
            }
        }
        fun LinearizationContext.chosen() = when {
            !inhalesInvariants -> if (e.collectionElement && !e.exp.isUnownedElementRead() && typeResolver.canProjectCollectionElement(e.type)) typedElement else value
            isPureCastContext() && e.exp is SafeCast -> value
            this is PureFunBodyLinearizer && e.exp.isSharedArrayElement() -> value
            else -> inhaling
        }
        return object : Linearizable {
            override fun toViper(ctx: LinearizationContext): Exp = ctx.chosen().toViper(ctx)

            override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) =
                ctx.chosen().toViperStoringIn(result, ctx)

            override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) =
                ctx.chosen().toViperMaybeStoringIn(result, ctx)

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp = ctx.chosen().toViperBuiltinType(ctx)

            override fun toViperBuiltinTypeAs(type: TypeEmbedding, ctx: LinearizationContext): Exp =
                ctx.chosen().toViperBuiltinTypeAs(type, ctx)

            override fun toViperUnusedResult(ctx: LinearizationContext) = ctx.chosen().toViperUnusedResult(ctx)
        }
    }

    private fun inhalingInvariants(e: InhaleInvariants): Linearizable {
        // InhaleInvariantsForVariable: expression is a variable, use OnlyToViper-style
        // (toViperUnusedResult must call toViper, not just iterate children, to emit the inhales)
        if (e.exp.underlyingVariable != null) {
            return object : DirectResultLinearizable(e, this@LinearizationVisitor) {
                override fun toViper(ctx: LinearizationContext): Exp {
                    val variable = e.exp.underlyingVariable ?: error("Use of InhaleInvariantsForVariable for non-variable")
                    for (invariant in e.invariants.fillHoles(variable)) {
                        ctx.addStatement {
                            Stmt.Inhale(
                                invariant.pureToViper(
                                    toBuiltin = true,
                                    ctx.typeResolver,
                                    ctx.source
                                ), ctx.source.asPosition
                            )
                        }
                    }
                    return e.exp.linearize().toViper(ctx)
                }

                override fun toViperUnusedResult(ctx: LinearizationContext) {
                    toViper(ctx)
                }
            }
        }
        // InhaleInvariantsForExp: store result then inhale invariants
        return object : StoredResultLinearizable(e) {
            override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
                e.exp.linearize().toViperStoringIn(result, ctx)
                for (invariant in e.invariants.fillHoles(result)) {
                    ctx.addStatement {
                        Stmt.Inhale(
                            invariant.pureToViper(
                                toBuiltin = true,
                                ctx.typeResolver,
                                ctx.source
                            ), ctx.source.asPosition
                        )
                    }
                }
            }
        }
    }

    // endregion

    // region Operators

    /** Check helper definedness while exposing interpreted terms to quantifier reasoning. */
    private fun checkedBuiltinValue(operation: InjectionImageFunction, call: Exp, ctx: LinearizationContext): Exp {
        if (ctx.isTrigger || operation.normalReturnCondition != null) return operation.resultInjection.fromRef(call)
        val application = call as Exp.FuncApp
        val values = application.args.zip(operation.argsInjections) { arg, injection ->
            val native = if (arg is Exp.DomainFuncApp && arg.function == injection.toRef) arg.args.single() else null
            // quantifierDomain permits the native binder to remain visible to matching.
            if (native is Exp.LocalVar && native.name is AnonymousBuiltinName) native else injection.fromRef(arg)
        }
        return Exp.LetBinding(
            Declaration.LocalVarDecl(AnonymousBuiltinName(-1), Type.Ref),
            application,
            operation.original.toFuncApp(values, call.pos, call.info),
            call.pos,
        )
    }

    override fun visitBinaryOperatorExpEmbedding(e: BinaryOperatorExpEmbedding): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            if (e.refsOperation.checked) ctx.evaluateUnused(toViper(ctx))
            else super.toViperUnusedResult(ctx)
        }

        override fun toViper(ctx: LinearizationContext): Exp {
            if (e.refsOperation.expandsInline) return e.refsOperation.resultInjection.toRef(toViperBuiltinType(ctx))
            val args = listOf(e.left, e.right).evaluatedInOrder(ctx)
            val normalReturn = e.refsOperation.normalReturnCondition
            val exceptionalExit = e.exceptionalExit
            if (normalReturn != null && exceptionalExit != null && ctx.equalityEvaluation == EqualityEvaluation.EXECUTED) {
                val values = args.zip(e.refsOperation.argsInjections) { arg, injection -> injection.fromRef(arg) }
                val abnormal = ctx.withFoldStateRestored {
                    asBlock { exceptionalExit.linearize().toViperUnusedResult(this) }
                }
                ctx.addStatement { Stmt.If(Exp.Not(normalReturn(values)), abnormal, null, source.asPosition) }
            }
            return e.refsOperation.toFuncApp(args, pos = ctx.source.asPosition, info = e.sourceRole.asInfo)
        }

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            if (e.refsOperation.checked) checkedBuiltinValue(e.refsOperation, toViper(ctx), ctx)
            else {
                val (left, right) = listOf(e.left, e.right).evaluatedInOrder(ctx) { toViperBuiltinType(ctx) }
                e.builtinsOperation(left, right, pos = ctx.source.asPosition, info = e.sourceRole.asInfo)
            }
    }

    override fun visitUnaryOperatorExpEmbedding(e: UnaryOperatorExpEmbedding): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            if (e.refsOperation.checked) ctx.evaluateUnused(toViper(ctx))
            else super.toViperUnusedResult(ctx)
        }

        override fun toViper(ctx: LinearizationContext): Exp =
            if (e.refsOperation.expandsInline) e.refsOperation.resultInjection.toRef(toViperBuiltinType(ctx))
            else e.refsOperation(e.inner.linearize().toViper(ctx), pos = ctx.source.asPosition, info = e.sourceRole.asInfo)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            if (e.refsOperation.checked) checkedBuiltinValue(e.refsOperation, toViper(ctx), ctx)
            else e.builtinsOperation(e.inner.linearize().toViperBuiltinType(ctx), pos = ctx.source.asPosition, info = e.sourceRole.asInfo)
    }

    override fun visitInjectionBasedExpEmbedding(e: InjectionBasedExpEmbedding): Linearizable =
        error("visitInjectionBasedExpEmbedding should not be called directly")

    override fun visitSequentialAnd(e: SequentialAnd): Linearizable = sequentialLogicOperator(e)
    override fun visitSequentialOr(e: SequentialOr): Linearizable = sequentialLogicOperator(e)

    /** In a single expression, the right operand's locals are bound where the left operand does not decide the result. */
    private fun sequentialLogicOperator(e: SequentialLogicOperatorEmbedding): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        private fun LinearizationContext.asIf() = logicOperatorPolicy == LogicOperatorPolicy.CONVERT_TO_IF

        private fun shortCircuit(ctx: LinearizationContext): Exp {
            val left = e.left.linearize().toViperBuiltinType(ctx)
            val right = ctx.addGuarded(e.rightEvaluatedWhen(left)) { e.right.linearize().toViperBuiltinType(this) }
            return e.combine(left, right, ctx.source.asPosition)
        }

        override fun toViper(ctx: LinearizationContext): Exp =
            if (ctx.asIf()) e.ifReplacement.linearize().toViper(ctx)
            else e.type.injection.toRef(shortCircuit(ctx), pos = ctx.source.asPosition)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            if (ctx.asIf()) e.ifReplacement.linearize().toViperBuiltinType(ctx) else shortCircuit(ctx)

        override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
            if (ctx.asIf()) e.ifReplacement.linearize().toViperStoringIn(result, ctx) else super.toViperStoringIn(result, ctx)
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            if (ctx.asIf()) e.ifReplacement.linearize().toViperUnusedResult(ctx) else shortCircuit(ctx)
        }
    }

    // endregion

    // region Comparisons

    override fun visitEqCmp(e: EqCmp): Linearizable = comparisonLinearizable(e)
    override fun visitNeCmp(e: NeCmp): Linearizable = comparisonLinearizable(e)

    override fun visitIdentityCmp(e: IdentityCmp): Linearizable = comparisonLinearizable(e)

    override fun visitObjectEquality(e: ObjectEquality): Linearizable {
        fun LinearizationContext.chosen(): Linearizable = when (equalityEvaluation) {
            EqualityEvaluation.EXECUTED -> e.executed.linearize()
            EqualityEvaluation.SPECIFIED, EqualityEvaluation.PURE_FUNCTION -> {
                e.unsupportedSpecification?.let { throw UnsupportedFeatureException(source, it) }
                e.specified.linearize()
            }
        }
        return object : Linearizable {
            override fun toViper(ctx: LinearizationContext): Exp = ctx.chosen().toViper(ctx)

            override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) =
                ctx.chosen().toViperStoringIn(result, ctx)

            override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) =
                ctx.chosen().toViperMaybeStoringIn(result, ctx)

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp = ctx.chosen().toViperBuiltinType(ctx)

            override fun toViperBuiltinTypeAs(type: TypeEmbedding, ctx: LinearizationContext): Exp =
                ctx.chosen().toViperBuiltinTypeAs(type, ctx)

            override fun toViperUnusedResult(ctx: LinearizationContext) = ctx.chosen().toViperUnusedResult(ctx)
        }
    }

    override fun visitComparableOrder(e: ComparableOrder): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp =
                RuntimeTypeDomain.intInjection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
                val (left, right) = listOf(e.left, e.right).evaluatedInOrder(ctx)
                return ComparableOrderDomain.compare(left, right, pos = ctx.source.asPosition)
            }
        }

    override fun visitPureCallbackApplication(e: PureCallbackApplication): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp {
                val result = toViperBuiltinType(ctx)
                return when (e.result) {
                    PureCallbackResult.REFERENCE -> result
                    PureCallbackResult.INT -> RuntimeTypeDomain.intInjection.toRef(result)
                    PureCallbackResult.BOOLEAN -> RuntimeTypeDomain.boolInjection.toRef(result)
                }
            }

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
                val apply = when (e.result) {
                    PureCallbackResult.REFERENCE -> PureCallbackDomain.applyRef
                    PureCallbackResult.INT -> PureCallbackDomain.applyInt
                    PureCallbackResult.BOOLEAN -> PureCallbackDomain.applyBool
                }
                val (callback, argument) = listOf(e.callback, e.argument).evaluatedInOrder(ctx)
                return apply(callback, argument, pos = ctx.source.asPosition)
            }
        }

    override fun visitEqualsRelation(e: EqualsRelation): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp =
                RuntimeTypeDomain.boolInjection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
                if (e.lawful) {
                    val (left, right) = listOf(e.left, e.right).evaluatedInOrder(ctx)
                    return FixedEquality.lawfulEquals(left, right, ctx.source.asPosition)
                }
                if (ctx.equalityEvaluation == EqualityEvaluation.PURE_FUNCTION) {
                    throw UnsupportedFeatureException(
                        ctx.source, "comparison by `equals` in a `@Pure` function on a type whose `equals` is neither `@Pure` nor identity",
                    )
                }
                ctx.typeResolver.markEqualsRelationUsed()
                val (left, right) = listOf(e.left, e.right).evaluatedInOrder(ctx)
                return EqualsRelationDomain.relation(left, right, pos = ctx.source.asPosition)
            }
        }

    override fun visitLawfulHash(e: LawfulHash): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp =
            FixedEquality.lawfulHash(e.value.linearize().toViper(ctx), ctx.source.asPosition)
    }

    override fun visitFixedEqualityTest(e: FixedEqualityTest): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp =
                RuntimeTypeDomain.boolInjection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
                val values = listOfNotNull(e.value, e.other).evaluatedInOrder(ctx)
                val value = values.first()
                val other = values.getOrNull(1)
                val position = ctx.source.asPosition
                return when {
                    other == null -> if (e.generated) FixedEquality.equalsItself(value, position) else FixedEquality.hasFixedEquality(value, position)
                    e.generated -> FixedEquality.knownUnequal(value, other, position)
                    else -> FixedEquality.fixedUnequal(value, other, position)
                }
            }
        }

    override fun visitFloatingOperation(e: FloatingOperation): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp =
                ctx.typeResolver.floatingOperation(e).toFuncApp(
                    e.args.evaluatedInOrder(ctx), pos = ctx.source.asPosition,
                )
        }

    private fun comparisonLinearizable(e: AnyComparisonExpression): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp =
            RuntimeTypeDomain.boolInjection.toRef(
                toViperBuiltinType(ctx),
                pos = ctx.source.asPosition,
                info = e.sourceRole.asInfo
            )

        private fun checkExecution(ctx: LinearizationContext) {
            if (e is IdentityCmp && ctx.equalityEvaluation != EqualityEvaluation.SPECIFIED) {
                e.executionRejection?.let { throw UnsupportedFeatureException(ctx.source, it) }
            }
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            checkExecution(ctx)
            super.toViperUnusedResult(ctx)
        }

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
            checkExecution(ctx)
            val (left, right) = listOf(e.left, e.right).evaluatedInOrder(ctx) {
                if (e.comparesUnwrapped) toViperBuiltinType(ctx) else toViper(ctx)
            }
            return e.comparisonOperation(left, right, pos = ctx.source.asPosition, info = e.sourceRole.asInfo)
        }
    }

    // endregion

    // region Invariant

    override fun visitOld(e: Old): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        private fun viewSources(exp: ExpEmbedding): List<OwnedPath> =
            listOfNotNull((exp as? VariableEmbedding)?.takeIf { it.viewSource != null }?.viewOf) +
                    exp.children().flatMap { viewSources(it) }

        /**
         * A method body reads heap locations through statements, which would evaluate them in the current state:
         * the operand of `old` there is linearized as a specification expression instead.
         */
        private fun oldContext(ctx: LinearizationContext): LinearizationContext = when (val spec = ctx.forSpecification()) {
            is PureExpLinearizer -> spec.copy(oldViewSources = spec.oldViewSources + viewSources(e.inner))
            is Linearizer -> PureExpLinearizer(spec.source, spec.typeResolver, oldViewSources = viewSources(e.inner).toSet())
            else -> spec
        }

        override fun toViper(ctx: LinearizationContext): Exp =
            old(e.inner.linearize().toViper(oldContext(ctx)), ctx.source.asPosition)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            old(e.inner.linearize().toViperBuiltinType(oldContext(ctx)), ctx.source.asPosition)

        private fun old(exp: Exp, pos: Position): Exp = e.inlineEntry?.let { Exp.LabelledOld(exp, it, pos) } ?: Exp.Old(exp, pos)
    }

    // endregion

    // region Field Access

    override fun visitPrimitiveFieldAccess(e: PrimitiveFieldAccess): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            val receiver = e.inner.linearize()
            if (!e.field.isLibraryState) return Exp.FieldAccess(receiver.toViper(ctx), e.field.toViper(), ctx.source.asPosition)
            return ctx.addSharedRead(receiver, e.field, result = null)
                ?: throw SnaktInternalException(ctx.source, "Read of ${e.field.name} where the shared state cannot be read")
        }
    }

    override fun visitFieldAccess(e: FieldAccess): Linearizable =
        if (e.field.isLibraryState) PrimitiveFieldAccess(e.receiver, e.field).linearize() else programFieldAccess(e)

    private fun programFieldAccess(e: FieldAccess): Linearizable = object : Linearizable {
        private val receiverLinearizable = e.receiver.linearize()

        private fun sharedRead(result: VariableEmbedding?, ctx: LinearizationContext): Exp? = when (e.sharedAccess) {
            null -> null
            SharedAccess.COLUMN -> ctx.addSharedRead(e.receiver.sharedReceiver(), e.field, result)
            SharedAccess.VOLATILE -> {
                val target = result ?: ctx.freshAnonVar(e.type)
                ctx.addFieldAccessStoringIn(receiverLinearizable, e.receiver.type, e.field, target)
                ctx.forgetSharedState()
                target.toViperExp(ctx)
            }
        }

        /** The value in the picture of the receiver. A receiver that is a cast still has to be defined. */
        private fun picturedRead(ctx: LinearizationContext): Exp? {
            if (e.sharedAccess != SharedAccess.COLUMN) return null
            val pos = ctx.source.asPosition
            val stored = ctx.picturedValue(e.receiver, e.field.columnName) ?: return null
            return ctx.afterEvaluating(receiverLinearizable.toViper(ctx), SharedStateDomain.coerce(stored, e.field.type.runtimeType, pos = pos))
        }

        override fun toViper(ctx: LinearizationContext): Exp {
            picturedRead(ctx)?.let { return it }
            sharedRead(result = null, ctx)?.let { return it }
            return ctx.addFieldAccess(receiverLinearizable, e.receiver.type, e.field, ctx.ownedReceiverPath(e.receiver, e.receiverOwned))
        }

        override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
            if (e.sharedAccess == SharedAccess.COLUMN && ctx.picturedValue(e.receiver, e.field.columnName) != null) return ctx.store(result, this)
            if (sharedRead(result, ctx) != null) return
            val receiverPath = ctx.ownedReceiverPath(e.receiver, e.receiverOwned)
            ctx.addFieldAccessStoringIn(receiverLinearizable, e.receiver.type, e.field, result, receiverPath)
        }

        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            if (result != null) toViperStoringIn(result, ctx)
            else toViperUnusedResult(ctx)
        }

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            defaultToViperBuiltinType(::toViper, e.type, e.sourceRole, ctx)

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            receiverLinearizable.toViperUnusedResult(ctx)
            if (e.sharedAccess == SharedAccess.VOLATILE) ctx.forgetSharedState()
        }
    }

    /** This receiver, whose properties are read or written as those of a shared object once it is evaluated. */
    private fun ExpEmbedding.sharedReceiver(): Linearizable {
        val value = linearize()
        return object : Linearizable by value {
            override fun toViper(ctx: LinearizationContext): Exp = value.toViper(ctx).also { ctx.shareYieldedOwned(this@sharedReceiver) }
        }
    }

    override fun visitForgettingRead(e: ForgettingRead): Linearizable = object : Linearizable {
        private val read = e.read.linearize()

        private fun stored(ctx: LinearizationContext): Exp {
            val value = ctx.freshAnonVar(e.type)
            toViperStoringIn(value, ctx)
            return value.toViperExp(ctx)
        }

        override fun toViper(ctx: LinearizationContext): Exp =
            if (ctx.holdsSharedState) stored(ctx) else read.toViper(ctx)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            if (ctx.holdsSharedState) defaultToViperBuiltinType(::stored, e.type, null, ctx) else read.toViperBuiltinType(ctx)

        override fun toViperBuiltinTypeAs(type: TypeEmbedding, ctx: LinearizationContext): Exp =
            if (ctx.holdsSharedState) super.toViperBuiltinTypeAs(type, ctx) else read.toViperBuiltinTypeAs(type, ctx)

        override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
            read.toViperStoringIn(result, ctx)
            ctx.forgetSharedState()
        }

        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            read.toViperMaybeStoringIn(result, ctx)
            ctx.forgetSharedState()
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            read.toViperUnusedResult(ctx)
            ctx.forgetSharedState()
        }
    }

    override fun visitForgetSharedState(e: ForgetSharedState): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) = ctx.forgetSharedState()
    }

    override fun visitCheckSharedLaws(e: CheckSharedLaws): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) = ctx.checkSharedLaws()
    }

    override fun visitUniqueValAccess(e: UniqueValAccess): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            val receiver = e.receiver.linearize()
            val path = ctx.ownedReceiverPath(e.receiver, e.receiverOwned)
            if (e.receiverOwned || !e.step.symbol.isInMarkedClass())
                return ctx.addUniqueValAccess(receiver, e.receiver.type, e.step, e.receiverOwned, path)
            val published = object : Linearizable by receiver {
                override fun toViper(ctx: LinearizationContext): Exp = receiver.toViper(ctx).also { ctx.publish(it, e.receiver.type) }
            }
            return ctx.addUniqueValAccess(published, e.receiver.type, e.step, owned = false, path)
        }
    }

    override fun visitFieldAccessPermissions(e: FieldAccessPermissions): Linearizable = object : OnlyToBuiltinLinearizable(e, this@LinearizationVisitor) {
        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            e.inner.linearize().toViper(ctx).fieldAccessPredicate(e.field.toViper(), e.perm, ctx.source.asPosition)
    }

    override fun visitPredicateAccessPermissions(e: PredicateAccessPermissions): Linearizable = object : OnlyToBuiltinLinearizable(e, this@LinearizationVisitor) {
        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            Exp.PredicateAccess(
                e.predicateName, e.args.map { it.linearize().toViper(ctx) }, e.perm, ctx.source.asPosition, e.sourceRole.asInfo,
            )
    }

    override fun visitUnfold(e: Unfold): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.addStatement {
                Stmt.Unfold(e.pred.linearize().toViperBuiltinType(ctx) as Exp.PredicateAccess)
            }
        }
    }

    override fun visitFold(e: Fold): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.addStatement {
                Stmt.Fold(e.pred.linearize().toViperBuiltinType(ctx) as Exp.PredicateAccess)
            }
        }
    }

    /** Leaves by [exit] when a store that [mayThrow] fails. An exception that no code can see still finds the class laws established. */
    private fun leaveByStoreFailure(mayThrow: Boolean, exit: ExpEmbedding?, ctx: LinearizationContext) {
        if (exit != null) NonDeterministically(exit).linearize().toViperUnusedResult(ctx)
        else if (mayThrow) ctx.checkSharedLaws()
    }

    override fun visitArrayCopy(e: ArrayCopy): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp {
                val pos = ctx.source.asPosition
                val expressions = e.arguments.map { it.second }
                val array = snapshotBefore(e.array.linearize().toViper(ctx), expressions, ctx)
                val values = e.arguments.mapIndexed { index, (name, argument) ->
                    name to snapshotBefore(argument.linearize().toViper(ctx), expressions.subList(index + 1, expressions.size), ctx)
                }.toMap()
                fun index(name: String) = values[name]?.let { RuntimeTypeDomain.intInjection.fromRef(it) }
                val size = arraySizeOf(array, e.primitive, pos)
                val from = index("fromIndex") ?: Exp.IntLit(0)
                val to = index("toIndex") ?: size
                ctx.assertArrayBounds(from ge Exp.IntLit(0), from le to, to le size)
                val newSize = index("newSize")
                newSize?.let { ctx.assertArrayBounds(it ge Exp.IntLit(0)) }
                val receiverPath = ctx.ownedReceiverPath(e.array, e.arrayOwned)
                receiverPath?.let { ctx.foldState?.openOwn(ctx, it) }
                val contents = if (receiverPath == null) ctx.unownedContents(
                    e.array, e.arrayOwned, array, size, ElementColumn(e.primitive, e.arrayHeld), listOf(e.array) + expressions,
                ) else contentsOf(array, e.primitive, pos)
                if (newSize != null) e.keptElementType?.let { ctx.assumeElementTypes(contents, listOf(size, newSize), it) }
                val copy = ctx.copyArraySlice(e.result, e.primitive, contents, from, Exp.Sub(to, from, pos), newSize)
                receiverPath?.let { ctx.foldState?.close(ctx, it) }
                return copy
            }

            override fun toViperUnusedResult(ctx: LinearizationContext) { toViper(ctx) }
        }

    override fun visitGenericArraySize(e: GenericArraySize): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp = RuntimeTypeDomain.intInjection.toRef(
            GenericArrayEmbedding.arraySize(e.array.withoutOwnerUnfoldings().linearize().toViper(ctx), ctx.source.asPosition),
            pos = ctx.source.asPosition,
        )
    }

    override fun visitGenericArrayAllNull(e: GenericArrayAllNull): Linearizable = object : OnlyToBuiltinLinearizable(e, this@LinearizationVisitor) {
        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            GenericArrayEmbedding.allNull(e.array.linearize().toViper(ctx), ctx.source.asPosition)
    }

    override fun visitGenericArrayGet(e: GenericArrayGet): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            val value = toViper(ctx)
            if (ctx is PureExpLinearizer) ctx.evaluateUnused(value)
        }

        override fun toViper(ctx: LinearizationContext): Exp {
            val array = snapshotBefore(e.array.linearize().toViper(ctx), listOf(e.index), ctx)
            val index = e.index.linearize().toViperBuiltinType(ctx)
            val column = ElementColumn(null, e.held)
            if (e.held) (ctx.addSharedLawElementRead(array, column, index, e.type) ?: ctx.picturedElement(e, array, index))?.let { return it }
            val path = ctx.ownedReceiverPath(e.array, e.receiverOwned)
            if (ctx.logicOperatorPolicy == LogicOperatorPolicy.CONVERT_TO_IF)
                ctx.assertInBounds(array, index, e.arraySymbol, generic = true)
            if (!e.receiverOwned) ctx.readSharedElement(e.array, array, column, index, e.type, listOf(e.array, e.index))?.let { return it }
            return ctx.addOwnedRead(GenericArrayEmbedding.uniquePredicateAccess(array, ctx.source.asPosition),
                GenericArrayEmbedding.element(array, index, ctx.source.asPosition), e.type, path, valueIsReference = true)
        }
    }

    override fun visitArrayIndexOf(e: ArrayIndexOf): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            val value = toViper(ctx)
            if (ctx is PureExpLinearizer) ctx.evaluateUnused(value)
        }

        override fun toViper(ctx: LinearizationContext): Exp {
            val (array, element) = listOf(e.array, e.element).evaluatedInOrder(ctx)
            val pos = ctx.source.asPosition
            val path = ctx.ownedReceiverPath(e.array, e.receiverOwned)
            if (!e.receiverOwned) {
                if (ctx.typeResolver.sharedColumns.tracksElements(ElementColumn(e.arrayClass))) ctx.forgetYieldedOwned(listOf(e.array), listOf(e.array, e.element))
                ctx.addSharedArraySearch(array, e.arrayClass, element, e.elementType)?.let { return it }
            }
            val (predicate, index) = ctx.typeResolver.ownedIndexOf(array, e.arrayClass, element, e.elementType, pos)
            return ctx.addOwnedRead(predicate, index, e.type, path)
        }
    }

    override fun visitPrimitiveArraySize(e: PrimitiveArraySize): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp = RuntimeTypeDomain.intInjection.toRef(
            PrimitiveArrayEmbedding.arraySize(e.array.withoutOwnerUnfoldings().linearize().toViper(ctx), ctx.source.asPosition),
            pos = ctx.source.asPosition,
        )
    }

    /**
     * [this] with each trailing `@Unique` `val` read treated as unowned, so that it is not wrapped in the owner's
     * `unfolding`: the getter is heap-independent, and so is a consumer such as `arraySize` that reads no further.
     * Casts and meta nodes above such a read are dropped, since only its value is used.
     */
    private fun ExpEmbedding.withoutOwnerUnfoldings(): ExpEmbedding = when (val exp = ignoringCastsAndMetaNodes()) {
        is UniqueValAccess -> exp.copy(receiver = exp.receiver.withoutOwnerUnfoldings(), receiverOwned = false)
        else -> this
    }

    override fun visitPrimitiveArrayAllZero(e: PrimitiveArrayAllZero): Linearizable = object : OnlyToBuiltinLinearizable(e, this@LinearizationVisitor) {
        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            e.kind.allZero(e.array.linearize().toViper(ctx), ctx.source.asPosition)
    }

    override fun visitPrimitiveArrayGet(e: PrimitiveArrayGet): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            val value = toViper(ctx)
            if (ctx is PureExpLinearizer) ctx.evaluateUnused(value)
        }

        override fun toViper(ctx: LinearizationContext): Exp {
            val array = snapshotBefore(e.array.linearize().toViper(ctx), listOf(e.index), ctx)
            val index = e.index.linearize().toViperBuiltinType(ctx)
            val column = ElementColumn(e.kind, e.held)
            if (e.held) (ctx.addSharedLawElementRead(array, column, index, e.type) ?: ctx.picturedElement(e, array, index))?.let { return it }
            val arrayPath = ctx.ownedReceiverPath(e.array, e.receiverOwned)
            if (ctx.logicOperatorPolicy == LogicOperatorPolicy.CONVERT_TO_IF) ctx.assertInBounds(array, index, e.arraySymbol)
            if (!e.receiverOwned) ctx.readSharedElement(e.array, array, column, index, e.type, listOf(e.array, e.index))?.let { return it }
            val pos = ctx.source.asPosition
            return ctx.addOwnedRead(e.kind.uniquePredicateAccess(array, pos), PrimitiveArrayEmbedding.element(array, index, pos), e.type, arrayPath)
        }
    }

    override fun visitUnconstrainedOwnedValue(e: UnconstrainedOwnedValue): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp {
                val result = e.result.toLocalVarUse()
                val cls = e.type.pretype as ClassTypeEmbedding
                ctx.addStatement {
                    Stmt.Inhale(Exp.PredicateAccess(cls.uniquePredicateName, listOf(result), PermExp.FullPerm()), ctx.source.asPosition)
                }
                ctx.foldState?.acquire(ctx, OwnedPath(e.result))
                return result
            }

            override fun toViperUnusedResult(ctx: LinearizationContext) {
                toViper(ctx)
            }
        }

    override fun visitCollectionListAllocation(e: CollectionListAllocation): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp {
                val result = e.result.toLocalVarUse()
                val cls = e.type.pretype as ClassTypeEmbedding
                ctx.addDeclaration(e.result.toLocalVarDecl(ctx.source.asPosition))
                ctx.addStatement { Stmt.New(result, emptyList(), ctx.source.asPosition) }
                ctx.addStatement {
                    Stmt.Inhale(Exp.PredicateAccess(cls.uniquePredicateName, listOf(result), PermExp.FullPerm()), ctx.source.asPosition)
                }
                ctx.foldState?.acquire(ctx, OwnedPath(e.result))
                e.sequenceBinding.linearize().toViperBuiltinType(ctx).let { binding ->
                    ctx.addStatement { Stmt.Inhale(binding, ctx.source.asPosition) }
                }
                return result
            }

            override fun toViperUnusedResult(ctx: LinearizationContext) {
                toViper(ctx)
            }
        }

    override fun visitVarargArray(e: VarargArray): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            val model = VarargArrayModel.of(e.type)
            val copiesSpreadsLast = PrimitiveArrayEmbedding.of(e.type.pretype) != null
            val retained = mutableListOf<DenotedObject>()
            val segments = e.parts.mapIndexed { i, part ->
                val later = e.parts.drop(i + 1).map { it.value }
                val source = if (part is VarargPart.Element) ctx.moveSource(part.value, targetOwned = false) else null
                val value = snapshotBefore(part.value.linearize().toViper(ctx), later, ctx)
                retained += ctx.retainedVarargElements(part.value)
                if (part is VarargPart.Element) {
                    val denoted = ctx.objectsOf(part.value, part.denotes)
                    retained += denoted
                    ctx.finishMove(part.value, source, targetOwned = false, target = null, stored = value, denoted)
                }
                val segment = when {
                    model == null -> null
                    part is VarargPart.Spread -> {
                        val evaluatedSince = if (copiesSpreadsLast) later else emptyList()
                        lazy { model.copy(ctx, part.value, value, part.sourceOwned, evaluatedSince) }
                    }
                    else -> lazyOf(Exp.ExplicitSeq(listOf(model.elementOf(value, ctx.source.asPosition)), ctx.source.asPosition))
                }
                if (!copiesSpreadsLast) segment?.value
                segment
            }.map { it?.value }
            ctx.checkNoOtherOwner(retained)
            ctx.foldState?.captureVarargElements(e.result, retained)
            val result = e.result.toLocalVarUse()
            ctx.addDeclaration(e.result.toLocalVarDecl(ctx.source.asPosition))
            ctx.addStatement { Stmt.New(result, emptyList(), ctx.source.asPosition) }
            ctx.assumeNew(result)
            if (model != null) {
                val contents = segments.filterNotNull().reduceOrNull { left, right -> Exp.SeqAppend(left, right) }
                    ?: Exp.EmptySeq(model.elementType)
                model.allocate(ctx, result, contents)
                val arrayClass = PrimitiveArrayEmbedding.of(e.type.pretype)
                val column = ElementColumn(arrayClass)
                if (ctx.typeResolver.sharedColumns.tracksElements(column)) ctx.writeSharedContents(result, contents, column)
            }
            return result
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            toViper(ctx)
        }
    }

    override fun visitPrimitiveArrayInit(e: PrimitiveArrayInit): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            e.initialization.linearize().toViperUnusedResult(ctx)
            return e.array.linearize().toViper(ctx)
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            toViper(ctx)
        }
    }

    override fun visitOwnerMarkQuery(e: OwnerMarkQuery): Linearizable = object : OnlyToBuiltinLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp =
            e.type.injection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
            val marks = ctx.typeResolver.sharedColumns.marks
            val subject = e.subject.linearize().toViper(ctx)
            return when (e.kind) {
                OwnerMarkQuery.Kind.LIVE -> marks.live(subject, ctx.source.asPosition)
                OwnerMarkQuery.Kind.FROZEN -> marks.frozen(subject, ctx.source.asPosition)
            }
        }
    }

    override fun visitIntArrayContents(e: IntArrayContents): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            val array = e.array.linearize().toViper(ctx)
            val arrayPath = ctx.ownedReceiverPath(e.array, e.receiverOwned)
            val pos = ctx.source.asPosition
            val contents = SeqMultisetDomain.toMultiset(array.fieldAccess(contentsField, pos), pos = pos)
            return ctx.addOwnedRead(PrimitiveArrayEmbedding.INT.uniquePredicateAccess(array, pos), contents, e.type, arrayPath)
        }
    }

    override fun visitIterationSequenceContains(e: IterationSequenceContains): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp =
                RuntimeTypeDomain.boolInjection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
                val reference = e.element.linearize().toViper(ctx)
                val injection = e.element.type.injectionOrNull
                // Expose the inverse term when comparing boxed primitive values in a Ref sequence.
                val element = injection?.let { it.toRef(it.fromRef(reference)) } ?: reference
                return Exp.SeqContains(element, e.sequence.linearize().toViperBuiltinType(ctx), ctx.source.asPosition)
            }
        }

    override fun visitIterationSequenceGet(e: IterationSequenceGet): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp =
                if (e.direct) Exp.SeqIndex(
                    e.sequence.linearize().toViperBuiltinType(ctx), e.index.linearize().toViperBuiltinType(ctx), ctx.source.asPosition,
                ) else org.jetbrains.kotlin.formver.core.domains.IterationSequenceElementFunction.toFuncApp(
                    listOf(e.sequence.linearize().toViper(ctx), e.index.linearize().toViper(ctx)),
                    ctx.source.asPosition,
                )
        }

    /**
     * In an expression, the unmatched path is a call whose precondition proves it unreachable. In a method body it is
     * closed by statements instead: assuming the guaranteed facts and asserting `false` also cuts the path off, so
     * that later code does not see it.
     */
    override fun visitUnmatchedWhen(e: UnmatchedWhen): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            private val proof = SourceRole.Proof(org.jetbrains.kotlin.formver.common.KotlinCondition.ProofClause.EXHAUSTIVE_WHEN).asInfo

            override fun toViper(ctx: LinearizationContext): Exp =
                ctx.typeResolver.unmatchedWhen(e.type).toFuncApp(
                    listOf(e.guaranteed.linearize().toViperBuiltinType(ctx)), ctx.source.asPosition, proof,
                )

            override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) = toViperUnusedResult(ctx)

            override fun toViperUnusedResult(ctx: LinearizationContext) {
                val guaranteed = e.guaranteed.linearize().toViperBuiltinType(ctx)
                ctx.addStatement { Stmt.Inhale(guaranteed, ctx.source.asPosition) }
                ctx.addStatement { Stmt.Assert(Exp.BoolLit(false, ctx.source.asPosition), ctx.source.asPosition, proof) }
                ctx.foldState?.kill()
            }
        }

    override fun visitIterationSequenceOf(e: IterationSequenceOf): Linearizable =
        object : DirectResultLinearizable(e, this@LinearizationVisitor) {
            override fun toViper(ctx: LinearizationContext): Exp =
                RuntimeTypeDomain.iterationSequenceInjection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
                val pos = ctx.source.asPosition
                val elements = e.elements.evaluatedInOrder(ctx)
                return if (elements.isEmpty()) Exp.EmptySeq(Type.Ref, pos) else Exp.ExplicitSeq(elements, pos)
            }
        }

    override fun visitMultisetOf(e: MultisetOf): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp =
            RuntimeTypeDomain.multisetInjection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
            val pos = ctx.source.asPosition
            val elements = e.elements.evaluatedInOrder(ctx) { toViperBuiltinType(ctx) }
            return if (elements.isEmpty()) Exp.EmptyMultiset(Type.Int, pos) else Exp.ExplicitMultiset(elements, pos)
        }
    }

    /**
     * [index] as a Viper `Int`, first stored in a fresh variable unless it is a literal or linearizes to a variable.
     * Silicon relates the contents of an updated sequence, such as its `toMultiset`, to reads at the updated index only
     * when that index is atomic: with `s[j + 1 := v]` it does not re-establish the contents invariant of an in-place
     * insertion sort.
     */
    private fun atomicIndex(index: ExpEmbedding, ctx: LinearizationContext, later: List<ExpEmbedding>): Exp {
        if (index.ignoringMetaNodes() is LiteralEmbedding) return index.linearize().toViperBuiltinType(ctx)
        val ref = snapshotBefore(index.linearize().toViper(ctx), later, ctx)
        if (ref is Exp.LocalVar) return RuntimeTypeDomain.intInjection.fromRef(ref)
        val variable = ctx.freshAnonVar { int() }
        ctx.addStatement { Stmt.assign(variable.toViperExp(this), ref, source.asPosition) }
        return RuntimeTypeDomain.intInjection.fromRef(variable.toViperExp(ctx))
    }

    /** The values that [evaluate] gives these operands, each of which is evaluated before the next one. */
    private fun List<ExpEmbedding>.evaluatedInOrder(
        ctx: LinearizationContext,
        evaluate: Linearizable.() -> Exp = { toViper(ctx) },
    ): List<Exp> = mapIndexed { i, operand -> snapshotBefore(operand.linearize().evaluate(), drop(i + 1), ctx) }

    /** The [value] of an operand, in a temporary when it reads a local that one of the [later] operands assigns. */
    private fun snapshotBefore(value: Exp, later: List<ExpEmbedding>, ctx: LinearizationContext): Exp {
        val assigned = later.asSequence().flatMap { it.subtree() }.mapNotNull { it.assignedVariable() }
        if (assigned.none { value.mentions(it.name) }) return value
        val saved = ctx.freshViperVar(value.type)
        ctx.addDeclaration(saved.decl())
        ctx.addStatement { Stmt.assign(saved.use(), value, source.asPosition) }
        return saved.use()
    }

    override fun visitStringBuilderLength(e: StringBuilderLength): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp =
            readStringBuilder(e, ctx) { contents -> Exp.SeqLength(contents, ctx.source.asPosition) }
    }

    override fun visitStringBuilderToString(e: StringBuilderToString): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp = readStringBuilder(e, ctx) { contents -> contents }
    }

    /**
     * Runs the `StringBuilder` or `copyInto` updates that [value] consists of when they act on a path, the initialization of an
     * [PrimitiveArrayInit], an [InlineCall] whose callee returns `@Unique`, or a conditional or block that yields a fresh
     * unique value on every path, and returns the path, the call's result or the temporary that each path moves its
     * value into, which then moves in place of [value]. Any other [value] is returned unchanged. A move folds its
     * source before the value is evaluated, which would close the path before the updates open it again, and the
     * result of an inline call is held only once the call has run.
     */
    private fun runUpdatesOfPath(value: ExpEmbedding, ctx: LinearizationContext): ExpEmbedding {
        var root = value.ignoringCastsAndMetaNodes()
        if ((root is If || root is Block) && value.yieldsFreshUnique()) {
            if (root.hasNothingCallArm()) {
                throw UnsupportedFeatureException(ctx.source, "a Nothing-returning call in an owned conditional move")
            }
            val temporary = ctx.freshAnonVar(value.type)
            root.movedInto(temporary).linearize().toViperUnusedResult(ctx)
            return temporary
        }
        val target = (root as? Invocation)?.target
        if (target is InvocationTarget.ArrayBulkWrite && !target.fills && target.destinationOwned) {
            value.linearize().toViperUnusedResult(ctx)
            val path = root.ownedPath()!!
            return path.fields.fold<org.jetbrains.kotlin.formver.core.embeddings.properties.PathStep, ExpEmbedding>(path.root) { receiver, step ->
                step.valueOf(receiver)
            }
        }
        val allocated = when (root) {
            is PrimitiveArrayInit -> root.array
            is CollectionListAllocation -> root.result
            is ArrayCopy -> root.result
            is UnconstrainedOwnedValue -> root.result
            else -> null
        }
        if (allocated != null) {
            value.linearize().toViperUnusedResult(ctx)
            return allocated
        }
        if (root is InlineCall && root.returnsUnique) {
            value.linearize().toViperUnusedResult(ctx)
            return root.result
        }
        if (target !is InvocationTarget.BuilderWrite || root.ownedPath() == null) return value
        (if (value.isShared()) value else root).linearize().toViperUnusedResult(ctx)
        while (root is Invocation && root.target is InvocationTarget.BuilderWrite)
            root = root.operands.first().value.ignoringCastsAndMetaNodes()
        return root
    }

    /** The value [read] makes of the contents of [e]'s builder, under the builder's unique predicate. */
    private fun readStringBuilder(e: StringBuilderRead, ctx: LinearizationContext, read: (contents: Exp) -> Exp): Exp {
        val builder = e.builder.linearize().toViper(ctx)
        val builderPath = ctx.ownedReceiverPath(e.builder, e.receiverOwned)
        val pos = ctx.source.asPosition
        return ctx.addOwnedRead(
            StringBuilderEmbedding.uniquePredicateAccess(builder, pos),
            read(StringBuilderEmbedding.contents(builder, pos)),
            e.type,
            builderPath,
        )
    }

    // endregion

    // region Assignment / Declaration

    override fun visitAssign(e: Assign): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            val rhs = runUpdatesOfPath(e.rhs, ctx)
            val source = ctx.moveSource(rhs, e.targetOwned)
            rhs.linearize().toViperStoringIn(LinearizationVariableEmbedding(e.lhs.name, e.lhs.type), ctx)
            ctx.finishMove(rhs, source, e.targetOwned, OwnedPath(e.lhs), e.lhs.toViperExp(ctx), ctx.objectsOf(rhs, e.denotes))
        }
    }

    override fun visitDeclare(e: Declare): Linearizable = object : UnitResultLinearizable(e) {
        override fun toViperUnusedResult(ctx: LinearizationContext) {
            ctx.addDeclaration(e.variable.toLocalVarDecl(ctx.source.asPosition))
            val initializer = e.initializer?.let { runUpdatesOfPath(it, ctx) } ?: return
            val source = ctx.moveSource(initializer, e.targetOwned)
            ctx.recordPicture(e.variable, initializer)
            initializer.linearize().toViperStoringIn(LinearizationVariableEmbedding(e.variable.name, e.variable.type), ctx)
            if (e.variable is AnonymousVariableEmbedding && e.targetOwned != true) ctx.capture(e.variable, initializer, e.denotes)
            ctx.finishMove(
                initializer, source, e.targetOwned, OwnedPath(e.variable), e.variable.toViperExp(ctx), ctx.objectsOf(initializer, e.denotes),
            )
        }
    }

    // endregion

    // region ForAll / Acc

    override fun visitForAllEmbedding(e: ForAllEmbedding): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp =
            RuntimeTypeDomain.boolInjection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
            val (conjunction, viperTriggers) = getQuantifierParts(e.variable, e.conditions, e.triggerExpressions, ctx)
            return Exp.Forall(
                variables = listOf(e.variable.toLocalVarDecl()),
                triggers = viperTriggers,
                exp = quantifierDomain(e.variable, viperTriggers, ctx)?.let { Exp.Implies(it, conjunction) } ?: conjunction,
                pos = ctx.source.asPosition,
                info = e.sourceRole.asInfo,
            )
        }
    }

    override fun visitExistsEmbedding(e: ExistsEmbedding): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp =
            RuntimeTypeDomain.boolInjection.toRef(toViperBuiltinType(ctx), pos = ctx.source.asPosition)

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
            val (conjunction, viperTriggers) = getQuantifierParts(e.variable, e.conditions, e.triggerExpressions, ctx)
            return Exp.Exists(
                variables = listOf(e.variable.toLocalVarDecl()),
                triggers = viperTriggers,
                exp = quantifierDomain(e.variable, viperTriggers, ctx)?.let { Exp.And(it, conjunction) } ?: conjunction,
                pos = ctx.source.asPosition,
                info = e.sourceRole.asInfo,
            )
        }
    }

    private fun quantifierDomain(variable: VariableEmbedding, triggers: List<Exp.Trigger>, ctx: LinearizationContext): Exp? = when {
        variable.isOriginallyRef -> variable.toViperExp(ctx).isOf(variable.type.runtimeType)
        variable.type.pretype == StringTypeEmbedding -> IntegerBounds.string(variable.toLocalVarUse(ctx.source.asPosition))
        else -> IntegerKind.entries.firstOrNull { it.pretype == variable.type.pretype }?.let {
            val variableUse = variable.toLocalVarUse(ctx.source.asPosition)
            if (triggers.isEmpty()) {
                // Membership provides a matchable injection term for the triggers Silicon infers.
                Exp.And(it.range(variableUse), variable.toViperExp(ctx).isOf(variable.type.runtimeType))
            } else {
                // The `RuntimeType` axiom on the injection implies membership, so a trigger set makes it redundant.
                // The bounds are written lower bound first: Silicon's proof search over the array quantifiers of a
                // permutation swap does not finish within the budget when the lower bound is written `v >= lower`.
                Exp.And(IntegerBounds.literal(it.lower) le variableUse, variableUse le IntegerBounds.literal(it.upper))
            }
        }
    }

    override fun visitAccEmbedding(e: AccEmbedding): Linearizable = object : OnlyToBuiltinLinearizable(e, this@LinearizationVisitor) {
        override fun toViperBuiltinType(ctx: LinearizationContext): Exp {
            val field = Exp.FieldAccess(
                e.receiver.linearize().toViper(ctx),
                e.field.toViper(),
                ctx.source.asPosition,
            )
            return Exp.Acc(
                field = field,
                perm = e.perm,
                pos = ctx.source.asPosition,
                info = e.sourceRole.asInfo,
            )
        }
    }

    override fun visitPermissionLit(e: PermissionLit): Linearizable =
        error("PermissionLit should not be linearized; it is consumed directly by `acc` argument handling")

    // endregion

    // region Meta / Sharing

    override fun visitWithPosition(e: WithPosition): Linearizable {
        val innerLinearizable = attributingFailuresTo(e.source) { e.inner.accept(copy(source = e.source)) }
        fun <R> LinearizationContext.positioned(action: LinearizationContext.() -> R): R =
            attributingFailuresTo(e.source) { withPosition(e.source, action) }
        fun Exp.annotated(): Exp = e.sourceRole?.let { Exp.WithInfo(this, it.asInfo) } ?: this
        return object : Linearizable {
            override fun toViper(ctx: LinearizationContext): Exp =
                ctx.positioned { innerLinearizable.toViper(this).annotated() }

            override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
                ctx.positioned { innerLinearizable.toViperStoringIn(result, this) }
            }

            override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
                ctx.positioned { innerLinearizable.toViperMaybeStoringIn(result, this) }
            }

            override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
                ctx.positioned { innerLinearizable.toViperBuiltinType(this).annotated() }

            override fun toViperBuiltinTypeAs(type: TypeEmbedding, ctx: LinearizationContext): Exp =
                ctx.positioned { innerLinearizable.toViperBuiltinTypeAs(type, this).annotated() }

            override fun toViperUnusedResult(ctx: LinearizationContext) {
                ctx.positioned { innerLinearizable.toViperUnusedResult(this) }
            }
        }
    }

    override fun visitSharingContext(e: SharingContext): Linearizable = object : Linearizable {
        override fun toViper(ctx: LinearizationContext): Exp =
            e.inner.linearize().toViper(ctx).also { e.sharedExp = null }

        override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
            e.inner.linearize().toViperStoringIn(result, ctx)
            e.sharedExp = null
        }

        override fun toViperMaybeStoringIn(result: VariableEmbedding?, ctx: LinearizationContext) {
            e.inner.linearize().toViperMaybeStoringIn(result, ctx)
            e.sharedExp = null
        }

        override fun toViperBuiltinType(ctx: LinearizationContext): Exp =
            e.inner.linearize().toViperBuiltinType(ctx).also { e.sharedExp = null }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            e.inner.linearize().toViperUnusedResult(ctx)
            e.sharedExp = null
        }
    }

    override fun visitShared(e: Shared): Linearizable = object : StoredResultLinearizable(e) {
        override fun toViper(ctx: LinearizationContext): Exp =
            e.context.tryInitShared { e.inner.linearize().toViper(ctx) }

        override fun toViperStoringIn(result: VariableEmbedding, ctx: LinearizationContext) {
            if (e.context.sharedExp != null) ctx.store(result, this)
            else e.context.tryInitShared { e.inner.linearize().toViperStoringIn(result, ctx); result.toViperExp(ctx) }
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            e.context.tryInitShared {
                e.inner.linearize().toViperUnusedResult(ctx); UnitLit.pureToViper(toBuiltin = false, ctx.typeResolver)
            }
        }
    }

    // endregion

    // region Lambda

    override fun visitCallableReferenceValue(e: CallableReferenceValue): Linearizable {
        val lambda = e.materialize()
        return e.capture?.let { blockOf(it, lambda).linearize() } ?: visitLambdaExp(lambda)
    }

    /**
     * A lambda that is invoked in place is inlined at its invocation and never linearized as a value. As a value, it is
     * a fresh object of its function type or SAM interface type. Each local `var` and owned object it captures is shared.
     */
    override fun visitLambdaExp(e: LambdaExp): Linearizable = object : DirectResultLinearizable(e, this@LinearizationVisitor) {
        override fun toViper(ctx: LinearizationContext): Exp {
            createAsValue(e, ctx)
            return ctx.freshAnonVar(e.type).withInvariants {
                proven = true
            }.linearize().toViper(ctx)
        }

        override fun toViperUnusedResult(ctx: LinearizationContext) {
            toViper(ctx)
        }
    }

    /**
     * Shares what the lambda value [e] captures. A captured lambda, one an inline call passes for a parameter, is
     * created as a value too.
     */
    private fun createAsValue(e: LambdaExp, ctx: LinearizationContext) {
        val unflagged = e.sharedLocalFlags.filterValues { it == null }.keys
        if (unflagged.isNotEmpty()) throw UnsupportedFeatureException(
            e.function.source,
            "a lambda value that assigns local vars without a shared-local flag: ${unflagged.joinToString { "'${it.name}'" }}"
        )
        for (flag in e.sharedLocalFlags.values.filterNotNull()) Assign(flag, BooleanLit(true)).linearize().toViperUnusedResult(ctx)
        for ((symbol, root) in e.capturedRoots) {
            when (val captured = root.ignoringCastsAndMetaNodes()) {
                is CallableReferenceValue -> createAsValue(captured.materialize(), ctx)
                is LambdaExp -> createAsValue(captured, ctx)
                else -> ctx.shareCapturedRoot(e, symbol, root)
            }
        }
        e.registerAsValue()
    }

    // endregion
}

/**
 * Gives up the unique predicate of a root of class type a lambda value captures, whatever share of it is held.
 * A root the fold state does not hold owns nothing, and its value may equal that of a held root in the encoding, so
 * nothing is given up for it. The fold state tracks a borrowed view under its source, so a view is given up here.
 */
private fun LinearizationContext.shareCapturedRoot(lambda: LambdaExp, symbol: FirBasedSymbol<*>, root: ExpEmbedding) {
    val cls = (root.type.pretype as? ClassTypeEmbedding)?.takeUnless { with(typeResolver) { it.isManual } } ?: return
    val variable = root.ignoringCastsAndMetaNodes() as? VariableEmbedding
        ?: throw UnsupportedFeatureException(
            lambda.function.source, "a lambda value that captures '${(symbol as? FirVariableSymbol<*>)?.name ?: "this"}', which is not bound to a variable"
        )
    foldState?.let { state ->
        val path = OwnedPath(variable)
        if (state.holds(path)) {
            state.close(this, path)
            state.release(this, path)
        } else if (variable.viewSource == null) return
    }
    if (variable.viewSource != null) forgetForOwned()
    val pos = source.asPosition
    val receiver = listOf(variable.toViperExp(this))
    val held = PermExp.CurrentPredicatePerm(cls.uniquePredicateName, receiver, pos)
    addStatement { Stmt.Exhale(Exp.PredicateAccess(cls.uniquePredicateName, receiver, held, pos), pos) }
}

private fun <R> LinearizationContext.withFoldStateRestored(action: LinearizationContext.() -> R): R {
    val state = foldState ?: return action()
    val entry = state.snapshot()
    val result = action()
    state.restore(state.join(this, state.snapshot(), entry))
    return result
}

/** That the contents of the array [root], held folded, are those it held at [entry]. */
private fun unchangedContents(root: VariableEmbedding, entry: SymbolicName): Exp {
    val array = root.toLocalVarUse()
    val contents = PrimitiveArrayEmbedding.of(root.type.pretype)?.let {
        Exp.Unfolding(it.uniquePredicateAccess(array), array.fieldAccess(contentsField))
    } ?: Exp.Unfolding(GenericArrayEmbedding.uniquePredicateAccess(array), array.fieldAccess(GenericArrayEmbedding.contentsField))
    return Exp.WithInfo(contents eq Exp.LabelledOld(contents, entry), SourceRole.Proof(KotlinCondition.ProofClause.LOOP_INVARIANT).asInfo)
}

/**
 * Fails when one of [invariants] reads through a root that one of [shapes] holds open around a hole: such a read
 * needs the root's predicate folded.
 */
private fun LinearizationContext.requireFoldedReads(invariants: List<ExpEmbedding>, shapes: List<OwnedShape>) {
    val open = shapes.filter { it.holes.isNotEmpty() }.associateBy { it.root.name }
    if (open.isEmpty()) return
    fun ExpEmbedding.openRead(): OwnedPath? = when (this) {
        is FieldAccess -> receiver.ownedPath()?.takeIf { receiverOwned && it.root.name in open }
        is UniqueValAccess -> receiver.ownedPath()?.takeIf { receiverOwned && it.root.name in open }
        is FunctionCall -> args.withIndex().firstNotNullOfOrNull { (index, arg) ->
            val reads = function.formalArgs[index].isUnique ||
                ownedArguments[index] == true && index in typeResolver.pictures.readsOf(function.name)
            arg.ownedPath()?.takeIf { reads && it.root.name in open }
        }
        is RepresentationObserverCall, is Invocation, is InlineCall, is PureCallbackApplication,
        is LemmaCall, is OpaqueExpression, is ObjectEquality -> null
        is WriteNode, is ForgetNode, is PlainNode -> null
    } ?: children().firstNotNullOfOrNull { it.openRead() }
    val read = invariants.firstNotNullOfOrNull { it.openRead() } ?: return
    val shape = open.getValue(read.root.name)
    val hole = OwnedPath(shape.root, shape.holes.first())
    throw FoldStateException(
        source,
        FoldOwnershipCondition(FoldOwnershipRule.LOOP_INVARIANT_HOLE, read.toConversionPath(), hole.toConversionPath()),
    )
}

/**
 * The tracked path of an owned [receiver], or `null` when the access havocs or drops.
 *
 * An owned receiver the fold state cannot name, one that is not a variable followed by `@Unique` properties, is read
 * with a havoc: the value read is unconstrained, so this is sound. A write through it would leave the value its
 * predicate holds stale, so it is an error. So is a write through a [receiver] that is not owned as a whole but may
 * denote an object the function owns, such as a conditional with an owned arm. For a write, [written] is what [receiver] may denote.
 */
private fun LinearizationContext.ownedReceiverPath(
    receiver: ExpEmbedding,
    receiverOwned: Boolean,
    written: List<DenotedObject>? = null,
): OwnedPath? {
    val isWrite = written != null
    if (foldState != null && with(typeResolver) { (receiver.type.pretype as? ClassTypeEmbedding)?.isManual } != false) return null
    if (!receiverOwned) {
        val mayWriteOwned = written != null && receiver.ownedPath() == null &&
            foldState?.let { state -> written.any { state.mayOwn(it.path) } } == true
        if (mayWriteOwned) {
            throw FoldStateException(source,
                FoldOwnershipCondition(FoldOwnershipRule.UNTRACKED_WRITE_RECEIVER, writeSite = source))
        }
        return null
    }
    if (!isWrite && equalityEvaluation != EqualityEvaluation.EXECUTED) return receiver.pureReadPath()
    if (foldState == null) return null
    val path = receiver.ownedPath()
    if (path == null && isWrite) {
        throw FoldStateException(source,
            FoldOwnershipCondition(FoldOwnershipRule.UNTRACKED_WRITE_RECEIVER, writeSite = source))
    }
    return path
}


private fun arraySizeOf(array: Exp, primitive: PrimitiveArrayEmbedding?, pos: Position): Exp =
    if (primitive == null) GenericArrayEmbedding.arraySize(array, pos) else PrimitiveArrayEmbedding.arraySize(array, pos)

private fun contentsOf(array: Exp, primitive: PrimitiveArrayEmbedding?, pos: Position): Exp.FieldAccess =
    array.fieldAccess(if (primitive == null) GenericArrayEmbedding.contentsField else contentsField, pos)

private fun LinearizationContext.assertArrayBounds(vararg conditions: Exp) = conditions.forEach { condition ->
    addStatement { Stmt.Assert(condition, source.asPosition, SourceRole.Proof(KotlinCondition.ProofClause.ASSERTION).asInfo) }
}

/** Assert that [index] is a valid index into [array], reporting a failure as an array bounds error. */
private fun LinearizationContext.assertInBounds(array: Exp, index: Exp, arraySymbol: FirBasedSymbol<*>?, generic: Boolean = false) {
    val pos = source.asPosition
    fun role(bound: SourceRole.ArrayElementAccessCheck.Bound) = SourceRole.ArrayElementAccessCheck(bound, arraySymbol).asInfo
    addStatement { Stmt.Assert(Exp.GeCmp(index, Exp.IntLit(0), pos, role(SourceRole.ArrayElementAccessCheck.Bound.NEGATIVE)), pos) }
    addStatement {
        Stmt.Assert(Exp.LtCmp(index, if (generic) GenericArrayEmbedding.arraySize(array, pos) else PrimitiveArrayEmbedding.arraySize(array, pos), pos, role(SourceRole.ArrayElementAccessCheck.Bound.NOT_BELOW_SIZE)), pos)
    }
}

/**
 * Whether the callee has the argument for [formal] on loan. A callee that only reads an operand borrows it where the parameter
 * is `@Borrowed`, and otherwise the caller lends it nothing.
 */
private fun isLoan(formal: VariableEmbedding, mode: OperandMode): Boolean =
    mode == OperandMode.Lend || mode == OperandMode.LendOwned || mode == OperandMode.Read && formal.isBorrowed

/** The held [path] that a call passes for [formal] with [mode]. */
private data class HeldArgument(val path: OwnedPath, val formal: VariableEmbedding, val mode: OperandMode)

/**
 * The arguments that are held paths, but for a parameter left unused. An argument lent as a shared object that is not a path
 * itself stands for every held path it may denote.
 */
private fun LinearizationContext.heldPaths(
    operands: List<InvocationOperand>,
    formals: List<VariableEmbedding>,
): List<HeldArgument> {
    val state = foldState ?: return emptyList()
    return operands.zip(formals).filterNot { (_, formal) -> formal.isUnused }.flatMap { (operand, formal) ->
        val own = listOfNotNull(operand.value.ownedPath())
        val paths = if (isLoan(formal, operand.mode) && state.lendsShared(formal)) own + objectsOf(operand).map { it.path } else own
        paths.distinct().filter(state::holds).map { HeldArgument(it, formal, operand.mode) }
    }
}

/** Takes back [lent], the held arguments of a call with their parameters, from a callee that with [returnsOwned] returns an owned object. */
private fun LinearizationContext.takeBack(lent: List<HeldArgument>, returnsOwned: Boolean) {
    val state = foldState ?: return
    state.lend(lent.filter { isLoan(it.formal, it.mode) && !it.formal.isHeldFormal }.map { it.path }, returnsOwned)
    for ((path, formal, mode) in lent) {
        when {
            mode.givesUp -> state.releaseToCallee(this, path, formal)
            !isLoan(formal, mode) -> {}
            // The callee only reads a `@Held` argument.
            formal.isHeldFormal -> {}
            // The callee may write through its shared view of the argument, so the caller's values are stale.
            state.lendsShared(formal) -> {
                state.refresh(this, path)
                state.reclaimElements(this, path)
            }
            else -> state.restoreBorrowed(this, path, state.trackedClass(formal.type))
        }
    }
}

/** Gives the body of an inline call what [binding] holds for it on entry. */
private fun LinearizationContext.enterBinding(binding: RootBinding, state: FoldState) {
    val path = OwnedPath(binding.variable)
    when (binding.mode) {
        BindingMode.Borrowed, BindingMode.Consumed -> {
            binding.takenPath?.let { takeOperand(it, path) }
            if (!binding.familyUpcast) exposeFor(path, binding.formal)
        }
        BindingMode.Released -> {
            val denoted = objectsOf(binding.argument, binding.denotes)
            val reached = if (binding.denotes == null) binding.argument.denotedPaths(state) { true }.toList() else denoted.map { it.path }
            if (reached.any(state::mayOwn)) markSharedOwned()
            assumeOwnedNew(binding.argument)
            state.release(this, path)
            if (!binding.formal.isBorrowed) {
                state.share(denoted)
                state.capture(binding.variable, emptyList())
            }
        }
    }
}

/** Moves what [source] holds to the temporary [target], which an operand of an inline call stored before the later operands ran. */
private fun LinearizationContext.takeOperand(source: OwnedPath, target: OwnedPath) {
    val state = foldState ?: return
    val denoted = state.capturedAt(target)
    checkStillOwned(denoted)
    denoted.firstOrNull(state::isReplaced)?.let { rejectOperand(FoldOwnershipRule.REPLACED_OPERAND, it) }
    state.capture(target.root, emptyList())
    state.tidy(this, source)
    state.transfer(this, source, target)
}

/**
 * Takes back from the body of an inline call what [binding] held for it, on exit. A borrowed path with fields hands
 * its predicate back from the temporary that held it, which needs the path to be empty still. A `@Borrowed` parameter
 * that holds nothing may have been written to, so every held path its argument may denote gets fresh values.
 */
private fun LinearizationContext.exitBinding(binding: RootBinding, state: FoldState) {
    val path = OwnedPath(binding.variable)
    when (binding.mode) {
        BindingMode.Consumed -> state.release(this, path)
        BindingMode.Borrowed -> {
            state.close(this, path)
            val retained = binding.retainedPath ?: return
            if (state.holds(retained)) {
                throw FoldStateException(
                    source,
                    FoldOwnershipCondition(FoldOwnershipRule.BORROWED_ASSIGNMENT, retained.toConversionPath()),
                )
            }
            if (binding.familyUpcast) {
                val own = state.trackedClass(retained.fields.lastOrNull()?.type ?: retained.root.type)!!
                val family = state.trackedClass(binding.formal.type)!!
                state.restoreFamily(this, own, family, path)
                state.vacate(this, path)
                state.acquire(this, retained)
            } else state.transfer(this, path, retained)
        }
        BindingMode.Released -> if (binding.formal.isBorrowed) {
            for (lent in objectsOf(binding.argument, binding.denotes).map { it.path }.filter(state::holds).distinct()) {
                if (state.isConstructionRoot(lent)) state.tidy(this, lent) else state.close(this, lent)
                state.refresh(this, lent)
            }
        }
    }
}

/** Transfer fresh concrete arguments into the callee's ownership presentation, recording loans. */
private fun LinearizationContext.coerceFreshArguments(
    args: List<ExpEmbedding>,
    formals: List<VariableEmbedding>,
    values: List<Exp>,
): List<Triple<Int, ClassTypeEmbedding, ClassTypeEmbedding>> {
    if (foldState == null) return emptyList()
    val loans = mutableListOf<Triple<Int, ClassTypeEmbedding, ClassTypeEmbedding>>()
    args.zip(formals).forEachIndexed { index, (arg, formal) ->
        if (!formal.isUnique || !arg.isFreshUnique()) return@forEachIndexed
        val from = arg.ignoringCastsAndMetaNodes().type.pretype as? ClassTypeEmbedding ?: return@forEachIndexed
        val to = formal.type.pretype as? ClassTypeEmbedding ?: return@forEachIndexed
        if (from == to || !typeResolver.isFamilyView(to)) return@forEachIndexed
        if (!typeResolver.isSubtype(from, to)) throw FoldStateException(source, FoldOwnershipCondition(FoldOwnershipRule.DOWNCAST, typeName = to.name.sourceSpelling))
        val method = typeResolver.familyTransfer(from, to).method
        addFamilyCall(values[index], arg.type.isNullable, method)
        if (formal.isBorrowed) loans += Triple(index, from, to)
    }
    return loans
}

private fun LinearizationContext.addFamilyCall(value: Exp, nullable: Boolean, method: Method) {
    val call = method.toMethodCall(listOf(value), emptyList(), source.asPosition)
    addStatement {
        if (nullable) Stmt.If(
            Exp.NeCmp(value, RuntimeTypeDomain.nullValue(pos = source.asPosition), source.asPosition),
            Stmt.Seqn(listOf(call)), Stmt.Seqn(), source.asPosition,
        ) else call
    }
}

/** Make the folded predicate that the `@Unique` parameter [formal] takes held for the argument [path]. */
private fun LinearizationContext.exposeFor(path: OwnedPath, formal: VariableEmbedding) {
    val state = foldState ?: return
    val cls = state.trackedClass(formal.type) ?: return state.close(this, path)
    state.expose(this, path, cls)
}

/**
 * Fold the predicates of [cls] and its superclasses for [obj], which a constructor returned open, the topmost first.
 * Folding takes the predicates of the arguments the constructor stored in `@Unique` properties.
 */
private fun LinearizationContext.foldConstructed(obj: VariableEmbedding, cls: ClassTypeEmbedding) {
    val exp = obj.toViperExp(this)
    val info = SourceRole.Ownership("`${cls.name.sourceSpelling}`", SourceRole.Ownership.Site.Construction).asInfo
    for (chainClass in generateSequence(cls, typeResolver::superClass).toList().asReversed()) {
        addStatement { Stmt.Fold(hierarchyPredicateAccess(exp, chainClass, source, info), source.asPosition, info) }
    }
}

/**
 * The contents of the array [value] that [source] evaluated to and no held path names, in the form of an owned array:
 * the shared elements when these have a column and the array is not [owned], and otherwise unknown.
 */
private fun LinearizationContext.unownedContents(
    source: ExpEmbedding, owned: Boolean, value: Exp, size: Exp, column: ElementColumn,
    operands: List<ExpEmbedding> = listOf(source),
): Exp {
    if (owned || !typeResolver.sharedColumns.tracksElements(column)) return unknownArrayContents(size, column.arrayClass)
    forgetYieldedOwned(listOf(source), operands)
    return sharedContents(value, column)
}

/** The contents of an array of class [primitive] or `Array<T>` whose [count] elements are all the reference [element]. */
private fun repeated(element: Exp, count: Exp, primitive: PrimitiveArrayEmbedding?, pos: Position): Exp =
    if (primitive == null) GenericArrayEmbedding.repeatFunction.toFuncApp(listOf(element, count), pos)
    else PrimitiveArrayEmbedding.repeatFunction.toFuncApp(
        listOf(primitive.element.type.injectionOrNull!!.fromRef(element, pos = pos), count), pos,
    )

/** Element [index] of the shared [array] in [column] that [source] evaluated to, or `null` where no column holds it. */
private fun LinearizationContext.readSharedElement(
    source: ExpEmbedding, array: Exp, column: ElementColumn, index: Exp, type: TypeEmbedding,
    operands: List<ExpEmbedding>,
): Exp? {
    if (typeResolver.sharedColumns.tracksElements(column)) forgetYieldedOwned(listOf(source), operands)
    return addSharedElementRead(array, column, index, type)
}

private fun ExpEmbedding.isUnownedElementRead(): Boolean =
    (ignoringMetaNodes() as? GenericArrayGet)?.let { !it.receiverOwned && it.type.isElementColumnType } == true

/**
 * A fresh sequence of [size] elements, for what an array that is not owned holds when it is read. The elements of a
 * [primitive] array lie in its element type's range.
 */
internal fun LinearizationContext.unknownArrayContents(size: Exp, primitive: PrimitiveArrayEmbedding?): Exp {
    val pos = source.asPosition
    val contents = freshViperVar(Type.Seq(if (primitive == null) Type.Ref else Type.Int))
    addDeclaration(contents.decl())
    addStatement { Stmt.Inhale(Exp.SeqLength(contents.use(), pos) eq size, pos) }
    if (primitive != null) {
        addStatement {
            Stmt.Inhale(Exp.forall(freshViperVar(Type.Int)) { i ->
                assumption { Exp.LeCmp(Exp.IntLit(0), i) }
                assumption { Exp.LtCmp(i, size) }
                primitive.element.range(simpleTrigger { Exp.SeqIndex(contents.use(), i) })
            }, pos)
        }
    }
    return contents.use()
}

/** Assumes, as a read would, that each element of [contents] below all of [bounds] has the static type [type]. */
private fun LinearizationContext.assumeElementTypes(contents: Exp, bounds: List<Exp>, type: TypeEmbedding) = addStatement {
    Stmt.Inhale(Exp.forall(freshViperVar(Type.Int)) { i ->
        assumption { Exp.LeCmp(Exp.IntLit(0), i) }
        bounds.forEach { assumption { Exp.LtCmp(i, it) } }
        simpleTrigger { Exp.SeqIndex(contents, i) } isOf type.runtimeType
    }, source.asPosition)
}

private fun LinearizationContext.copyArraySlice(
    result: VariableEmbedding,
    primitive: PrimitiveArrayEmbedding?,
    contents: Exp,
    from: Exp,
    count: Exp,
    newSize: Exp?,
): Exp {
    val pos = source.asPosition
    val elements = if (newSize == null) Exp.SeqTake(Exp.SeqDrop(contents, from, pos), count, pos) else {
        val padding = Exp.TernaryExp(Exp.GtCmp(newSize, count), Exp.Sub(newSize, count, pos), Exp.IntLit(0), pos)
        val defaults = if (primitive == null) repeated(RuntimeTypeDomain.nullValue(), padding, null, pos)
            else PrimitiveArrayEmbedding.repeatFunction.toFuncApp(listOf(Exp.IntLit(0), padding), pos)
        Exp.SeqAppend(Exp.SeqTake(contents, newSize, pos), defaults, pos)
    }
    val copy = result.toLocalVarUse()
    addDeclaration(result.toLocalVarDecl(pos))
    addStatement { Stmt.New(copy, emptyList(), pos) }
    val predicate = primitive?.uniquePredicateAccess(copy) ?: GenericArrayEmbedding.uniquePredicateAccess(copy)
    val size = if (primitive == null) GenericArrayEmbedding.arraySize(copy, pos) else PrimitiveArrayEmbedding.arraySize(copy, pos)
    val storage = if (primitive == null) GenericArrayEmbedding.contentsField else contentsField
    addStatement { Stmt.Inhale(predicate, pos) }
    foldState?.acquire(this, OwnedPath(result))
    val initialized = Exp.And(
        size eq (newSize ?: count),
        Exp.Unfolding(predicate, copy.fieldAccess(storage, pos) eq elements, pos),
    )
    addStatement { Stmt.Inhale(initialized, pos) }
    return copy
}

/** Whether [this] produces a value whose unique predicate the caller receives. */
private fun ExpEmbedding.isFreshUnique(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is Invocation -> when (val target = exp.target) {
        is InvocationTarget.Method -> target.callable.callableType.returnsUnique && !target.callable.sharesConstructed
        InvocationTarget.FunctionValue, is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> false
    }
    is FunctionCall -> exp.function.callableType.returnsUnique
    is NullLit, is CollectionListAllocation, is UnconstrainedOwnedValue -> true
    is ArrayCopy -> true
    is RepresentationObserverCall, is InlineCall, is PureCallbackApplication, is LemmaCall,
    is OpaqueExpression, is ObjectEquality -> false
    is Assign, is BindOwnedField -> false
    is ForgetNode, is PlainNode -> false
}

/** Whether [this] node itself forgets everything that the columns hold, apart from a call, which makes a loop condition impure. */
private fun ExpEmbedding.forgetsColumns(): Boolean = when (this) {
    is ForgetSharedState, is ForgettingRead -> true
    is Invocation -> target.let { it is InvocationTarget.Unmodelled && !it.effect.keepsSharedState }
    is FunctionCall, is RepresentationObserverCall, is InlineCall, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression, is ObjectEquality -> false
    is WriteNode, is PlainNode -> false
}

/**
 * Whether [this] yields a fresh unique value on every path: a fresh unique value itself, the result of an inline call
 * whose callee returns `@Unique`, or a block or conditional whose completing arms end in such values. A shared block
 * or conditional has already run, so it does not.
 */
private fun ExpEmbedding.yieldsFreshUnique(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is If -> !isShared() && exp.thenBranch.armYieldsFreshUnique() && exp.elseBranch.armYieldsFreshUnique()
    is Block -> !isShared() && exp.exps.lastOrNull()?.yieldsFreshUnique() ?: false
    is InlineCall -> exp.returnsUnique
    else -> exp.isFreshUnique()
}

/** Whether [this] is a [Shared] expression under casts and meta nodes. */
private fun ExpEmbedding.isShared(): Boolean = when (this) {
    is Shared -> true
    is WithPosition -> inner.isShared()
    is SharingContext -> inner.isShared()
    is Cast -> inner.isShared()
    is CheckedCast -> inner.isShared()
    is InhaleInvariants -> exp.isShared()
    else -> false
}

private fun CallNode.returnsNothing(): Boolean = type.pretype == NothingTypeEmbedding && !type.flags.nullable

private fun ExpEmbedding.hasNothingCallArm(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is If -> exp.thenBranch.hasNothingCallArm() || exp.elseBranch.hasNothingCallArm()
    is Block -> exp.exps.lastOrNull()?.hasNothingCallArm() ?: false
    is Invocation -> when (exp.target) {
        is InvocationTarget.Method -> exp.returnsNothing()
        InvocationTarget.FunctionValue, is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> false
    }
    is FunctionCall, is InlineCall -> exp.returnsNothing()
    is RepresentationObserverCall, is PureCallbackApplication, is LemmaCall, is OpaqueExpression,
    is ObjectEquality -> false
    is WriteNode, is ForgetNode, is PlainNode -> false
}

private fun ExpEmbedding.endsAbnormally(): Boolean = when (val exp = ignoringCastsAndMetaNodes()) {
    is Unreachable, is Goto, is UnmatchedWhen -> true
    is Block -> exp.exps.lastOrNull()?.endsAbnormally() ?: false
    else -> false
}

private fun ExpEmbedding.armYieldsFreshUnique(): Boolean = endsAbnormally() || yieldsFreshUnique()

/** [this], which [yieldsFreshUnique], with each value it yields moved into [target]. */
private fun ExpEmbedding.movedInto(target: VariableEmbedding): ExpEmbedding = when (val exp = ignoringCastsAndMetaNodes()) {
    is If -> If(exp.condition, exp.thenBranch.moveArmInto(target), exp.elseBranch.moveArmInto(target), buildType { unit() })
    is Block -> Block { addAll(exp.exps.dropLast(1)); add(exp.exps.last().movedInto(target)) }
    else -> Assign(target, this, targetOwned = true)
}

private fun ExpEmbedding.moveArmInto(target: VariableEmbedding): ExpEmbedding =
    if (endsAbnormally()) this else movedInto(target)

/**
 * Prepares a move out of [value] before it is linearized: when [value] is a held path, folds what can be folded under
 * it, keeping its holes, and returns it.
 * [targetOwned] is `null` when the store is not a move in the source.
 */
private fun LinearizationContext.moveSource(value: ExpEmbedding, targetOwned: Boolean?): OwnedPath? {
    val state = foldState ?: return null
    if (targetOwned == null) return null
    val path = value.ownedPath()?.takeIf { state.holds(it) } ?: return null
    if (targetOwned) state.tidy(this, path)
    return path
}

/**
 * Completes a move of [value] into [target] after the store. An owned target takes the predicate of [source] or of
 * a fresh unique value; otherwise the predicate of [source] is leaked. [stored] is what [value] evaluated to,
 * and [denoted] are the objects it may be.
 * [operands] are as for [forgetYieldedOwned].
 */
private fun LinearizationContext.finishMove(
    value: ExpEmbedding,
    source: OwnedPath?,
    targetOwned: Boolean?,
    target: OwnedPath?,
    stored: Exp?,
    denoted: List<DenotedObject>,
    operands: List<ExpEmbedding> = listOf(value),
) {
    val state = foldState ?: return
    if (targetOwned == false) state.share(denoted)
    if (targetOwned == true && source == null) state.recordUnheldTransfer(denoted)
    when {
        targetOwned != true || target == null ->
            if (source != null) {
                forgetReassigned(listOf(value), operands)
                state.release(this, source)
            } else {
                shareYieldedOwned(value, operands)
                if (targetOwned == false && stored != null) shareNewObject(value, stored)
            }
        source != null -> state.transfer(this, source, target)
        value.isFreshUnique() -> {
            val from = state.trackedClass(value.ignoringCastsAndMetaNodes().type)
            val to = state.trackedClass(target.fields.lastOrNull()?.type ?: target.root.type)
            val changesPresentation = from != to && to?.let(typeResolver::isFamilyView) == true
            if (from != null && to != null && changesPresentation) {
                state.transferFamily(this, from, to, target)
            }
            state.acquire(this, target)
        }
        else -> {
            shareYieldedOwned(value, operands)
            state.releaseOverwritten(this, target)
        }
    }
    if (targetOwned == true && target != null) state.replace(target)
}

/** Completes the move of [value] into the return variable [result], and gives it up when the caller does not own it. */
private fun LinearizationContext.finishReturn(value: ExpEmbedding, source: OwnedPath?, result: VariableEmbedding) {
    val state = foldState ?: return
    val shared = state.sharesResult(result)
    val holdsNothing = shared && (value.ignoringCastsAndMetaNodes() is NullLit || value.isNewObject())
    finishMove(value, source, targetOwned = !holdsNothing, OwnedPath(result), result.toViperExp(this), denotedObjects(value))
    if (shared) state.release(this, OwnedPath(result))
}

/** Establishes the class laws of each object that the function owns and the value of [exp] may be. */
private fun LinearizationContext.establishLaws(exp: ExpEmbedding) {
    val state = foldState ?: return
    exp.denotedPaths(state) { true }.distinct().toList().forEach { state.establishLaws(this, it) }
}

/** Establishes the laws of the object that holds that [array] denotes, before other code reads that array. */
private fun LinearizationContext.establishHolderLaws(array: InvocationOperand) {
    val state = foldState ?: return
    objectsOf(array).map { it.path }.filter { it.fields.isNotEmpty() }.distinct().forEach { path ->
        state.establishLaws(this, path.fields.dropLast(1).fold(OwnedPath(path.root)) { parent, step -> parent + step })
    }
}

/** The tracked path of the receiver [operand] of a write, as [ownedReceiverPath] finds it. */
private fun LinearizationContext.writtenReceiverPath(operand: InvocationOperand, receiverOwned: Boolean): OwnedPath? =
    ownedReceiverPath(operand.value, receiverOwned, written = objectsOf(operand))

/** The objects that [operand], evaluated just now, may be. */
private fun LinearizationContext.objectsOf(operand: InvocationOperand): List<DenotedObject> = objectsOf(operand.value, operand.denotes)

/**
 * The objects that [value], evaluated just now, may be. The uniqueness checker says which paths of the program it [denotes]. Only
 * the encoding knows its own variables: a [value] that reads one is the object there, and the new objects that [value] may be are
 * in temporaries. Where the checker gives no answer, [denotes] is `null` and the answer is that of [denotedObjects].
 */
private fun LinearizationContext.objectsOf(value: ExpEmbedding, denotes: List<OwnedPath>?): List<DenotedObject> {
    val state = foldState ?: return emptyList()
    if (denotes == null) return denotedObjects(value)
    if (value.type.injectionOrNull != null) return emptyList()
    val read = value.ownedPath()
    if (read != null && read.root !is FirVariableEmbedding) return objectsAt(listOf(read))
    return objectsAt(denotes) + value.newObjects(state).map { DenotedObject(it, state.point()) }
}

/** The objects at [paths] now, with those that a temporary at the root of one captures. */
private fun LinearizationContext.objectsAt(paths: List<OwnedPath>): List<DenotedObject> =
    foldState?.let { state -> paths.flatMap { state.capturedAt(it) + DenotedObject(it, state.point()) } }.orEmpty()

/** The objects that the value of [exp], evaluated just now, may be. */
private fun LinearizationContext.denotedObjects(exp: ExpEmbedding): List<DenotedObject> =
    foldState?.let { state -> exp.denotedObjects(state).toList() }.orEmpty()

/** Whether [this] is a constructor call that gives its caller the only path to the new object. */
private fun ExpEmbedding.isNewObject(): Boolean = newObjectClass() != null

/** The class of the object that [this] constructs, if it is a constructor call that gives its caller the only path to it. */
private fun ExpEmbedding.newObjectClass(): ClassTypeEmbedding? = when (val exp = ignoringCastsAndMetaNodes()) {
    is Invocation -> when (val target = exp.target) {
        is InvocationTarget.Method -> target.callable.constructedOpen?.takeUnless { isShared() || target.callable.sharesConstructed }
        InvocationTarget.FunctionValue, is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> null
    }
    is FunctionCall, is RepresentationObserverCall, is InlineCall, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression, is ObjectEquality -> null
    is WriteNode, is ForgetNode, is PlainNode -> null
}

/**
 * Assumes that the columns hold the properties of the object that [exp], if it [isNewObject], has just evaluated to as [value].
 * It becomes a shared object here, and no code has named it as one before, so nothing is known of its entries.
 */
private fun LinearizationContext.shareNewObject(exp: ExpEmbedding, value: Exp) {
    val constructed = exp.newObjectClass() ?: return
    val pos = source.asPosition
    val columns = typeResolver.sharedColumns
    val chain = generateSequence(constructed, typeResolver::superClass).toList()
    chain.forEachIndexed { depth, cls ->
        for (field in typeResolver.lookupClassBackingFields(cls.name).filter(columns::tracks)) {
            val stored = chain.take(depth + 1).foldRight<ClassTypeEmbedding, Exp>(Exp.FieldAccess(value, field.toViper(), pos)) { holder, read ->
                Exp.Unfolding(hierarchyPredicateAccess(value, holder, source), read, pos)
            }
            addStatement { Stmt.Inhale(Exp.EqCmp(columns.stored(value, field, pos), stored, pos), pos) }
        }
    }
}

/**
 * Records what the temporary [variable] captures of [operand], which [denotes] its objects. A vararg array captures only its own object, since it stores its
 * elements as shared objects.
 */
private fun LinearizationContext.capture(variable: VariableEmbedding, operand: ExpEmbedding, denotes: List<OwnedPath>?) {
    val state = foldState ?: return
    val vararg = operand.varargArray()
    state.captureVarargElements(variable, retainedVarargElements(operand))
    val objects = if (vararg != null) listOf(DenotedObject(OwnedPath(vararg.result), state.point())) else objectsOf(operand, denotes)
    if (objects.isNotEmpty()) state.capture(variable, objects)
}

private fun ExpEmbedding.varargArray(): VarargArray? =
    (ignoringCastsAndMetaNodes() as? Block)?.exps?.firstOrNull() as? VarargArray

/** The element objects a vararg operand keeps, even if its callee does not keep the array itself. */
private fun LinearizationContext.retainedVarargElements(operand: ExpEmbedding): List<DenotedObject> {
    val array = operand.varargArray()?.result ?: operand.ignoringCastsAndMetaNodes() as? VariableEmbedding ?: return emptyList()
    return foldState?.capturedVarargElements(array).orEmpty()
}

/**
 * Rejects a call or a store that may keep [objects] where one of them may have another owner by now. The kept
 * reference and that owner would name one object, so a write through either would leave facts about the other stale.
 */
private fun LinearizationContext.checkNoOtherOwner(objects: List<DenotedObject>) {
    val state = foldState ?: return
    objects.firstOrNull(state::mayHaveOtherOwner)?.let { rejectOperand(FoldOwnershipRule.MOVED_OPERAND, it) }
}

/**
 * Rejects a call that takes [objects] as owned ones where one of them may have another owner, or other code may keep one, since a
 * later operand ran.
 */
private fun LinearizationContext.checkStillOwned(objects: List<DenotedObject>) {
    val state = foldState ?: return
    objects.firstOrNull(state::mayBeShared)?.let { rejectOperand(FoldOwnershipRule.SHARED_OPERAND, it) }
    checkNoOtherOwner(objects)
}

private fun LinearizationContext.rejectOperand(rule: FoldOwnershipRule, operand: DenotedObject): Nothing =
    throw FoldStateException(source, FoldOwnershipCondition(rule, operand.path.toConversionPath()))

/**
 * Accounts for a write to one of [objects] as a shared object. Where the function has moved one to another path since it was read, it
 * still owns the object there, and the write may change what that path holds.
 */
private fun LinearizationContext.forgetIfMoved(objects: List<DenotedObject>) {
    val state = foldState ?: return
    if (objects.any { state.placesAfterMove(it) != null }) forgetOwned(objects)
}

/**
 * Accounts for code without a contract that may write to every one of [objects] that the function owns and lends to it: the
 * function keeps their predicates with fresh values under them, as after a call with no postcondition. Where one of [objects]
 * may have moved, this holds for every path that may hold it now.
 */
private fun LinearizationContext.forgetOwned(objects: List<DenotedObject>) {
    val state = foldState ?: return
    val paths = objects.flatMap { state.placesAfterMove(it) ?: listOf(it.path) }.outermost()
    val held = paths.filter { isInScope(it.root) && state.holds(it) }.distinct()
    for (path in held) {
        if (state.isConstructionRoot(path)) state.tidy(this, path) else state.close(this, path)
    }
    for (path in held) state.refresh(this, path)
    state.lend(held)
}

/** Gives up every one of [objects] that the function owns: other code may keep each of them from here on. */
private fun LinearizationContext.giveUp(objects: List<DenotedObject>) {
    val state = foldState ?: return
    for (path in objects.map { it.path }.outermost().distinct()) {
        if (isInScope(path.root) && state.holds(path)) state.release(this, path)
    }
}

/** These paths without those below another one of them. */
private fun List<OwnedPath>.outermost(): List<OwnedPath> = filter { path ->
    none { it.root.name == path.root.name && it.fields.size < path.fields.size && it.fields.indices.all { i -> it.fields[i].name == path.fields[i].name } }
}

/** Prepares the use of the value of [exp] as a shared object when the function may own it. [operands] are as for [forgetYieldedOwned]. */
private fun LinearizationContext.shareYieldedOwned(exp: ExpEmbedding, operands: List<ExpEmbedding> = listOf(exp)) {
    establishLaws(exp)
    forgetYieldedOwned(listOf(exp), operands)
}

/**
 * Makes unknown what the shared state says about each object that the function owns and the value of one of [exps] may
 * be, or from which a `@Pure` call may read that value. The caller stores the elements of the arrays in [stored] there next.
 * [operands] are the expressions evaluated so far together with [exps], and include them. Where one may assign a variable or
 * an owned property that [exps] read, no path denotes the value it had, and the whole shared state is forgotten. Where one
 * moves an object out of such a variable, the variable still denotes it.
 */
private fun LinearizationContext.forgetYieldedOwned(
    exps: List<ExpEmbedding>, operands: List<ExpEmbedding>, stored: List<OwnedPath> = emptyList(),
) {
    val state = foldState ?: return
    if (!holdsSharedState || forgetReassigned(exps, operands)) return
    val owned = exps.flatMap { exp -> exp.denotedPaths(state) { true }.filter { state.mayOwn(it) || state.isMoved(it.root) } }.distinct()
        .filterNot(state::sharesNothing)
    if (owned.isNotEmpty()) markSharedOwned()
    state.forgetShared(this, owned.filterNot { it in stored && state.holdsArray(it) })
}

/** Assumes that the object that the variable [exp] denotes now is new, if the function owns it. */
internal fun LinearizationContext.assumeOwnedNew(exp: ExpEmbedding) {
    val path = exp.ownedPath()?.takeIf { it.fields.isEmpty() } ?: return
    if (foldState?.holds(path) == true) assumeNew(path.root.toViperExp(this))
}

/** Whether the value of [exp] may be an object that the function owns or has owned, in a program that reads shared properties. */
internal fun LinearizationContext.mayYieldOwned(exp: ExpEmbedding): Boolean {
    val state = foldState ?: return false
    return holdsSharedState && exp.denotedPaths(state) { true }.any { state.mayOwn(it) || state.hasHeld(it.root) }
}

/**
 * Whether [call] keeps the shared state by the `changes` clause of its target and takes an object that the function owns, whose
 * `@Unique` properties the callee may assign.
 */
private fun LinearizationContext.mayReplaceProperty(call: Invocation): Boolean = when (val target = call.target) {
    is InvocationTarget.Method -> typeResolver.changes[target.callable.name] != null && call.operands.any { mayYieldOwned(it.value) }
    InvocationTarget.FunctionValue, is InvocationTarget.Unmodelled, is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> false
}

/** Whether [exp] itself may replace the value of a `@Unique` property of an object that the function owns and keep the shared state. */
private fun LinearizationContext.mayAssignOwnedProperty(exp: ExpEmbedding): Boolean = when (exp) {
    is Invocation -> exp.propertyWrite()?.field?.isUnique ?: mayReplaceProperty(exp)
    is ObjectEquality -> exp.executed.subtree().any { mayAssignOwnedProperty(it) }
    is FunctionCall, is RepresentationObserverCall, is InlineCall, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression -> false
    is Assign, is BindOwnedField -> false
    is ForgetNode, is PlainNode -> false
}

private fun Invocation.mayAssignProperty(): Boolean = when (target) {
    InvocationTarget.FunctionValue, is InvocationTarget.Method, is InvocationTarget.Unmodelled,
    is InvocationTarget.Write -> true
    is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite -> false
}

/** Whether evaluating one of [operands] may assign the root or a property of [path]. */
private fun mayReassign(path: OwnedPath, operands: List<ExpEmbedding>): Boolean = operands.any { operand ->
    operand.subtree().any {
        it.assignedVariable()?.name == path.root.name || path.fields.isNotEmpty() && it is Invocation && it.mayAssignProperty()
    }
}

/**
 * Forgets the shared state when one of [operands] may assign a part of a path that has held an object the function owns and
 * that the value of one of [exps] may come from. Returns whether it did.
 */
private fun LinearizationContext.forgetReassigned(exps: List<ExpEmbedding>, operands: List<ExpEmbedding>): Boolean {
    val state = foldState ?: return false
    val evaluated = operands.flatMap { it.subtree() }
    val assigned = evaluated.mapNotNull { it.assignedVariable()?.name }.toSet()
    val assignsProperty = evaluated.any { mayAssignOwnedProperty(it) }
    if (assigned.isEmpty() && !assignsProperty) return false
    val reassigned = exps.any { exp ->
        exp.denotedPaths(state) { true }.any {
            (it.root.name in assigned || assignsProperty && it.fields.isNotEmpty()) && state.hasHeld(it.root)
        }
    }
    if (reassigned) forgetForOwned()
    return reassigned
}

/** The temporaries of the encoding that hold the new objects which the value of this expression may be. No path of the program names them. */
private fun ExpEmbedding.newObjects(state: FoldState): Sequence<OwnedPath> = denotedPaths(state).filter { it.root !is FirVariableEmbedding }

/** The paths of the [denotedObjects] of this expression. */
private fun ExpEmbedding.denotedPaths(
    state: FoldState,
    passesThrough: (VariableEmbedding) -> Boolean = { !it.isBorrowed },
): Sequence<OwnedPath> = denotedObjects(state, passesThrough).map { it.path }

/**
 * The objects on tracked paths that the value of this expression may be, or that it may be below: the one at its own path, or those
 * inside a conditional, a block, a cast, a `@Pure` call or the operand that a temporary captures. [passesThrough] says
 * whether such a call may return what a parameter takes, which by default a `@Borrowed` one rules out.
 */
private fun ExpEmbedding.denotedObjects(
    state: FoldState,
    passesThrough: (VariableEmbedding) -> Boolean = { !it.isBorrowed },
): Sequence<DenotedObject> {
    if (type.injectionOrNull != null) return emptySequence()
    ownedPath()?.let { return state.capturedAt(it).asSequence() + DenotedObject(it, state.point()) }
    return when (val value = ignoringCastsAndMetaNodes()) {
        is LiteralEmbedding, is LambdaExp, is InlineCall, is InhaleDirect -> emptySequence()
        is Invocation -> when (value.target) {
            is InvocationTarget.Write, is InvocationTarget.BuilderWrite, is InvocationTarget.ArrayBulkWrite ->
                value.children().flatMap { it.denotedObjects(state, passesThrough) }
            InvocationTarget.FunctionValue, is InvocationTarget.Method, is InvocationTarget.Unmodelled -> emptySequence()
        }
        is Declare -> value.initializer?.takeIf { value.targetOwned != true }?.denotedObjects(state, passesThrough).orEmpty()
        is FieldAccess -> if (value.field.isUnique) value.receiver.denotedObjects(state, passesThrough) else emptySequence()
        is PrimitiveFieldAccess -> if (value.field.isUnique) value.inner.denotedObjects(state, passesThrough) else emptySequence()
        is FunctionCall -> if (value.function.callee is FirPropertySymbol) emptySequence()
            else value.args.zip(value.function.formalArgs).asSequence().filter { (_, formal) -> passesThrough(formal) }
                .flatMap { (arg, _) -> arg.denotedObjects(state, passesThrough) }
        is RepresentationObserverCall, is PureCallbackApplication, is LemmaCall, is OpaqueExpression, is ObjectEquality,
        is WriteNode, is ForgetNode, is PlainNode -> value.children().flatMap { it.denotedObjects(state, passesThrough) }
    }
}

/** The element storage of an array class that a vararg parameter passes, for [VarargArray]. */
private class VarargArrayModel(
    val predicate: (Exp) -> Exp.PredicateAccess,
    val contents: Field,
    val size: (Exp) -> Exp,
    val elementType: Type,
    val elementOf: (Exp, Position) -> Exp,
) {
    /** Gives the fresh [array] its unique predicate and the elements [elements]. */
    fun allocate(ctx: LinearizationContext, array: Exp, elements: Exp) {
        val pos = ctx.source.asPosition
        ctx.addStatement { Stmt.Inhale(predicate(array), pos) }
        ctx.addStatement { Stmt.Inhale(Exp.Unfolding(predicate(array), array.fieldAccess(contents, pos) eq elements, pos), pos) }
    }

    /**
     * Copies the array [value] that [source] evaluated to into a fresh array, and returns the copy's elements. The
     * copy has the size of [value], and its elements equal those of [value] when [sourceOwned] makes them readable. They
     * are unknown when one of [evaluatedSince], evaluated between [value] and the copy, may have moved or replaced an owned array.
     */
    fun copy(
        ctx: LinearizationContext, source: ExpEmbedding, value: Exp, sourceOwned: Boolean, evaluatedSince: List<ExpEmbedding>,
    ): Exp {
        val pos = ctx.source.asPosition
        val copy = ctx.freshAnonVar(source.type).toLocalVarUse(pos)
        ctx.addStatement { Stmt.New(copy, emptyList(), pos) }
        ctx.addStatement { Stmt.Inhale(predicate(copy), pos) }
        ctx.addStatement { Stmt.Inhale(size(copy) eq size(value), pos) }
        val state = ctx.foldState
        val path = ctx.ownedReceiverPath(source, sourceOwned)
            ?.takeIf { evaluatedSince.isEmpty() || state?.holds(it) == true && !mayReassign(it, evaluatedSince) }
        if (state != null && path != null) {
            state.openOwn(ctx, path)
            ctx.addStatement {
                Stmt.Inhale(Exp.Unfolding(predicate(copy), copy.fieldAccess(contents, pos) eq value.fieldAccess(contents, pos), pos), pos)
            }
        } else if (!sourceOwned && ctx.typeResolver.sharedColumns.tracksElements(ElementColumn(PrimitiveArrayEmbedding.of(source.type.pretype)))) {
            val elements = ctx.unownedContents(source, false, value, size(value), ElementColumn(PrimitiveArrayEmbedding.of(source.type.pretype)))
            ctx.addStatement {
                Stmt.Inhale(Exp.Unfolding(predicate(copy), copy.fieldAccess(contents, pos) eq elements, pos), pos)
            }
        }
        return Exp.Unfolding(predicate(copy), copy.fieldAccess(contents, pos), pos)
    }

    companion object {
        fun of(type: TypeEmbedding): VarargArrayModel? {
            PrimitiveArrayEmbedding.of(type.pretype)?.let { kind ->
                return VarargArrayModel(
                    { kind.uniquePredicateAccess(it) }, contentsField, { PrimitiveArrayEmbedding.arraySize(it) }, Type.Int,
                ) { ref, pos -> kind.element.type.injection.fromRef(ref, pos = pos) }
            }
            if (type.pretype != GenericArrayEmbedding.classType) return null
            return VarargArrayModel(
                { GenericArrayEmbedding.uniquePredicateAccess(it) }, GenericArrayEmbedding.contentsField,
                { GenericArrayEmbedding.arraySize(it) }, Type.Ref,
            ) { ref, _ -> ref }
        }
    }
}
