/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.directOverriddenSymbolsSafe
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.isIntersectionOverride
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.externalSpecificationSymbol
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.toMethodCall
import org.jetbrains.kotlin.formver.core.embeddings.callables.toFuncApp
import org.jetbrains.kotlin.formver.core.embeddings.callables.argumentTypeGuards
import org.jetbrains.kotlin.formver.core.embeddings.expression.PlaceholderVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.NestedPredicates
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeInvariantEmbedding
import org.jetbrains.kotlin.formver.core.linearization.hierarchyPredicateAccess
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.core.names.CallStateLabelName
import org.jetbrains.kotlin.formver.core.names.DelegateName
import org.jetbrains.kotlin.formver.core.names.RefinementName
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.PermExp
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.UserMethod

/**
 * A check that [override] refines the contract of [overridden], a declaration it directly overrides. [spelling]
 * names [overridden] as the Kotlin source does, and [source] is the declaration of [override]. When [forwards] is set,
 * the implementation is generated for a `by` clause: it calls [override], a member of the delegate, on the delegate.
 */
internal data class Refinement(
    val override: NonInlineFunctionSignature,
    val overridden: CompleteFunctionSignature,
    val spelling: String,
    val source: KtSourceElement?,
    val forwards: Boolean = false,
) {
    val name get() = RefinementName(overridden.name)

    /**
     * The refinement method: it assumes the overridden precondition and that the receiver has the override's class,
     * calls the override, and asserts the overridden postcondition. A failure of the call's precondition or of an
     * assertion is reported on the override.
     *
     * When the overridden declaration owns `this`, its precondition holds the predicate of its own class, and the
     * override's needs the predicate of the override's class. The rest of the override's predicate belongs to no other
     * owner, so the method assumes it and folds the override's predicate before the call. When the call gives `this`
     * back, the method unfolds down to the overridden class's predicate again before the assertions. Observer-family
     * presentations use transfers, which carry the observer equalities across the call.
     *
     * The delegate of a forwarding implementation is an arbitrary object of its type that nobody owns, so nothing relates
     * what the call ensures about the delegate to `this`.
     */
    fun toMethod(typeResolver: TypeResolver): UserMethod {
        val position = source.asPosition
        fun role(clause: SourceRole.OverrideRefinement.Clause) = SourceRole.OverrideRefinement(spelling, clause, position).asInfo
        val delegate = if (forwards) PlaceholderVariableEmbedding(DelegateName, override.dispatchReceiver!!.type) else null
        val receiverType = (delegate ?: override.dispatchReceiver)?.provenInvariants().orEmpty()
        // Kotlin fixes the instantiated argument types of an override of a generic member.
        val argumentTypes = overridden.argumentTypeGuards(override)
        val formalArgs = overridden.formalArgs + listOfNotNull(delegate)
        val parameters = overridden.formalArgs.map { it.toLocalVarUse() }
        val passed = if (delegate == null) parameters else listOf(delegate.toLocalVarUse()) + parameters.drop(1)
        val returnVariable = if (overridden.isPure) ReturnTarget.createForDepth(0, overridden.returns.type).variable
            else overridden.returns
        val target = returnVariable.toLocalVarUse()
        val call = if (override.isPure) Stmt.LocalVarAssign(
            target, override.toFuncApp(passed, position, role(SourceRole.OverrideRefinement.Clause.PRECONDITION)), position,
        ) else override.toMethodCall(
            passed, target, position, role(SourceRole.OverrideRefinement.Clause.PRECONDITION),
        )
        val assertions = overridden.postconditions.pureToViper(toBuiltin = true, typeResolver,
            functionResult = target.takeIf { overridden.isPure }).map {
            Stmt.Assert(it, position, role(SourceRole.OverrideRefinement.Clause.POSTCONDITION))
        }
        val chain = ownedReceiverChain(typeResolver)
        val receiver = overridden.dispatchReceiver
        val familyView = chain.lastOrNull()?.takeIf(typeResolver::isFamilyView)
        val concreteView = chain.firstOrNull()
        val transfer = if (familyView != null && concreteView != familyView)
            typeResolver.familyTransfer(concreteView!!, familyView) else null
        val promotion = if (transfer != null) listOf(
            typeResolver.familyRestore(concreteView!!, familyView!!)
                .toMethodCall(listOf(receiver!!.toLocalVarUse()), emptyList(), position)
        ) else chain.zipWithNext().reversed().flatMap { (cls, held) ->
            val rest = with(typeResolver) {
                cls.uniquePredicateBody(receiver!!, object : NestedPredicates {
                    override fun ofSuperType(type: ClassTypeEmbedding, access: TypeInvariantEmbedding) =
                        access.takeUnless { type == held }
                })
            }
            val subject = receiver!!.toLocalVarUse()
            listOf(
                Stmt.Inhale(rest.pureToViper(toBuiltin = true, typeResolver), position),
                Stmt.Fold(hierarchyPredicateAccess(subject, cls, source), position),
            )
        }
        val givesBack = overridden.isPure || receiver?.isBorrowed == true
        val demotion = if (!givesBack) emptyList() else if (transfer != null) listOf(
            transfer.method.toMethodCall(listOf(receiver!!.toLocalVarUse()), emptyList(), position)
        ) else chain.dropLast(1).map { cls ->
            Stmt.Unfold(hierarchyPredicateAccess(receiver!!.toLocalVarUse(), cls, source), position)
        }
        val permitted = (overridden as? NonInlineFunctionSignature)?.throwsCondition
        val callChecked = if (permitted == null) listOf(call) else {
            val label = CallStateLabelName(0)
            val own = override.throwsCondition?.let {
                Exp.LabelledOld(Exp.FuncApp(it, passed, Type.Bool, position), label, position)
            }
            val base = Exp.Old(Exp.FuncApp(permitted, parameters, Type.Bool, position), position)
            listOf(Stmt.Label(label, emptyList(), position), call, Stmt.Assert(own?.let { Exp.Implies(it, base, position) } ?: base,
                position, role(SourceRole.OverrideRefinement.Clause.THROWS_ONLY_IF)))
        }
        return UserMethod(
            name,
            formalArgs.map { it.toLocalVarDecl() },
            returnVariable.toLocalVarDecl(),
            typeResolver.sharedColumns.entryState(formalArgs) + (argumentTypes + overridden.preconditions + receiverType).pureToViper(toBuiltin = true, typeResolver).map { pre ->
                // Family restoration consumes full ownership; the proof still ranges over every legal receiver state.
                if (overridden.isPure && pre is Exp.PredicateAccess &&
                    (pre.formalArgs.singleOrNull() as? Exp.LocalVar)?.name == receiver?.name)
                    pre.copy(perm = PermExp.FullPerm()) else pre
            },
            emptyList(),
            Stmt.Seqn(promotion + callChecked + demotion + assertions),
            position,
        )
    }

    /**
     * The classes from the override's class up the supertypes to the overridden declaration's class, when the
     * overridden declaration owns `this` and passes it on, and otherwise none.
     */
    private fun ownedReceiverChain(typeResolver: TypeResolver): List<ClassTypeEmbedding> {
        val owned = overridden.dispatchReceiver?.takeIf { it.isUnique && !forwards } ?: return emptyList()
        val top = owned.type.pretype as? ClassTypeEmbedding
            ?: throw SnaktInternalException(source, "An owned dispatch receiver does not have a class type.")
        val bottom = override.dispatchReceiver?.type?.pretype as? ClassTypeEmbedding
            ?: throw SnaktInternalException(source, "An override of a member that owns `this` has no class receiver.")
        fun pathFrom(cls: ClassTypeEmbedding): List<ClassTypeEmbedding>? =
            if (cls == top) listOf(cls)
            else typeResolver.lookupSuperTypes(cls.name).firstNotNullOfOrNull { pathFrom(it) }?.let { listOf(cls) + it }
        return pathFrom(bottom)
            ?: throw SnaktInternalException(source, "An override's class does not reach the overridden declaration's class.")
    }
}

