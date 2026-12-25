/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.embeddings.properties.UniqueValStep
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.conversion.ElementColumn
import org.jetbrains.kotlin.formver.core.conversion.FreshEntityProducer
import org.jetbrains.kotlin.formver.core.conversion.ReturnTarget
import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.embeddings.expression.AnonymousVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Declaration
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Stmt

class PureFunBodyLinearizerMisuseException(offendingFunction: String) : IllegalStateException(offendingFunction)

/**
 * Linearization context linearizing a pure ExpEmbedding into a chain of let-bindings
 *
 * Especially when linearizing the embedding of a pure function body this linearization process is used.
 * Compared to the [PureExpLinearizer], this linearizer is intended for use on imperative code to be translated
 * into a single expression in Viper, but not for use in specifications.
 */
data class PureFunBodyLinearizer(
    override val source: KtSourceElement?,
    val state: SharedLinearizationState = SharedLinearizationState(FreshEntityProducer(::AnonymousVariableEmbedding)),
    private val ssaConverter: SsaConverter = SsaConverter(source),
    override val typeResolver: TypeResolver,
    /** Observer bindings used to check a law in this ownership presentation. */
    val lawView: ClassTypeEmbedding? = null,
    /** Field permissions are supplied by the surrounding representation predicate. */
    val representationLaw: Boolean = false,
    /** Set for a law of shared objects, which reads fields from the shared state and adds them to this set. */
    val sharedLawFields: MutableSet<FieldEmbedding>? = null,
    /** Set with [sharedLawFields]: the held elements that such a law reads are added to this set. */
    val sharedLawElements: MutableSet<Pair<ElementColumn, TypeEmbedding>>? = null,
    private val parameterPictures: Map<SymbolicName, Exp> = emptyMap(),
    /** The locals that are never assigned after their declaration. */
    private val fixedLocals: Set<SymbolicName> = emptySet(),
    /** Shared by the copies made for nested positions. */
    private val localPictures: MutableMap<SymbolicName, Exp> = mutableMapOf(),
) : LinearizationContext {

    override val pictures: Map<SymbolicName, Exp>
        get() = if (localPictures.isEmpty()) parameterPictures else parameterPictures + localPictures

    override fun recordPicture(variable: VariableEmbedding, initializer: ExpEmbedding) {
        if (variable.name in fixedLocals) treeOf(initializer)?.let { localPictures[variable.name] = it }
    }

    override val logicOperatorPolicy: LogicOperatorPolicy
        get() = LogicOperatorPolicy.CONVERT_TO_EXPRESSION

    /** A law is a specification; any other body is a `@Pure` function that runs. */
    override val equalityEvaluation: EqualityEvaluation
        get() = if (lawView != null || representationLaw) EqualityEvaluation.SPECIFIED else EqualityEvaluation.PURE_FUNCTION

    override fun <R> withPosition(newSource: KtSourceElement, action: LinearizationContext.() -> R): R =
        copy(source = if (lawView == null) newSource else source).action()

    override fun freshAnonVar(type: TypeEmbedding): AnonymousVariableEmbedding = state.freshAnonVar(type)

    override fun asBlock(action: LinearizationContext.() -> Unit): Stmt.Seqn {
        throw PureFunBodyLinearizerMisuseException("withNewScopeToBlock")
    }

    override fun addStatement(buildStmt: LinearizationContext.() -> Stmt) {
        throw PureFunBodyLinearizerMisuseException("addStatement")
    }

    override fun addDeclaration(decl: Declaration) {}

    override fun store(lhs: VariableEmbedding, rhs: Linearizable) =
        ssaConverter.addAssignment(lhs.name, rhs.toViper(this))

    override fun addReturn(returnExp: Linearizable, target: ReturnTarget) {
        ssaConverter.addReturn(returnExp.toViper(this))
    }

    override fun addBranch(
        condition: Linearizable,
        thenBranch: Linearizable,
        elseBranch: Linearizable,
        result: VariableEmbedding?
    ) {
        val conditionExp = condition.toViperBuiltinType(this)
        var resultThen: Exp? = null
        var resultElse: Exp? = null

        ssaConverter.branch(
            conditionExp,
            {
                if (result != null) {
                    resultThen = thenBranch.toViper(this)
                } else {
                    thenBranch.toViperUnusedResult(this)
                }
            },
            {
                if (result != null) {
                    resultElse = elseBranch.toViper(this)
                } else {
                    elseBranch.toViperUnusedResult(this)
                }
            })

        if (result != null) {
            if (resultThen == null || resultElse == null) throw SnaktInternalException(
                source,
                "Tried to translate an if-embedding missing a branch"
            )
            ssaConverter.addAssignment(result.name, Exp.TernaryExp(conditionExp, resultThen, resultElse))
        }
    }

    override fun addGuarded(condition: Exp, value: LinearizationContext.() -> Exp): Exp {
        var result: Exp? = null
        ssaConverter.branch(condition, { result = value() }, {})
        return result ?: throw SnaktInternalException(source, "A guarded expression produced no value")
    }

    override fun addSharedLawElementRead(array: Exp, elements: ElementColumn, index: Exp, type: TypeEmbedding): Exp? {
        val reads = sharedLawElements ?: return null
        reads += elements to type
        val columns = typeResolver.sharedColumns
        val pos = source.asPosition
        return columns.typedElement(Exp.SeqIndex(columns.elementsOf(array, elements, pos), index, pos), type, pos)
    }

    override fun addFieldAccessStoringIn(
        receiver: Linearizable,
        receiverType: TypeEmbedding,
        field: FieldEmbedding,
        result: VariableEmbedding,
        receiverPath: OwnedPath?,
    ) {
        val viperReceiver = localReceiver(receiver, receiverType)
        val accessInvariants = if (representationLaw) emptyList() else hierarchyPredicateAccesses(viperReceiver, receiverPath?.presentationType ?: receiverType, field).toList()
        val primitiveAccess: Exp = if (sharedLawFields == null) Exp.FieldAccess(viperReceiver, field.toViper(), source.asPosition)
            else typeResolver.sharedColumns.valueOf(viperReceiver, field, source.asPosition).also { sharedLawFields += field }
        ssaConverter.addAssignment(result.name, primitiveAccess, accessInvariants)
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

    /**
     * The getter's value is bound to a fresh variable, so that reads below it have a variable receiver. When the
     * receiver is owned, the binding carries the unfoldings down to the class declaring the getter, which reads
     * below it need to reach the value's own predicate.
     */
    override fun addUniqueValAccess(receiver: Linearizable, receiverType: TypeEmbedding, step: UniqueValStep, owned: Boolean, receiverPath: OwnedPath?): Exp {
        val viperReceiver = localReceiver(receiver, receiverType)
        val accessInvariants =
            if (owned && sharedLawFields == null) hierarchyPredicateAccesses(viperReceiver, receiverPath?.presentationType ?: receiverType, step).toList()
            else emptyList()
        val result = freshAnonVar(step.type)
        ssaConverter.addAssignment(result.name, step.valueOf(viperReceiver, source.asPosition), accessInvariants)
        return result.toViperExp(this)
    }

    /** The value is read under the access invariants of the owner's arguments, then the owner's predicate. */
    override fun addOwnedRead(predicate: Exp.PredicateAccess, value: Exp, type: TypeEmbedding, ownerPath: OwnedPath?, valueIsReference: Boolean): Exp {
        val owners = predicate.formalArgs.map {
            it as? Exp.LocalVar ?: throw SnaktInternalException(source, "Invalid owner encountered in pure function")
        }
        val accessInvariants = (owners.flatMap { ssaConverter.accessInvariantsOf(it) } + predicate).distinct()
        val result = freshAnonVar(type)
        ssaConverter.addAssignment(result.name, if (valueIsReference) value else type.injection.toRef(value, pos = source.asPosition), accessInvariants)
        return result.toViperExp(this)
    }

    private fun localReceiver(receiver: Linearizable, type: TypeEmbedding): Exp.LocalVar {
        val value = receiver.toViper(this)
        if (value is Exp.LocalVar) return value
        val result = freshAnonVar(type)
        ssaConverter.addAssignment(result.name, value)
        return result.toLocalVarUse().copy(name = resolveVariableName(result.name))
    }

    override fun addModifier(mod: StmtModifier) {
        throw PureFunBodyLinearizerMisuseException("addModifier")
    }

    override fun resolveVariableName(name: SymbolicName): SymbolicName =
        ssaConverter.resolveVariableName(name)

    override fun addPredicateParameter(parameter: PredicateParameter) = ssaConverter.addPredicateParameter(parameter)

    fun constructExpression(): Exp = ssaConverter.constructExpression()
}
