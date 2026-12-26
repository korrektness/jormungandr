/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.types

import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.conversion.sharedStateAccess
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.Is
import org.jetbrains.kotlin.formver.core.embeddings.expression.VariableEmbedding
import org.jetbrains.kotlin.formver.core.linearization.mapSubExps
import org.jetbrains.kotlin.formver.core.linearization.pureToViper
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.formver.core.names.asScope
import org.jetbrains.kotlin.formver.viper.ast.*

/** An observer evaluated through a particular ownership presentation. */
class ObserverBinding(
    val view: ClassTypeEmbedding,
    val signature: NonInlineFunctionSignature,
    private val resolver: TypeResolver,
    private val abstractDispatch: Boolean = false,
) {
    private val declaringType = signature.dispatchReceiver!!.type.pretype as ClassTypeEmbedding
    private val introducesFunction = abstractDispatch && (view != declaringType || !resolver.isInterface(view))
    val functionName = if (introducesFunction) ScopedName(view.name.asScope(), signature.name) else signature.name

    fun trigger(args: List<Exp>, position: Position = Position.NoPosition): Exp.FuncApp = Exp.FuncApp(functionName, args, Type.Ref, position)

    fun application(args: List<Exp>, position: Position = Position.NoPosition): Exp {
        if (abstractDispatch && !resolver.isInterface(view)) return trigger(args, position)
        if (resolver.isInterface(view)) {
            val access = SourceRole.ObserverAccess(position).asInfo
            return Exp.Unfolding(
                Exp.PredicateAccess(view.uniquePredicateName, listOf(args.first()), PermExp.WildcardPerm(), position, access),
                trigger(args, position), position, access,
            )
        }
        if (!signature.dispatchReceiver!!.isUnique) return trigger(args, position)
        return trigger(args, position).unfoldingToDeclaringType(args.first(), position)
    }

    /** This expression where the predicate of the class that declares the observer is held, of a [receiver] held as [view]. */
    private fun Exp.unfoldingToDeclaringType(receiver: Exp, position: Position = Position.NoPosition): Exp {
        val path = generateSequence(view, resolver::superClass).takeWhile { it != declaringType }.toList()
        return path.foldRight(this) { type, body ->
            Exp.Unfolding(Exp.PredicateAccess(type.uniquePredicateName, listOf(receiver), PermExp.WildcardPerm()), body, position)
        }
    }

    fun domain(through: ObserverBinding = this, includeDeclaredTypes: Boolean = true): List<Exp> {
        val receiver = through.signature.dispatchReceiver!!.toLocalVarUse()
        fun guard(exp: Exp): Exp = when (exp) {
            is Exp.PredicateAccess -> if (exp.formalArgs == listOf(receiver)) Exp.BoolLit(true) else {
                val available = Exp.PermissionCheck(exp)
                Exp.And(Exp.Old(available), available)
            }
            is Exp.Implies -> Exp.Implies(Exp.Old(exp.left), guard(exp.right))
            is Exp.And -> Exp.And(guard(exp.left), guard(exp.right))
            else -> Exp.Old(exp)
        }
        return (if (includeDeclaredTypes) signature.preconditions else preconditionsBeyondTypes()).pureToViper(toBuiltin = true, resolver,
            observerReceiver = through.view to receiver, observerFootprintOpen = false, variableNames = variableNamesOf(through)).map(::guard)
    }

    private fun variableNamesOf(other: ObserverBinding) =
        signature.formalArgs.zip(other.signature.formalArgs).associate { (formal, actual) -> formal.name to actual.name }

    private fun preconditionsBeyondTypes() = signature.preconditions.filter { pre ->
        pre !is Is || signature.formalArgs.none { formal ->
            (pre.inner as? VariableEmbedding)?.name == formal.name && pre.comparisonType.runtimeType == formal.type.runtimeType
        }
    }

    /**
     * What the observer requires in the current state, over the parameters of [other], apart from the declared types and
     * owning the receiver.
     */
    fun currentDomain(other: ObserverBinding): List<Exp> {
        val receiver = other.signature.dispatchReceiver!!.toLocalVarUse()
        return preconditionsBeyondTypes().pureToViper(toBuiltin = true, resolver, observerReceiver = view to receiver,
            observerFootprintOpen = false, variableNames = variableNamesOf(other)).mapNotNull { pre ->
            when {
                pre !is Exp.PredicateAccess -> pre.unfoldingWithWildcards().unfoldingToDeclaringType(receiver)
                pre.formalArgs == listOf(receiver) -> null
                else -> Exp.PermissionCheck(pre)
            }
        }
    }

    private fun Exp.unfoldingWithWildcards(): Exp {
        val mapped = mapSubExps { it.unfoldingWithWildcards() }
        return if (mapped is Exp.Unfolding) mapped.copy(predicateAccess = mapped.predicateAccess.copy(perm = PermExp.WildcardPerm())) else mapped
    }

    fun function(): UserFunction? {
        if (!introducesFunction) return null
        val receiver = signature.dispatchReceiver!!.toLocalVarUse()
        val observerReceiver = view to receiver
        val pres = signature.preconditions.pureToViper(toBuiltin = true, resolver, observerReceiver = observerReceiver).map {
            if (it is Exp.PredicateAccess && it.formalArgs == listOf(receiver))
                Exp.PredicateAccess(if (resolver.isInterface(view)) view.footprintPredicateName else view.uniquePredicateName,
                    listOf(receiver), it.perm)
            else it
        }
        val implementation = resolver.observerImplementation(view, signature.name)
        val exactBinding = implementation?.let {
            val args = signature.formalArgs.map { formal -> formal.toLocalVarUse() }
            // A class view hides subclass dispatch; its own runtime class has the registered implementation.
            Exp.Implies(
                Exp.EqCmp(RuntimeTypeDomain.typeOf(receiver), view.runtimeType),
                Exp.EqCmp(Exp.Result(Type.Ref), it.application(args)),
            )
        }
        return UserFunction(functionName, signature.formalArgs.map { it.toLocalVarDecl() }, Type.Ref, resolver.sharedStateAccess(signature) + pres,
            signature.postconditions.pureToViper(toBuiltin = true, resolver, observerReceiver = observerReceiver) + listOfNotNull(exactBinding), null)
    }
}
