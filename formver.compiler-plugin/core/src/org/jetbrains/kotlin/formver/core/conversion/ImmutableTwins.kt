/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.linearization.mapSubExps
import org.jetbrains.kotlin.formver.core.names.DomainName
import org.jetbrains.kotlin.formver.core.names.ImmutableTwinName
import org.jetbrains.kotlin.formver.core.names.QualifiedDomainFuncName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.BuiltinDomain
import org.jetbrains.kotlin.formver.viper.ast.Domain
import org.jetbrains.kotlin.formver.viper.ast.DomainAxiom
import org.jetbrains.kotlin.formver.viper.ast.DomainFunc
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Function
import org.jetbrains.kotlin.formver.viper.ast.PermExp
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.UserFunction

/**
 * The functions that read immutable collections. Each is the twin of a function that reads an owned collection through
 * its first argument: it has the same contract, and the laws of the collection's model, but takes no permission, since
 * what it reads never changes.
 *
 * A twin's value is that of an uninterpreted function of [domain], its content function. The contracts and laws are
 * stated over content functions, so that no twin's contract applies a twin.
 */
class ImmutableTwins(private val resolver: TypeResolver) {
    private val domainName = DomainName("Immutable")
    private val requested = linkedSetOf<SymbolicName>()
    private val contents = linkedMapOf<SymbolicName, DomainFunc>()

    /** The value that [function] gives for the immutable collection that is the first of [args]. */
    fun application(function: SymbolicName, args: List<Exp>, position: Position): Exp {
        requested += function
        return Exp.FuncApp(ImmutableTwinName(function), args, Type.Ref, position)
    }

    /** The twins that the program applies, given the [functions] that read owned collections. */
    fun functions(functions: List<Function>): List<UserFunction> {
        val builder = TwinBuilder(functions.filterIsInstance<UserFunction>().associateBy { it.name })
        return requested.map(builder::twin)
    }

    /** The content functions of the twins that [functions] has built, or `null` when it has built none. */
    fun domain(): Domain? = if (contents.isEmpty()) null else object : BuiltinDomain(domainName) {
        override val typeVars: List<Type.TypeVar> = emptyList()
        override val functions: List<DomainFunc> = contents.values.toList()
        override val axioms: List<DomainAxiom> = emptyList()
    }

    private inner class TwinBuilder(private val functions: Map<SymbolicName, UserFunction>) {
        fun twin(name: SymbolicName): UserFunction {
            val function = functions.getValue(name)
            val args = function.formalArgs.map { Exp.LocalVar(it.name, it.type) }
            val receiver = args.first()
            val view = checkNotNull(ownedView(function)) { "$name does not read an owned first argument" }
            return function.copy(
                name = ImmutableTwinName(name),
                pres = function.pres.filterNot { it.isOwnershipOf(receiver) }.map { it.overContents(receiver) },
                posts = listOf(Exp.EqCmp(Exp.Result(Type.Ref), content(function, args))) +
                    viewFacts(view, receiver) + function.posts.map { it.overContents(receiver) },
            )
        }

        /**
         * What holds of every immutable collection [receiver] of type [view]: the contracts of the observers without
         * arguments, starting with the types of their values, and the laws, which rely on those types.
         */
        private fun viewFacts(view: ClassTypeEmbedding, receiver: Exp.LocalVar): List<Exp> {
            val observers = resolver.observerFunctions(view).mapNotNull { functions[it] }
                .filter { it.formalArgs.size == 1 && !it.readsSharedState }
            val values = observers.associateWith { content(it, listOf(receiver)) }
            val inherited = values.flatMap { (observer, value) ->
                resolver.inheritedObservers(view, observer.name).mapNotNull { functions[it] }
                    .map { Exp.EqCmp(value, content(it, listOf(receiver))) }
            }
            val contracts = values.map { (observer, value) ->
                observer.posts.map { it.overContents(observer.receiver, result = value, actual = receiver) }
            }
            return contracts.mapNotNull { it.firstOrNull() } + contracts.flatMap { it.drop(1) } + inherited +
                resolver.interfaceLaws(view).map { it.overContents(receiver) }
        }

        private val UserFunction.receiver: Exp.LocalVar get() = formalArgs.first().let { Exp.LocalVar(it.name, it.type) }

        /** The type through which [function] owns its first argument, or `null` when it does not own it. */
        private fun ownedView(function: UserFunction): ClassTypeEmbedding? {
            val owned = function.pres.firstNotNullOfOrNull { it.ownershipOf(function.receiver) } ?: return null
            return resolver.classTypeEmbeddings().first {
                it.uniquePredicateName == owned.predicateName || it.footprintPredicateName == owned.predicateName
            }
        }

        private val UserFunction.readsSharedState: Boolean
            get() = resolver.sharedColumns.versionAccess(PermExp.WildcardPerm())?.let { it in pres } == true

        /** The value of [function] for [args], and for the version of the shared state when the value depends on it. */
        private fun content(function: UserFunction, args: List<Exp>): Exp {
            val columns = resolver.sharedColumns.takeIf { function.readsSharedState }
            return contents.getOrPut(function.name) {
                DomainFunc(QualifiedDomainFuncName(domainName, function.name), domainName,
                    function.formalArgs + listOfNotNull(columns?.versionDecl), emptyList(), Type.Ref, false)
            }.toFuncApp(args + listOfNotNull(columns?.version))
        }

        /**
         * [this], which reads the owned collection [receiver], as a statement about the contents of the immutable
         * collection [actual], with [result] for the function result.
         */
        private fun Exp.overContents(receiver: Exp.LocalVar, result: Exp? = null, actual: Exp = receiver): Exp {
            fun rewrite(exp: Exp): Exp = when {
                exp.isVariable(receiver) -> actual
                exp is Exp.Result -> result ?: exp
                exp is Exp.Unfolding && exp.predicateAccess.isOwnershipOf(receiver) -> rewrite(exp.body)
                exp is Exp.FuncApp -> {
                    val function = functions[exp.functionName]?.takeIf { exp.args.firstOrNull()?.isVariable(receiver) == true && ownedView(it) != null }
                    if (function == null) exp.mapSubExps(::rewrite) else content(function, exp.args.map(::rewrite))
                }
                exp is Exp.Forall -> exp.copy(triggers = exp.triggers.map { rewrite(it, ::rewrite) }, exp = rewrite(exp.exp))
                exp is Exp.Exists -> exp.copy(triggers = exp.triggers.map { rewrite(it, ::rewrite) }, exp = rewrite(exp.exp))
                else -> exp.mapSubExps(::rewrite)
            }
            return rewrite(this)
        }

        private fun rewrite(trigger: Exp.Trigger, rewrite: (Exp) -> Exp) = Exp.Trigger(trigger.exps.map(rewrite), trigger.pos, trigger.info)
    }

    private fun Exp.isVariable(variable: Exp.LocalVar): Boolean = this is Exp.LocalVar && name == variable.name

    private fun Exp.isOwnershipOf(receiver: Exp.LocalVar): Boolean = ownershipOf(receiver) != null

    private fun Exp.ownershipOf(receiver: Exp.LocalVar): Exp.PredicateAccess? = when (this) {
        is Exp.WithInfo -> inner.ownershipOf(receiver)
        is Exp.PredicateAccess -> takeIf { formalArgs.singleOrNull()?.isVariable(receiver) == true }
        else -> null
    }
}
