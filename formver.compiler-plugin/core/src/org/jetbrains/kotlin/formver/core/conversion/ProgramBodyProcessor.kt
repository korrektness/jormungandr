/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.PurityCondition
import org.jetbrains.kotlin.formver.common.PurityRule
import org.jetbrains.kotlin.formver.core.embeddings.callables.CompleteFunctionSignature
import org.jetbrains.kotlin.formver.core.domains.EnumEntryDomain
import org.jetbrains.kotlin.formver.core.domains.ReferenceDepthDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.names.InheritedMemberName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Type
import org.jetbrains.kotlin.formver.viper.ast.UserFunction
import org.jetbrains.kotlin.formver.viper.ast.UserMethod
import org.jetbrains.kotlin.formver.viper.ast.eq
import org.jetbrains.kotlin.formver.core.embeddings.callables.SpecialFunctions
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.throwsConditionFunction
import org.jetbrains.kotlin.formver.core.embeddings.callables.toViperFunction
import org.jetbrains.kotlin.formver.core.embeddings.callables.toViperMethod
import org.jetbrains.kotlin.formver.core.linearization.FoldStateException
import org.jetbrains.kotlin.formver.core.linearization.nullBaseCase
import org.jetbrains.kotlin.formver.core.isLemma
import org.jetbrains.kotlin.formver.core.purity.checkLemmaBody
import org.jetbrains.kotlin.formver.core.purity.checkValidity
import org.jetbrains.kotlin.formver.core.purity.isPure
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.linearization.MethodTermination
import org.jetbrains.kotlin.formver.core.linearization.TerminationCheckMethod
import org.jetbrains.kotlin.formver.core.names.TerminationCheckName
import org.jetbrains.kotlin.formver.viper.ast.Info
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.formver.viper.ast.Program

