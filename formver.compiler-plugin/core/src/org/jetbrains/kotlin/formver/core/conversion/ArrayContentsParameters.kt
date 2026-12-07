/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.domains.domainVar
import org.jetbrains.kotlin.formver.core.embeddings.expression.IntegerKind
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.contentsField
import org.jetbrains.kotlin.formver.core.linearization.mapExps
import org.jetbrains.kotlin.formver.core.linearization.mapSubExps
import org.jetbrains.kotlin.formver.core.linearization.subExps
import org.jetbrains.kotlin.formver.core.names.ArrayContentsName
import org.jetbrains.kotlin.formver.viper.NameResolver
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.*
import org.jetbrains.kotlin.formver.viper.ast.Function

/**
 * [this] program where each function that takes the unique predicate of a non-nullable array parameter takes the
 * array's contents instead, as a `Seq` parameter following the array.
 *
 * The function requires the length, and for a primitive array the element range, that the predicate states of the
 * contents; its specification and body read elements from the parameter. Every application passes the contents, read
 * under the predicate where the application is evaluated.
 *
 * A parameter keeps the predicate when its function passes the array on to a parameter that takes a predicate of it.
 */
internal fun Program.withArrayContentsParameters(): Program {
    val arrays = ArrayContentsParameters.of(functions)
    return if (arrays.isEmpty) this else arrays.rewrite(this)
}

/** An array class with the unique [predicate]; [element] is the kind of a primitive array's elements. */
private data class ArrayModel(val predicate: SymbolicName, val contents: Field, val element: IntegerKind?, val size: (Exp) -> Exp)

private val arrayModels: Map<SymbolicName, ArrayModel> = (
        PrimitiveArrayEmbedding.all.map { kind ->
            ArrayModel(kind.classType.uniquePredicateName, contentsField, kind.element) { PrimitiveArrayEmbedding.arraySize(it) }
        } + ArrayModel(GenericArrayEmbedding.classType.uniquePredicateName, GenericArrayEmbedding.contentsField, null) {
            GenericArrayEmbedding.arraySize(it)
        }
        ).associateBy { it.predicate }

private fun Exp.unwrapped(): Exp = if (this is Exp.WithInfo) inner.unwrapped() else this

private fun Exp.localName(): SymbolicName? = (unwrapped() as? Exp.LocalVar)?.name

private fun Exp.anySubExp(predicate: (Exp) -> Boolean): Boolean =
    predicate(this) || subExps().any { it.anySubExp(predicate) }

/** The parameters of each function that are replaced, by position. */
private class ArrayContentsParameters(private val replaced: Map<SymbolicName, Map<Int, ArrayModel>>) {
    val isEmpty: Boolean get() = replaced.values.all { it.isEmpty() }

    fun rewrite(program: Program): Program = program.copy(
        functions = program.functions.map(::rewrite),
        methods = program.methods.map(::rewrite),
        predicates = program.predicates.map {
            Predicate(it.name, it.formalArgs, it.body?.passingContents(), it.includeInDumpPolicy, it.pos, it.info)
        },
    )

    private fun Exp.passingContents(inTrigger: Boolean = false): Exp = when (this) {
        is Exp.FuncApp -> {
            val models = replaced[functionName].orEmpty()
            copy(args = args.map { it.passingContents(inTrigger) }.flatMapIndexed { index, array ->
                val model = models[index] ?: return@flatMapIndexed listOf(array)
                listOf(array, contentsOf(array, model, pos, inTrigger))
            })
        }
        is Exp.Forall -> copy(triggers = triggers.passingContents(), exp = exp.passingContents())
        is Exp.Exists -> copy(triggers = triggers.passingContents(), exp = exp.passingContents())
        else -> mapSubExps { it.passingContents(inTrigger) }
    }

    private fun List<Exp.Trigger>.passingContents(): List<Exp.Trigger> = map { trigger ->
        Exp.Trigger(trigger.exps.map { it.passingContents(inTrigger = true) }, trigger.pos, trigger.info)
    }

    /** The contents of [array], read under its predicate; in a trigger, which cannot hold an `unfolding`, the field alone. */
    private fun contentsOf(array: Exp, model: ArrayModel, pos: Position, inTrigger: Boolean): Exp {
        val read = array.fieldAccess(model.contents, pos)
        if (inTrigger) return read
        return Exp.Unfolding(Exp.PredicateAccess(model.predicate, listOf(array), PermExp.FullPerm(), pos), read, pos)
    }

