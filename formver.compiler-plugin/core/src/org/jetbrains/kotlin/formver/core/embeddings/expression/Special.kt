/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.common.PurityCondition
import org.jetbrains.kotlin.formver.common.PurityRule
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineCallable
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PathStep
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.purity.PurityContext
import org.jetbrains.kotlin.formver.core.purity.LemmaArgumentVisitor
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol

/**
 * Especially when working with type information, there are a number of expressions that do not have a corresponding `ExpEmbedding`.
 * We will eventually want to solve this somehow, but there are still open design questions there, so for now this wrapper will
 * do the job.
 */
class ExpWrapper private constructor(private val expression: () -> Exp, override val type: TypeEmbedding) : ExpEmbedding {
    constructor(value: Exp, type: TypeEmbedding) : this({ value }, type)

    val value: Exp get() = expression()

    companion object {
        /** Resolve a specification expression after all type declarations have been registered. */
        fun deferred(type: TypeEmbedding, expression: () -> Exp) = ExpWrapper(expression, type)
    }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitExpWrapper(this)
}

/** The value that [expand] gives for the values of [args]; of [observer], when the call stands for one of that function. */
class RepresentationObserverCall(
    val args: List<ExpEmbedding>,
    override val type: TypeEmbedding,
    val observer: NonInlineCallable? = null,
    val expand: (List<Exp>) -> Exp,
) : ExpEmbedding {
    override fun children(): Sequence<ExpEmbedding> = args.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitRepresentationObserverCall(this)
}

/**
 * Assumes that control does not reach this point (`inhale false`).
 */
data object Unreachable : ExpEmbedding {
    override val type: TypeEmbedding = buildType { nothing() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitUnreachable(this)
}

/** The value of [read], whose evaluation may run code that writes any property of an object the function does not own. */
data class ForgettingRead(val read: ExpEmbedding) : ExpEmbedding {
    override val type: TypeEmbedding = read.type

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(read)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitForgettingRead(this)
}

/** The point where code that the program does not show may have written any property of an object the function does not own. */
data object ForgetSharedState : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitForgetSharedState(this)
}

/**
 * The effect of a library call that runs no code of the program and takes [values] as shared arguments. The objects that they may
 * be become shared, and the version of the shared state becomes unknown, since the call may change an object of the library.
 */
data class ShareValues(val values: List<ExpEmbedding>) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = values.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitShareValues(this)
}

/**
 * The point where code that the program does not show may have written any object that the function owns and that one of [values], which
 * have been evaluated, may be, or an object below it.
 */
data class ForgetOwned(val values: List<ExpEmbedding>) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = values.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitForgetOwned(this)
}

/** The point where a callee that may keep the objects that [values], which have been evaluated, may be takes them. */
data class GiveUpOperands(val values: List<ExpEmbedding>) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = values.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitGiveUpOperands(this)
}

/** The point where control may leave the function, so that the class laws of shared objects hold again. */
data object CheckSharedLaws : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitCheckSharedLaws(this)
}

/**
 * Stands in for a statement that could not be converted because it is unsupported.
 * The unsupported construct is reported, which stops the function before linearization.
 */
data object UnsupportedPlaceholder : ExpEmbedding {
    override val type: TypeEmbedding = buildType { nothing() }

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitUnsupportedPlaceholder(this)
}

/**
 * Executable recovery with explicitly modeled effects and an unconstrained result, except that with [indexedArray], an
 * `Array<T>` that is one of [effects], the result is -1 or an index of the array that effect evaluates to.
 */
class OpaqueExpression(
    val effects: List<ExpEmbedding>,
    override val type: TypeEmbedding,
    val rejection: UnsupportedFeatureException,
    val indexedArray: ExpEmbedding? = null,
    report: () -> Unit,
) : ExpEmbedding {
    private val reported: Unit by lazy(LazyThreadSafetyMode.NONE, report)

    fun reportRecovery() = reported

    override fun children(): Sequence<ExpEmbedding> = effects.asSequence()
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitOpaqueExpression(this)
}

/** Allocates field permissions and gives the receiver its runtime type, without assuming a representation invariant. */
data class AllocateObject(
    val result: VariableEmbedding,
    val constructed: ClassTypeEmbedding,
    val fields: List<FieldEmbedding>,
    val exact: Boolean,
) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitAllocateObject(this)
}

/** Establishes the declaring class's laws before exposing the receiver or completing construction. */
data class EstablishConstruction(
    val receiver: VariableEmbedding,
    val declaring: ClassTypeEmbedding,
    val result: ExpEmbedding = UnitLit,
) : ExpEmbedding {
    override val type: TypeEmbedding = result.type
    override fun ignoringCastsAndMetaNodes(): ExpEmbedding = result.ignoringCastsAndMetaNodes()
    override fun children(): Sequence<ExpEmbedding> = sequenceOf(result)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitEstablishConstruction(this)
}

