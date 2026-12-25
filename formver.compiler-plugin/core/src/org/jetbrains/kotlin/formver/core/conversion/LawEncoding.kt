/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.core.embeddings.expression.subtree
import org.jetbrains.kotlin.formver.core.embeddings.properties.UniqueValGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.uniqueness.plugin.lawArrayUses
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.common.PurityCondition
import org.jetbrains.kotlin.formver.common.PurityRule

import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.descriptors.isInterface
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.embeddings.expression.PlaceholderVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.injection
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.linearization.PureFunBodyLinearizer
import org.jetbrains.kotlin.formver.core.linearization.toLinearizable
import org.jetbrains.kotlin.formver.core.names.DispatchReceiverName
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.core.names.PredicateName
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.formver.core.names.asScope
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulEquality
import org.jetbrains.kotlin.formver.viper.ast.*

/**
 * Registers one ownership-only proof obligation for this implementation's inherited laws, and those of its
 * `@LawfulEquality`.
 */
fun ProgramConverter.registerClassLaws(symbol: FirRegularClassSymbol) {
    val type = embedClass(symbol)
    lawEncoding.registerClass(type, symbol)
    symbol.lawfulEquality(session)?.let {
        val equals = embedAnyFunction(it.equals) as NonInlineFunctionSignature
        lawEncoding.registerEquality(EqualityLaws(type, equals, embedAnyFunction(it.hashCode) as NonInlineFunctionSignature))
    }
}

/** Converts laws in abstract ownership and concrete representation presentations. */
internal class LawEncoding(private val program: ProgramConversionContext) {
    private val interfaces = linkedMapOf<ClassTypeEmbedding, List<FirNamedFunctionSymbol>>()
    private val classes = linkedMapOf<ClassTypeEmbedding, Pair<FirRegularClassSymbol, List<FirNamedFunctionSymbol>>>()
    private data class Implementation(val type: ClassTypeEmbedding, val symbol: FirRegularClassSymbol, val source: KtSourceElement?)
    private val implementations = linkedMapOf<ClassTypeEmbedding, Implementation>()
    val methods = mutableListOf<Method>()

    private val ownerMarks = OwnerMarkEncoding(program)

    fun registerType(type: ClassTypeEmbedding, symbol: FirRegularClassSymbol) {
        ownerMarks.registerType(type, symbol)
        if (!symbol.classKind.isInterface) {
            val laws = symbol.ownClassLaws(program.session).filterNot {
                it.readsAccessorProperty(program.session) || it.readsSynchronizedProperty(program.session) ||
                    context(program.checkerContext) { it.readsSharedVar() || it.readsUnprotectedChildVar() }
            }
            if (laws.isNotEmpty()) {
                program.typeResolver.registerClassLaws(type)
                classes[type] = symbol to laws
                if (context(program.checkerContext) { symbol.sharedLaws() }.isNotEmpty()) program.typeResolver.registerSharedLaws(type)
            }
            return
        }
        val laws = context(program.checkerContext) { symbol.interfaceLaws(includeModels = true).filterNot { it.readsSharedVar() } }
        interfaces[type] = laws
    }

    fun registerClass(type: ClassTypeEmbedding, symbol: FirRegularClassSymbol, source: KtSourceElement? = symbol.source) {
        if (symbol.isAbstract && type.name == symbol.classId.embedName()) return
        implementations[type] = Implementation(type, symbol, source)
    }

    fun registerEquality(laws: EqualityLaws) {
        methods += laws.toMethods(program.typeResolver)
    }

    /** The statement of the law [symbol] of the interface [view], or `null` when it calls a function that depends on the shared state. */
    @OptIn(SymbolInternals::class)
    private fun convertLaw(
        symbol: FirNamedFunctionSymbol,
        view: ClassTypeEmbedding,
        source: KtSourceElement? = symbol.source,
    ): Exp? {
        val signature = with(program) { symbol.toFunctionSignature() }
        val receiver = PlaceholderVariableEmbedding(DispatchReceiverName, view.asTypeEmbedding(), isUnique = true)
        val resolver = InlineParameterResolver(
            mapOf(SubstitutedArgument.DispatchThis to receiver), symbol.name.asString(), signature.returnTarget,
        )
        val context = MethodConverter(
            program, signature.signature, resolver, program.scopeIndexProducer.getFresh(), OwnershipFrame.root(null, emptyList()),
        ).statementCtxt()
        val body = context.withSpecification { convertPureBody(symbol.fir) }
        if (!body.isPure()) program.reportPurityViolation(symbol.source, PurityCondition(PurityRule.LAW_BODY, symbol))
        if (body.subtree().any(program.typeResolver::readsSharedState)) return null
        val linearizer = PureFunBodyLinearizer(source, typeResolver = program.typeResolver, lawView = view)
        body.toLinearizable(symbol.source).toViperUnusedResult(linearizer)
        return signature.signature.returns.type.injection.fromRef(linearizer.constructExpression())
    }