    private fun rewrite(function: Function): Function {
        val models = replaced[function.name].orEmpty()
        val contents = models.entries.associate { (index, model) ->
            val array = function.formalArgs[index].name
            array to Exp.LocalVar(ArrayContentsName(array), model.contents.type)
        }
        fun Exp.rewritten() = passingContents().readingContents(contents)
        val formalArgs = function.formalArgs.flatMap { formal ->
            listOfNotNull(formal, contents[formal.name]?.let { Declaration.LocalVarDecl(it.name, it.type) })
        }
        val pres = function.pres.flatMap { pre ->
            val access = pre.unwrapped() as? Exp.PredicateAccess
            val array = access?.formalArgs?.singleOrNull()
            val values = array?.localName()?.let(contents::get)
            val model = access?.let { arrayModels[it.predicateName] }
            if (values == null || model == null) listOf(pre.rewritten()) else contentsPreconditions(array, values, model)
        }
        return RewrittenFunction(function, formalArgs, pres, function.posts.map { it.rewritten() }, function.body?.rewritten())
    }

    private fun contentsPreconditions(array: Exp, contents: Exp, model: ArrayModel): List<Exp> {
        val length = Exp.EqCmp(Exp.SeqLength(contents), model.size(array))
        val element = model.element ?: return listOf(length)
        val range = Exp.forall(domainVar("index", Type.Int)) { index ->
            assumption { index ge Exp.IntLit(0) }
            assumption { index lt Exp.SeqLength(contents) }
            element.range(simpleTrigger { Exp.SeqIndex(contents, index) })
        }
        return listOf(length, range)
    }

    /** [this] where each read of the elements of an array in [contents] reads its value there. */
    private fun Exp.readingContents(contents: Map<SymbolicName, Exp.LocalVar>): Exp {
        if (contents.isEmpty()) return this
        fun Exp.read() = readingContents(contents)
        fun List<Exp.Trigger>.read() = map { trigger -> Exp.Trigger(trigger.exps.map { it.read() }, trigger.pos, trigger.info) }
        return when (this) {
            is Exp.Unfolding ->
                if (predicateAccess.predicateName in arrayModels && predicateAccess.formalArgs.single().localName() in contents) body.read()
                else mapSubExps { it.read() }
            is Exp.FieldAccess -> contents[rcv.localName()] ?: mapSubExps { it.read() }
            is Exp.LetBinding -> {
                val alias = contents[varExp.localName()]
                copy(varExp = varExp.read(), body = body.readingContents(if (alias == null) contents else contents + (variable.name to alias)))
            }
            is Exp.Forall -> copy(triggers = triggers.read(), exp = exp.read())
            is Exp.Exists -> copy(triggers = triggers.read(), exp = exp.read())
            else -> mapSubExps { it.read() }
        }
    }

    private fun rewrite(method: Method): Method = object : Method(method.name, method.pos, method.info) {
        override val includeInShortDump = method.includeInShortDump
        override val formalArgs = method.formalArgs
        override val formalReturns = method.formalReturns
        override val pres = method.pres.map { it.passingContents() }
        override val posts = method.posts.map { it.passingContents() }
        override val body = method.body?.mapExps { it.passingContents() }
    }

    companion object {
        fun of(functions: List<Function>): ArrayContentsParameters {
            /** Whether the preconditions of [this] take a predicate of the parameter at [index]. */
            fun Function.takesPredicate(index: Int): Boolean = pres.any { pre ->
                pre.anySubExp { it is Exp.PredicateAccess && it.formalArgs.singleOrNull()?.localName() == formalArgs[index].name }
            }

            val byName = functions.associateBy { it.name }
            var replaced = functions.associate { function ->
                val accesses = function.pres.mapNotNull { it.unwrapped() as? Exp.PredicateAccess }
                function.name to function.formalArgs.indices.mapNotNull { index ->
                    val access = accesses.firstOrNull { it.formalArgs.singleOrNull()?.localName() == function.formalArgs[index].name }
                    access?.let { arrayModels[it.predicateName] }?.let { index to it }
                }.toMap()
            }
            while (true) {
                val kept = replaced.mapValues { (name, models) ->
                    val function = byName.getValue(name)
                    val expressions = function.pres + function.posts + listOfNotNull(function.body)
                    models.filterKeys { index ->
                        val array = function.formalArgs[index].name
                        expressions.none { exp ->
                            exp.anySubExp { app ->
                                app is Exp.FuncApp && app.args.withIndex().any { (position, argument) ->
                                    argument.localName() == array && byName[app.functionName]?.takesPredicate(position) == true &&
                                            replaced[app.functionName]?.containsKey(position) != true
                                }
                            }
                        }
                    }
                }
                if (kept == replaced) return ArrayContentsParameters(replaced)
                replaced = kept
            }
        }
    }
}

/** [inner] with the given parameters, specification and body. */
private class RewrittenFunction(
    private val inner: Function,
    override val formalArgs: List<Declaration.LocalVarDecl>,
    override val pres: List<Exp>,
    override val posts: List<Exp>,
    override val body: Exp?,
) : Function by inner {
    context(nameResolver: NameResolver)
    override fun toSilver(): viper.silver.ast.Function = super<Function>.toSilver()
}