/** Validates converted bodies and produces callable definitions, including headers for absent bodies. */
internal class ProgramBodyProcessor(
    private val converter: ProgramConversionContext,
    private val uniqueness: UniquenessOutcomes,
    private val signatures: Map<SymbolicName, CompleteFunctionSignature>,
    private val refinements: List<Refinement>,
    private val terminationMeasures: TerminationMeasures,
    private val onOwnershipError: (FoldStateException, CompleteFunctionSignature) -> Unit,
    /** Called with each recursive function that has no measure, and a call path from it back to itself. */
    private val onMissingMeasure: (CompleteFunctionSignature, List<CompleteFunctionSignature>) -> Unit,
) {
    private val runtimeDefinitions = mutableMapOf<SymbolicName, SymbolicName>()

    val contractLambdas = EmbeddedContractLambdas()

    fun emittedCallableEvidence(program: Program, registered: List<RegisteredFunction>): EmittedCallableEvidence {
        val bodies = emittedCallableBodies(program, registered)
        val emitted = bodies.toSet()
        val obligations = registered.filter { it.declaration in emitted }.groupBy { it.declaration }
        return EmittedCallableEvidence(bodies, obligations.flatMap { (owner, copies) -> contractLambdas.emitted(owner, copies) }.toSet())
    }

    fun emittedConstruction(program: Program, registered: List<RegisteredFunction>): Map<FirConstructor, Set<FirDeclaration>> {
        val methods = program.methods.filter { it.body != null }.map { it.name }.toSet()
        return buildMap {
            for ((declaration, signature) in registered) {
                if (declaration !is FirConstructor) continue
                val name = signature.name
                if (converter.convertedBodyResolver.sourceBody(name, pure = false) !== declaration) continue
                if ((runtimeDefinitions[name] ?: name) !in methods) continue
                put(declaration, checkNotNull(converter.convertedBodyResolver.lookupImpure(name)).constructionParts)
            }
        }
    }

    private fun emittedCallableBodies(program: Program, registered: List<RegisteredFunction>): List<FirFunction> {
        val methods = program.methods.filter { it.body != null }.map { it.name }.toSet()
        val functions = program.functions.filter { it.body != null }.map { it.name }.toSet()
        val refinementsByBody = refinements.groupBy { it.override.name }
        return registered.filterNot { it.declaration is FirConstructor }.groupBy { it.declaration }
            .filterValues { obligations ->
                obligations.all { obligation ->
                    val name = obligation.signature.name
                    val pure = obligation.signature.isPure
                    val definitions = if (pure) functions else methods
                    val definition = runtimeDefinitions[name] ?: name
                    converter.convertedBodyResolver.sourceBody(name, pure) === obligation.declaration &&
                        definition in definitions && refinementsByBody[name].orEmpty().all { it.name in methods }
                }
            }.keys.toList()
    }

    private val measures: Map<SymbolicName, TerminationMeasure>
        get() = terminationMeasures.measures

    private val operatorFunctions: Set<SymbolicName> by lazy {
        (SpecialFunctions.all + SpecialFunctions.multiset).map { it.name }.toSet()
    }

    /** Has the functions that take pictures require the class laws of shared objects. */
    private fun addPictureLaws() {
        val columns = converter.typeResolver.sharedColumns
        if (columns.laws.isEmpty()) return
        converter.typeResolver.pictures = converter.typeResolver.pictures.requiring(columns, signatures, converter.session)
        columns.recordLawConsequences(converter.typeResolver.pictures)
    }

    /** Finds the functions whose value depends on the whole shared state. Requires that every body is converted. */
    fun findStateReaders() {
        converter.typeResolver.stateReaders = converter.sharedStateReaders(signatures.values, converter.convertedBodyResolver::lookupPure)
        converter.typeResolver.sharedColumns.hasVersion = converter.typeResolver.stateReaders.isNotEmpty()
    }

    fun validate() {
        converter.typeResolver.pictures =
            Pictures.of(signatures.values, converter.typeResolver::readsSharedState, converter.convertedBodyResolver::lookupPure)
        converter.runDeferredChecks()
        converter.convertedBodyResolver.forEachImpure { name, body ->
            val accessor = converter.convertedBodyResolver.sourceBody(name, pure = false) as? FirPropertyAccessor
            body.bodyExp.checkValidity(accessor?.source ?: signatures[name]?.declarationSource, converter)
            if (signatures[name]?.symbol?.isLemma(converter.session) == true) {
                body.bodyExp.checkLemmaBody(signatures[name]?.declarationSource, converter)
            }
        }
        converter.convertedBodyResolver.forEachPure { name, body ->
            if (!body.isPure()) {
                converter.reportPurityViolation(signatures[name]?.declarationSource,
                    PurityCondition(PurityRule.FUNCTION_BODY, signatures[name]?.symbol))
            }
        }
        for (signature in signatures.values) {
            val source = signature.declarationSource ?: continue
            for (condition in signature.preconditions + signature.postconditions) {
                condition.checkValidity(source, converter)
            }
        }
    }

    private fun linearizePure(name: SymbolicName, signature: CompleteFunctionSignature): UserFunction {
        val converted = converter.convertedBodyResolver.lookupPure(name)
        val linearized = converted?.let { converter.linearizePureBody(signature, it) }
        val baseCases = linearized?.let { body ->
            signature.formalArgs.filter { it.isUnique && it.type.isNullable }.mapNotNull { body.nullBaseCase(it.name, operatorFunctions) }
        }.orEmpty()
        val typeResolver = converter.typeResolver
        val descent = if (typeResolver.usesReferenceDepth && name in typeResolver.constructorDepthGetters) {
            val parent = ReferenceDepthDomain.of(signature.formalArgs.single().toLocalVarUse())
            val child = ReferenceDepthDomain.of(Exp.Result(Type.Ref))
            listOf(Exp.GeCmp(child, Exp.IntLit(0)), Exp.LtCmp(child, parent))
        } else emptyList()
        val entryNumber = typeResolver.enumEntryNumber(name)?.let {
            EnumEntryDomain.nameNumber(Exp.Result(Type.Ref)) eq Exp.IntLit(it)
        }
        val function = signature.toViperFunction(typeResolver, linearized, baseCases + descent + listOfNotNull(entryNumber))
        val measure = measures[name] ?: return function
        return function.copy(pres = function.pres + measure.toViper(typeResolver))
    }

    /**
     * Stores [functions]. A recursive function without a measure keeps only its specification: its definition is not
     * known to have a solution.
     */
    private fun storePure(functions: Map<SymbolicName, UserFunction>) {
        val recursion = PureRecursion(functions.values.toList(), converter.typeResolver.predicates())
        for ((name, function) in functions) {
            val cycle = recursion.cycle(name)?.takeIf { name !in measures }
            if (cycle != null) onMissingMeasure(signatures.getValue(name), cycle.map(signatures::getValue))
            converter.linearizedBodyResolver.storeFunction(name, if (cycle == null) function else function.copy(body = null))
        }
    }

    private fun linearizeImpure(name: SymbolicName, signature: CompleteFunctionSignature) {
        val converted = converter.convertedBodyResolver.lookupImpure(name)
        val tracksOwnership = signature.symbol?.let { uniqueness.cached(it)?.hasErrors } != true
        val body = converted?.let {
            try {
                converter.linearizeImpureBody(signature.declarationSource, it, tracksOwnership, termination(name))
            } catch (e: FoldStateException) {
                onOwnershipError(e, signature)
                null
            }
        }
        (signature as? NonInlineFunctionSignature)?.throwsConditionFunction(converter.typeResolver)?.let {
            converter.linearizedBodyResolver.storeFunction(it.name, it)
        }
        val method = body?.toViperMethod(signature, converter.typeResolver) ?: signature.toViperMethod(converter.typeResolver, null)
        val receiver = signature.dispatchReceiver
        val view = receiver?.type?.pretype as? ClassTypeEmbedding
        if (body != null && view != null && converter.typeResolver.hasRuntimeObserverDispatch(view)) {
            // The declaration proves this runtime class; inherited-body obligations cover each concrete subclass.
            val proofName = InheritedMemberName(name, "runtime_body", name)
            val proof = UserMethod(proofName, method.formalArgs, method.formalReturns.single(),
                method.pres + Exp.EqCmp(RuntimeTypeDomain.typeOf(receiver.toLocalVarUse()), view.runtimeType),
                method.posts, method.body, method.pos, method.info)
            converter.linearizedBodyResolver.storeMethod(proofName, proof)
            runtimeDefinitions[name] = proofName
            converter.linearizedBodyResolver.storeMethod(name, signature.toViperMethod(converter.typeResolver, null))
        } else {
            converter.linearizedBodyResolver.storeMethod(name, method)
        }
    }

    private fun termination(name: SymbolicName): MethodTermination? {
        val measure = measures[name]?.takeIf { signatures[name]?.isPure == false } ?: return null
        val typeResolver = converter.typeResolver
        val cycle = terminationMeasures.cycleOf(name)
        val captures = mutableSetOf<FirFunctionSymbol<*>>()
        val checks = signatures.values.mapNotNull { callee ->
            val symbol = callee.symbol?.unwrapFakeOverrides()?.takeIf { it in cycle } ?: return@mapNotNull null
            val calleeMeasure = measures[callee.name] ?: return@mapNotNull null
            if (sequenceOf(measure, calleeMeasure).flatMap { it.parts.asSequence() }.any { it.kind == TerminationMeasure.Kind.DEPTH }) {
                captures += symbol
            }
            val bounds = measure.parts.map { converter.anonBuiltinVarProducer.getFresh(buildType { int() }) }
            val method = TerminationCheckMethod(
                TerminationCheckName(name, callee.name),
                callee.formalArgs.map { it.toLocalVarDecl() } + bounds.map { it.toLocalVarDecl(Position.NoPosition, it.modelInfo) },
                lexicographicDecrease(calleeMeasure.methodValues(typeResolver), bounds.map { it.toLocalVarUse(Position.NoPosition, Info.NoInfo) }),
            )
            converter.linearizedBodyResolver.storeMethod(method.name, method)
            symbol to method
        }.toMap()
        return MethodTermination(measure.methodValues(typeResolver), checks, captures)
    }

    /**
     * Gives a column to each property, and to array elements, that a method of the program or its contract reads on an object it does not own.
     * The conversion of a body has recorded the reads of its exceptional postconditions.
     */
    fun recordSharedReads() {
        val columns = converter.typeResolver.sharedColumns
        columns.recordPictured(converter.typeResolver.pictures)
        converter.typeResolver.changes.targets.forEach(columns::recordReads)
        signatures.values.filterNot { it.isPure }.forEach { signature ->
            (signature.preconditions + signature.postconditions).forEach(columns::recordReads)
            (signature as? NonInlineFunctionSignature)?.throwsOnlyIf?.let(columns::recordReads)
            converter.convertedBodyResolver.lookupImpure(signature.name)?.let { columns.recordReads(it.bodyExp) }
        }
    }

    /** Requires that the shared state has its columns and class laws. */
    fun linearize() {
        addPictureLaws()
        val columns = converter.typeResolver.sharedColumns
        columns.droppedWrites.forEach(converter::reportUntrackedWrite)
        columns.properties.forEach(converter.trust::recordSharedProperty)
        if (columns.tracks(CollectionSizeFieldEmbedding)) converter.trust.recordCollectionSizes()
        columns.elementClasses.forEach(converter.trust::recordSharedElements)
        val (pure, impure) = signatures.entries.partition { it.value.isPure }
        storePure(pure.associate { it.key to linearizePure(it.key, it.value) })
        impure.forEach { linearizeImpure(it.key, it.value) }
        refinements.map { it.toMethod(converter.typeResolver) }.forEach { converter.linearizedBodyResolver.storeMethod(it.name, it) }
        if (converter.typeResolver.usesEqualsRelation) {
            converter.typeResolver.floatingTypes.values.forEach(converter.trust::recordBoxedFloatingEquality)
        }
    }
}
