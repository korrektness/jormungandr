/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.ChangedObject
import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.embeddings.expression.LoopVariant
import org.jetbrains.kotlin.formver.core.asPosition

import org.jetbrains.kotlin.formver.core.embeddings.properties.UniqueValStep
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.conversion.ReturnTarget
import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.embeddings.expression.AnonymousVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PretypeBuilder
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeBuilder
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Info
import org.jetbrains.kotlin.formver.viper.ast.Label
import org.jetbrains.kotlin.formver.viper.ast.Stmt
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.Var

/**
 * How a Kotlin `==` whose `equals` is not identity or value equality is linearized: as the call that executed code
 * makes, as the relation a specification states, or, in the body of a `@Pure` function, as a call of a `@Pure`
 * `equals` only.
 */
enum class EqualityEvaluation {
    EXECUTED, SPECIFIED, PURE_FUNCTION;
}

/** How `&&` and `||` are linearized: as an `if`, or as Viper's short-circuiting operators. */
enum class LogicOperatorPolicy {
    CONVERT_TO_IF, CONVERT_TO_EXPRESSION;
}

/**
 * Context in which an `ExpEmbedding` can be flattened to an `Exp` and a sequence of `Stmt`s.
 *
 * We do not distinguish between expressions and statements on the Kotlin side, but we do on the Viper side.
 * As such, an `ExpEmbedding` can represent a nested structure that has to be flattened into sequences
 * of statements. We call this process linearization.
 */
interface LinearizationContext {
    // TODO: Move position tracking out of LinearizationContext and into LinearizationVisitor,
    //  passing Position explicitly to ctx methods that need it.
    val source: KtSourceElement?
    val logicOperatorPolicy: LogicOperatorPolicy
    val isTrigger: Boolean
        get() = false

    /** Whether the linearized code inhales the type invariants the conversion records for a value. */
    val inhalesInvariants: Boolean
        get() = true

    val typeResolver: TypeResolver

    val equalityEvaluation: EqualityEvaluation
        get() = EqualityEvaluation.SPECIFIED

    /** This context, for a specification that executed code checks or assumes, such as `verify`. */
    fun forSpecification(): LinearizationContext = this

    val jumpInterceptors: MutableList<JumpInterceptor>?
        get() = null

    /** The variants of the enclosing loops that have one, by the name of the loop head, which a jump back to it checks. */
    val loopVariants: MutableMap<SymbolicName, LoopVariant>?
        get() = null

    /** The checks of the termination-checked method being linearized; `null` when it is not one. */
    val termination: MethodTermination?
        get() = null

    /** The return sites of the method being linearized, when it checks its postconditions per site. */
    val returnSites: ReturnSites?
        get() = null

    /** The unique predicates the linearized code holds; `null` where no permissions are tracked. */
    val foldState: FoldState?
        get() = null

    fun freshAnonVar(type: TypeEmbedding): AnonymousVariableEmbedding

    /** A fresh variable of Viper type [type], left undeclared for the caller to bind or quantify. */
    fun freshViperVar(type: Type): Var = Var(freshAnonVar(buildType { unit() }).name, type)

    fun asBlock(action: LinearizationContext.() -> Unit): Stmt.Seqn

    /** The statements of [action], which the caller appends to [block]. The variables that [block] declares are in scope in them. */
    fun asContinuation(block: Stmt.Seqn, action: LinearizationContext.() -> Unit): Stmt.Seqn = asBlock(action)

    fun <R> withPosition(newSource: KtSourceElement, action: LinearizationContext.() -> R): R

    fun addStatement(buildStmt: LinearizationContext.() -> Stmt)

    /** Preserve well-definedness obligations even when an expression's value is discarded. */
    fun evaluateUnused(value: Exp) {
        addStatement { Stmt.Assert(Exp.EqCmp(value, value), source.asPosition) }
    }

    /** Checks [condition] here, with a failure described by [info]. */
    fun checkCondition(condition: Exp, info: Info) = addStatement { Stmt.Assert(condition, source.asPosition, info) }
    fun addDeclaration(decl: Declaration)
    fun store(lhs: VariableEmbedding, rhs: Linearizable)
    fun addReturn(returnExp: Linearizable, target: ReturnTarget)
    fun addBranch(
        condition: Linearizable,
        thenBranch: Linearizable,
        elseBranch: Linearizable,
        result: VariableEmbedding?
    )