    /**
     * Adds to the shared state each class law that reads one of its properties, the rules about owner marks and tokens, and the
     * other properties such a law or rule reads.
     */
    fun prepareSharedLaws() {
        val columns = program.typeResolver.sharedColumns
        val pending = classes.flatMap { (type, entry) ->
            val (owner, laws) = entry
            context(program.checkerContext) { owner.sharedLaws() }.filter { it in laws }.map { Triple(type, owner, it) }
        }.toMutableList()
        while (true) {
            ownerMarks.prepare()
            val tracked = columns.properties.map { it.unwrapFakeOverrides() }
            val next = pending.firstOrNull { (_, owner, law) ->
                law.lawVars().any { it in tracked } || heldColumns(owner, law).any { columns.tracksElements(it.second) }
            } ?: break
            pending -= next
            val (type, owner, law) = next
            owner.abstractCollectionSuperclass(program.session)?.let(program.trust::recordLibrarySuperclass)
            val fields = linkedSetOf<FieldEmbedding>()
            val elementReads = linkedSetOf<Pair<ElementColumn, TypeEmbedding>>()
            val subject = PlaceholderVariableEmbedding(SharedColumns.lawSubject.name, type.asTypeEmbedding(), isUnique = true)
            val value = ClassLawExpansion(program, owner, fields, elementReads)
                .body(law, mapOf(SubstitutedArgument.DispatchThis to subject))
            val signature = with(program) { law.toFunctionSignature() }
            val held = heldColumns(owner, law).map { (property, column) ->
                HeldRead(property, column, heldArrayOn(SharedColumns.lawSubject.use(), property), program.embedType(property.resolvedReturnType).runtimeType)
            }
            columns.addLaw(SharedLaw(SourceRole.Proof(KotlinCondition.ProofClause.CLASS_LAW, law), type, fields, signature.signature.returns.type.injection.fromRef(value), held, elementReads))
        }
    }

    /** The properties whose held arrays [law] of [owner] reads, with the columns of their elements. */
    private fun heldColumns(owner: FirRegularClassSymbol, law: FirNamedFunctionSymbol): List<Pair<FirPropertySymbol, ElementColumn>> =
        lawArrayUses(listOf(law), owner, program.session).held.map {
            it to ElementColumn(PrimitiveArrayEmbedding.of(program.embedType(it.resolvedReturnType).pretype), held = true)
        }

    private fun heldArrayOn(receiver: Exp, property: FirPropertySymbol): Exp =
        when (val getter = program.embedProperty(property).getter) {
            is UniqueValGetter -> getter.step.valueOf(receiver, Position.NoPosition)
            is BackingFieldGetter -> program.typeResolver.sharedColumns.valueOf(receiver, getter.field, Position.NoPosition)
            else -> throw SnaktInternalException(property.source, "A held array property without a stored value")
        }

    fun prepare(bodies: ProgramBodyProcessor) {
        bodies.findStateReaders()
        val preparedClasses = mutableSetOf<ClassTypeEmbedding>()
        while (true) {
            val entry = classes.entries.firstOrNull { it.key !in preparedClasses } ?: break
            preparedClasses += entry.key
            val (owner, laws) = entry.value
            val expansion = ClassLawExpansion(program, owner)
            val receiver = PlaceholderVariableEmbedding(DispatchReceiverName, entry.key.asTypeEmbedding(), isUnique = true)
            program.typeResolver.setClassLaws(entry.key, laws.map { law ->
                val expression = expansion.body(law, mapOf(SubstitutedArgument.DispatchThis to receiver))
                val signature = with(program) { law.toFunctionSignature() }
                law to signature.signature.returns.type.injection.fromRef(expression)
            })
        }
        val prepared = mutableSetOf<ClassTypeEmbedding>()
        while (true) {
            val entry = interfaces.entries.firstOrNull { it.key !in prepared } ?: break
            prepared += entry.key
            program.typeResolver.setInterfaceLaws(entry.key, entry.value.mapNotNull { convertLaw(it, entry.key) })
        }
        for ((view, symbol, source) in implementations.values.toList()) {
            val stated = context(program.checkerContext) { symbol.interfaceLaws() }.mapNotNull { law -> convertLaw(law, view, source)?.let { law to it } }
            if (stated.isEmpty()) continue
            val (laws, assertions) = stated.unzip()
            val position = source.asPosition
            val receiver = Exp.LocalVar(DispatchReceiverName, Type.Ref)
            methods.add(LawsMethod(
                ScopedName(view.name.asScope(), PredicateName("laws")), position,
                Exp.PredicateAccess(view.uniquePredicateName, listOf(receiver), PermExp.FullPerm()), assertions, laws,
            ))
        }
    }
}

private class LawsMethod(
    name: ScopedName,
    private val position: Position,
    private val owned: Exp.PredicateAccess,
    assertions: List<Exp>,
    laws: List<FirNamedFunctionSymbol>,
) : Method(name, position) {
    override val formalArgs = listOf(Declaration.LocalVarDecl(DispatchReceiverName, Type.Ref))
    override val formalReturns = emptyList<Declaration.LocalVarDecl>()
    override val pres = listOf(owned)
    // Expose the representation's pure facts while keeping ownership folded for observer calls.
    override val body = Stmt.Seqn(listOf(Stmt.Unfold(owned, position), Stmt.Fold(owned, position)) +
        assertions.zip(laws).map { (condition, law) ->
            Stmt.Assert(condition, position, SourceRole.Proof(KotlinCondition.ProofClause.LAW, law).asInfo)
        })
}