/** Moves an evaluated unique initializer into immutable storage whose getter equality is established. */
data class BindOwnedField(
    val receiver: VariableEmbedding,
    val step: PathStep,
    val value: VariableEmbedding,
) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitBindOwnedField(this)
}

data class Assert(
    val exp: ExpEmbedding,
    val role: SourceRole.Proof = SourceRole.Proof(KotlinCondition.ProofClause.ASSERTION),
    val needsFoldedOwnership: Boolean = false,
) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(exp)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitAssert(this)

    override fun isValid(ctx: PurityContext): Boolean = exp.isPure(admitsInlinedCalls = true).also {
        if (!it) ctx.addPurityError(exp, PurityCondition(PurityRule.ASSERT_CONDITION))
    }
}

/**
 * Asserts, where an exception may leave the function [declaration], the `throwsOnlyIf` condition [function] of its
 * parameters [args] in the function's entry state. [exceptionFree] is set when the condition is the default `false`
 * of an exception-free function; a failure then names [source], what raises the exception. [forcedSource], when set,
 * replaces the source of every exit the check is placed at.
 */
data class ThrowsConditionCheck(
    val function: SymbolicName,
    val args: List<VariableEmbedding>,
    val declaration: FirBasedSymbol<*>?,
    val exceptionFree: Boolean = false,
    val source: KotlinCondition.ExceptionSource = KotlinCondition.ExceptionSource.THROW,
    val forcedSource: KotlinCondition.ExceptionSource? = null,
    val callee: FirCallableSymbol<*>? = null,
) : ExpEmbedding {
    /**
     * This check placed at an exit that [source] raises, in a call of [callee] when a call raises it. The check keeps
     * [callee] only when the exit stays attributed to a call.
     */
    fun at(source: KotlinCondition.ExceptionSource, callee: FirCallableSymbol<*>? = null): ThrowsConditionCheck {
        val attributed = forcedSource ?: source
        val call = attributed == KotlinCondition.ExceptionSource.UNSPECIFIED_CALL || attributed == KotlinCondition.ExceptionSource.THROWING_CALL
        return copy(source = attributed, callee = callee.takeIf { call })
    }

    /** This check with every exit it is placed at attributed to [source], unless an enclosing attribution holds. */
    fun forcing(source: KotlinCondition.ExceptionSource): ThrowsConditionCheck = copy(forcedSource = forcedSource ?: source)

    override val type: TypeEmbedding = buildType { unit() }
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitThrowsConditionCheck(this)
}

/**
 * The value of an exhaustive `when` on the path where no branch matches. [guaranteed] holds for every value of the
 * subject's type; together with the failed branch conditions it must make the path unreachable.
 */
data class UnmatchedWhen(val guaranteed: ExpEmbedding, override val type: TypeEmbedding) : ExpEmbedding {
    override fun children(): Sequence<ExpEmbedding> = sequenceOf(guaranteed)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitUnmatchedWhen(this)
}

data class Refute(val exp: ExpEmbedding) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(exp)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitRefute(this)

    override fun isValid(ctx: PurityContext): Boolean = exp.isPure(admitsInlinedCalls = true).also {
        if (!it) ctx.addPurityError(exp, PurityCondition(PurityRule.REFUTE_CONDITION))
    }
}

/** An effect at this point of executed code that conversion leaves out, since no fact in the model depends on it. */
data object UnmodeledEffect : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitUnmodeledEffect(this)
}

/**
 * [call], the converted call of the `@Lemma` function [lemma], which is the declaration the call is
 * embedded as. Compiled code does not run it, so its receivers and arguments are specifications: they have no effect,
 * and are proven to have a value.
 */
data class LemmaCall(val lemma: FirFunctionSymbol<*>, val call: ExpEmbedding) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(call)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitLemmaCall(this)

    override fun isValid(ctx: PurityContext): Boolean = call.accept(LemmaArgumentVisitor(lemma)).also {
        if (!it) ctx.addPurityError(call, PurityCondition(PurityRule.LEMMA_ARGUMENT))
    }
}

/**
 * Immediately performs an unconditional inhale of the statement.
 *
 * This can cause all kinds of issues with statement ordering, so it's more of a solution for porting legacy stuff than something
 * we should be adding more of going forward.
 */
data class InhaleDirect(val exp: ExpEmbedding) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(exp)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitInhaleDirect(this)
}


data class Unfold(val pred: PredicateAccessPermissions) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(pred)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitUnfold(this)
}

data class Fold(val pred: PredicateAccessPermissions) : ExpEmbedding {
    override val type: TypeEmbedding = buildType { unit() }

    override fun children(): Sequence<ExpEmbedding> = sequenceOf(pred)
    override fun <R> accept(v: ExpVisitor<R>): R = v.visitFold(this)
}