    /**
     * The value of a block that evaluates [statements] and then [last], which has [type]. With a [builtinType], the
     * value is in the builtin form of that type.
     */
    fun addBlock(statements: List<Linearizable>, last: Linearizable, type: TypeEmbedding, builtinType: TypeEmbedding?): Exp {
        val result = freshAnonVar(type)
        statements.forEach { it.toViperUnusedResult(this) }
        last.toViperStoringIn(result, this)
        val value = result.toViperExp(this)
        return if (builtinType != null) defaultToViperBuiltinType({ value }, builtinType, null, this) else value
    }

    /** The value of `if ([condition]) [thenBranch] else [elseBranch]`, which has [type]. */
    fun addConditional(
        condition: Linearizable,
        thenBranch: Linearizable,
        elseBranch: Linearizable,
        type: TypeEmbedding,
    ): Exp {
        val result = freshAnonVar(type)
        addBranch(condition, thenBranch, elseBranch, result)
        return result.toViperExp(this)
    }

    /**
     * The expression [value] linearizes, evaluated only where [condition] holds: locals it introduces are bound under
     * [condition]. Contexts with [LogicOperatorPolicy.CONVERT_TO_EXPRESSION] implement it.
     */
    fun addGuarded(condition: Exp, value: LinearizationContext.() -> Exp): Exp =
        throw SnaktInternalException(source, "This context linearizes no guarded expressions.")

    /**
     * [receiverPath] is the receiver's path when it is owned: the access then unfolds the receiver's predicates
     * instead of havocking the result.
     */
    fun addFieldAccess(
        receiver: Linearizable,
        receiverType: TypeEmbedding,
        field: FieldEmbedding,
        receiverPath: OwnedPath? = null,
    ): Exp

    fun addFieldAccessStoringIn(
        receiver: Linearizable,
        receiverType: TypeEmbedding,
        field: FieldEmbedding,
        result: VariableEmbedding,
        receiverPath: OwnedPath? = null,
    )

    /**
     * The value of [field] on [receiver], an object the function does not own, from the column of [field], stored in
     * [result] when it is given. `null`, evaluating nothing, in a context that cannot read shared state.
     */
    fun addSharedRead(receiver: Linearizable, field: FieldEmbedding, result: VariableEmbedding?): Exp? = null

    /**
     * The pictures that the linearized `@Pure` function takes, by the name of the parameter each belongs to, and those of
     * the objects that its locals stand for.
     */
    val pictures: Map<SymbolicName, Exp>
        get() = emptyMap()

    /** Has [pictures] give the picture of the object that the local [variable] is initialized with, [initializer], if it is a tree. */
    fun recordPicture(variable: VariableEmbedding, initializer: ExpEmbedding) {}

    /**
     * Element [index] of [array], which the function does not own, as a value of [type], from the column [elements].
     * `null` where the context or the program has no such column.
     */
    fun addSharedElementRead(array: Exp, elements: ElementColumn, index: Exp, type: TypeEmbedding): Exp? = null

    /**
     * Element [index] of the held [array] as a value of [type] in a class law of shared objects, which reads it from the
     * column [elements] although the law owns the object it is about. `null` in any other context.
     */
    fun addSharedLawElementRead(array: Exp, elements: ElementColumn, index: Exp, type: TypeEmbedding): Exp? = null

    /**
     * The least index of [value] in the elements, of static type [elementType], of [array] of [arrayClass], which the function
     * does not own, from the column for the elements of that class. `null` where the context or the program has no such column.
     */
    fun addSharedArraySearch(array: Exp, arrayClass: PrimitiveArrayEmbedding?, value: Exp, elementType: TypeEmbedding): Exp? = null

    /**
     * The value of the `@Unique` `val` [step] on [receiver]. The value needs no permission, but in a specification an
     * [owned] receiver's predicates are unfolded down to the class declaring [step], so that reads below it can unfold
     * the value's predicate.
     */
    fun addUniqueValAccess(receiver: Linearizable, receiverType: TypeEmbedding, step: UniqueValStep, owned: Boolean, receiverPath: OwnedPath?): Exp

    /**
     * [value], a read of the contents of a built-in owned object under its unique [predicate], as a `Ref` of [type],
     * whose injection [value] is in, unless [valueIsReference] supplies the stored reference directly.
     * In a body, [ownerPath] is the object's path when it is owned: the read then
     * unfolds the predicate, and otherwise havocks the value.
     */
    fun addOwnedRead(predicate: Exp.PredicateAccess, value: Exp, type: TypeEmbedding, ownerPath: OwnedPath?, valueIsReference: Boolean = false): Exp