/** The name of this function as the Kotlin source spells it in a diagnostic. */
internal val FirNamedFunctionSymbol.refinementSpelling: String
    get() = callableId.className?.let { "$it.$name" } ?: name.asString()

/**
 * The declarations that this function directly overrides, each as written: a member that a supertype inherits from
 * several of its own supertypes stands for the declarations it comes from.
 */
context(checkerContext: CheckerContext)
internal fun FirNamedFunctionSymbol.overriddenDeclarations(): List<FirNamedFunctionSymbol> =
    directOverriddenSymbolsSafe().filterIsInstance<FirNamedFunctionSymbol>()
        .flatMap { if (it.isIntersectionOverride) it.overriddenDeclarations() else listOf(it) }.distinct()

/**
 * Whether an implementation with the specification [implementation] must be proved to refine the contract that callers
 * of this declaration rely on: this declaration promises something, or the implementation requires something. A
 * declaration without a specification has no precondition.
 */
context(checkerContext: CheckerContext)
internal fun FirNamedFunctionSymbol.mustBeRefinedBy(implementation: FirSpecification?): Boolean =
    specificationOwner() != null || implementation?.precond?.statements.orEmpty().any { it.decreasesCall() == null }

/**
 * The declarations that [function], with the signature [signature], directly overrides and must be proved to refine
 * ([mustBeRefinedBy]). One that is exception-free by default is among them when [function] has a `throwsOnlyIf` condition.
 */
internal fun ProgramConversionContext.declarationsRefinedBy(
    function: FirNamedFunctionSymbol, signature: CompleteFunctionSignature,
): List<FirNamedFunctionSymbol> = context(checkerContext) {
    val specification = function.checkedSpecification(session, checkerContext)?.spec
    function.overriddenDeclarations().filter { it.mustBeRefinedBy(specification) || weakensExceptionFreedom(signature, it) }
}

/** The declaration whose signature and contract callers of this one use: its external model or itself. */
context(checkerContext: CheckerContext)
internal fun FirNamedFunctionSymbol.callerContract(): FirNamedFunctionSymbol {
    val model = externalSpecificationSymbol(checkerContext.session) as? FirNamedFunctionSymbol ?: return this
    return if (specificationOwner() == model) model else this
}

/** Whether this function can be overridden or overrides another. */
val FirFunctionSymbol<*>.isOpenOrOverride: Boolean
    get() = this is FirNamedFunctionSymbol && (isOverride || !isFinal)

/**
 * The function whose specification this function has: itself when it has one, and otherwise the declaration
 * it inherits one from, when exactly one declaration it overrides has a specification. A library declaration has the
 * specification of its external model, unless that model owns its receiver and so applies to no class of the program.
 */
context(checkerContext: CheckerContext)
@OptIn(SymbolInternals::class)
internal fun FirNamedFunctionSymbol.specificationOwner(): FirNamedFunctionSymbol? {
    val session = checkerContext.session
    if (specOfTargetName(session) != null) return null
    if (fir.userSpecification(session) != null) return this
    val model = externalSpecificationSymbol(session) as? FirNamedFunctionSymbol
    if (model != null && model != this && !model.ownsDispatchReceiver(session)) model.specificationOwner()?.let { return it }
    return directOverriddenSymbolsSafe()
        .filterIsInstance<FirNamedFunctionSymbol>()
        .mapNotNull { it.specificationOwner() }
        .distinct()
        .singleOrNull()
}