    fun addModifier(mod: StmtModifier)

    /**
     * Records [parameter] of a function applied in the linearized code. A context that places `unfolding`s inside
     * expressions keeps them clear of the application; one that unfolds in statements needs nothing.
     */
    fun addPredicateParameter(parameter: PredicateParameter) {}

    /** Whether the code can name [variable] here, which it cannot after the block that declares it. */
    fun isInScope(variable: VariableEmbedding): Boolean = true

    fun addLabel(label: Label) {
        val forgotten = foldState?.arriveAt(this, label.name).orEmpty()
        addDeclaration(label.toDecl())
        addStatement { label.toStmt() }
        foldState?.forgetShared(this, forgotten.map { OwnedPath(it) })
    }

    /**
     * Makes the properties of every object the function does not own unknown. A context that linearizes a single state
     * has nothing to forget.
     */
    fun forgetSharedState() {}

    /** Runs [action], which emits a call, and gives the properties of the objects the function does not own the values they had before it. The version of the shared state becomes unknown. */
    fun keepingSharedState(action: () -> Unit) = action()

    /** Makes the version of the shared state unknown. The code calls it for each write that no statement of the program makes. */
    fun forgetSharedVersion() {}

    /**
     * Makes the shared state unknown where an object that the function owns may become a shared one. The values that it holds
     * as an owned object are not in the columns, and no other object changes.
     */
    fun forgetForOwned() {}

    /** Whether the function has a `changes` clause that its body must respect. */
    val checksChanges: Boolean
        get() = false

    /** Checks that the `changes` clause of the function, if it has one, allows a change of [subject]. */
    fun checkChange(subject: Exp) {}

    /** Reports an operation that may change any shared object, if the function has a `changes` clause. */
    fun checkUnknownChange() {}

    /** Assumes that [value] is an object that the function has created or owned, if the function has a `changes` clause. */
    fun assumeNew(value: Exp) {}

    /** Whether the code so far gave a shared path to an object that the function owned. */
    val sharedOwned: Boolean
        get() = false

    /** Records that [sharedOwned] holds from here on. */
    fun markSharedOwned() {}

    /**
     * Runs [action], in which [forgetSharedState] stands for the effect of a call that the `changes` clause of the function
     * allows. With [changed], the call changes no other object that exists.
     */
    fun withCallEffect(changed: List<ChangedObject>?, action: LinearizationContext.() -> Unit) = action()

    /** Saves the columns, and returns a function that assumes that the current ones differ only at the given objects. */
    fun saveColumns(): (changed: List<ChangedObject>) -> Unit = {}

    /** Saves the columns, and returns a function that assumes that the current ones are the same. */
    fun saveUnchangedColumns(): () -> Unit = {}

    /**
     * Saves the set of the objects that a shared path has reached, and returns that the set of a later state contains it.
     * `null` when the program has no class laws of shared objects.
     */
    fun savePublished(): Exp? = null

    /**
     * Checks the class laws of every shared object, if the code so far may have broken one. What follows may rely on the
     * laws of every object that a shared object leads to.
     */
    fun checkSharedLaws() {}

    /** Records that the code writes [field] of a shared object. */
    fun recordSharedWrite(field: FieldEmbedding) {}

    /** Records that the code writes the column [elements], which a class law reads. */
    fun recordSharedWrite(elements: ElementColumn) {}

    /** Records that the code shares a new object, about which laws that read the properties [names] have to hold. */
    fun recordSharedConstruction(names: Set<SymbolicName>) {}

    /**
     * Assumes that a shared path has reached [value], if a class law may be about a value of one of its [types]. Every value of a shared path has established its class
     * laws before other code could reach it.
     */
    fun publish(value: Exp, vararg types: TypeEmbedding) {}

    /** Whether [forgetSharedState] has an effect here. */
    val holdsSharedState: Boolean
        get() = false

    fun resolveVariableName(name: SymbolicName): SymbolicName
}

/** [value] in a fresh variable, which keeps it when the state or a variable that [value] reads changes. */
fun LinearizationContext.saved(value: Exp): Exp.LocalVar {
    val variable = freshViperVar(value.type)
    addDeclaration(variable.decl())
    addStatement { Stmt.assign(variable.use(), value, source.asPosition) }
    return variable.use()
}

fun LinearizationContext.freshAnonVar(init: TypeBuilder.() -> PretypeBuilder): AnonymousVariableEmbedding =
    freshAnonVar(buildType(init))
