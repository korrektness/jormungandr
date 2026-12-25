/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.utils.isInner
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.core.embeddings.callables.parameterVariables
import org.jetbrains.kotlin.formver.core.parameterArguments
import org.jetbrains.kotlin.formver.locality.plugin.ConstructionPhases

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.declarations.*
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirVarargArgumentsExpression
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.isUnique
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.BackingFieldGetter
import org.jetbrains.kotlin.formver.core.embeddings.properties.FieldEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.properties.UserFieldEmbedding
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.types.ClassTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.SubTypeInvariantEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.formver.core.linearization.OwnedShape
import org.jetbrains.kotlin.formver.uniqueness.plugin.uniquenessFacts

/** Initializes backing storage or the immutable getter on a fresh receiver. */
context(program: ProgramConversionContext)
fun constructionStore(
    receiver: VariableEmbedding,
    property: PropertyEmbedding,
    value: ExpEmbedding,
): ExpEmbedding {
    val getter = property.getter ?: return value
    val field = (getter as? BackingFieldGetter)?.field
    if (field != null) return FieldModification(
        receiver, field, value.withType(field.type), receiverOwned = true, constructionWrite = true,
    )
    if (!property.hasDefaultBehaviour) return value
    val evaluated = program.freshAnonVar(value.type)
    return Block {
        add(Declare(evaluated, value, targetOwned = property.isUnique))
        // Immutable getter values are fixed once on the fresh receiver.
        add(InhaleDirect(EqCmp(getter.getValueSimple(receiver, program.typeResolver), evaluated)))
        property.ownedStep?.let { add(BindOwnedField(receiver, it, evaluated)) }
    }
}

@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
context(program: ProgramConversionContext)
private fun constructionFields(owner: FirRegularClassSymbol, withLateinit: Boolean = true): List<FieldEmbedding> {
    val fields = linkedSetOf<FieldEmbedding>()
    fun collect(symbol: FirRegularClassSymbol) {
        symbol.resolvedSuperTypes.mapNotNull { it.toRegularClassSymbol(program.session) }
            .filter { it.classKind == ClassKind.CLASS }.forEach(::collect)
        symbol.instancePropertySymbols.filter { withLateinit || !it.resolvedStatus.isLateInit }.forEach { property ->
            (program.embedProperty(property).getter as? BackingFieldGetter)?.field?.let { fields += it }
        }
    }
    collect(owner)
    return fields.toList()
}

/**
 * The declared types of the fields of [parent]'s class and its ancestors when that class is a library class, except
 * `lateinit` fields, which the library constructor may leave unassigned.
 */
context(program: ProgramConversionContext)
private fun libraryFieldTypes(parent: FirConstructorSymbol?, receiver: VariableEmbedding): List<ExpEmbedding> {
    val library = parent?.resolvedReturnType?.toRegularClassSymbol(program.session)
        ?.takeIf { it.origin != FirDeclarationOrigin.Source } ?: return emptyList()
    return constructionFields(library, withLateinit = false).map { field ->
        InhaleDirect(SubTypeInvariantEmbedding(field.type).fillHole(PrimitiveFieldAccess(receiver, field)))
    }
}

context(program: ProgramConversionContext)
private fun MutableSet<FirDeclaration>.recordConstructionPart(declaration: FirDeclaration) {
    if (program.config.declarationReport?.sourceIndex != null && (declaration !is FirConstructor || declaration.isPrimary)) {
        add(declaration)
    }
}

/**
 * Executes construction on one allocation, in delegation and declaration order. A library superclass constructor's
 * body is not converted: its classes' fields other than `lateinit` ones are assumed to hold values of their declared
 * types.
 */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
context(program: ProgramConverter)
internal fun constructionBody(
    constructor: FirConstructorSymbol,
    signature: NonInlineFunctionSignature,
    target: ReturnTarget,
    onUniquenessError: () -> Unit,
): ConvertedMethodBody {
    val owner = constructor.resolvedReturnType.toRegularClassSymbol(program.session)!!
    val construction = Construction(program, signature, target, signature.exceptionEscape(constructor), onUniquenessError)
    val steps = construction.build(owner, constructor)
    return ConvertedMethodBody(FunctionExp(signature, steps.toBlock(), target.label!!), target,
        constructionParts = construction.parts)
}

internal data class AnonymousSuperCall(val creator: StmtConversionContext, val delegation: FirDelegatedConstructorCall)

/** Lowers constructor code on one allocated receiver, checking the requirements of delegated constructors. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
internal class Construction(
    private val program: ProgramConversionContext,
    private val signature: FunctionSignature,
    private val target: ReturnTarget,
    private val escape: ThrowsConditionCheck?,
    private val onUniquenessError: () -> Unit,
    private val anonymousSuperCall: AnonymousSuperCall? = null,
) {
    private val receiver = target.variable
    private val type = receiver.type.pretype as ClassTypeEmbedding
    private val actions = mutableListOf<ExpEmbedding>()
    val parts = mutableSetOf<FirDeclaration>()

    /**
     * Passes the explicit arguments of [delegation] to [parent] in order, adding their evaluation to the actions and binding
     * each parameter in [arguments]. Gives the parameters whose null check [CallOperand] defers, each with its unchecked
     * value, which [arguments] binds until the check.
     */
    private fun StmtConversionContext.passSuperArguments(
        delegation: FirDelegatedConstructorCall,
        parent: FirConstructorSymbol,
        arguments: MutableMap<SubstitutedArgument, ExpEmbedding>,
    ): List<Pair<FirValueParameterSymbol, ExpEmbedding>> =
        delegation.parameterArguments(parent).mapNotNull { (parameter, argument) ->
            val variable = freshAnonVar(embedType(parameter.resolvedReturnType))
            val operand = if (argument is FirVarargArgumentsExpression) {
                executionAudit.consume(argument)
                CallOperand(argument, convertVarargArray(delegation, argument, variable.type))
            } else operand(argument, parameter.resolvedReturnType)
            if (operand.deferredCheck == null) {
                passSuperArgument(parameter, variable, operand.value, arguments)
                return@mapNotNull null
            }
            val evaluated = declareAnonVar(operand.value.type, operand.value)
            actions.add(evaluated)
            arguments[SubstitutedArgument.ValueParameter(parameter)] = evaluated.variable
            parameter to evaluated.variable
        }

    /** Declares [variable] as [value], the argument for [parameter], in the actions and binds it in [arguments]. */
    private fun passSuperArgument(
        parameter: FirValueParameterSymbol,
        variable: VariableEmbedding,
        value: ExpEmbedding,
        arguments: MutableMap<SubstitutedArgument, ExpEmbedding>,
    ) {
        actions.add(Declare(variable, value, targetOwned = context(program.checkerContext) { parameter.isUnique() }))
        arguments[SubstitutedArgument.ValueParameter(parameter)] = variable
    }
    private fun MethodConverter.statementContext() = StmtConverter(this, exceptionEscape = escape,
        activeCatchLabels = anonymousSuperCall?.creator?.activeCatchLabels.orEmpty())
    private fun addInitializer(declaration: FirDeclaration, action: ExpEmbedding) {
        actions.add(action)
        with(program) { parts.recordConstructionPart(declaration) }
    }
    private fun addAll(items: List<ExpEmbedding>) {
        for (item in items) actions.add(item)
    }
    val captured = mutableMapOf<FirBasedSymbol<*>, PropertyAccessEmbedding>()
    val entered = mutableMapOf<CaptureScope, Map<FirBasedSymbol<*>, PropertyAccessEmbedding>>()

    /**
     * The captures that code of the class [declaring] reads: none when it is neither local nor inner, those of the
     * body scope when that scope contains [declaring], else those of [declaring] itself. A capture that an earlier
     * scope declared keeps its variable.
     */
    private fun capturesOf(declaring: FirRegularClassSymbol): Map<FirBasedSymbol<*>, PropertyAccessEmbedding> {
        if (!declaring.classId.isLocal && !declaring.isInner) return emptyMap()
        val enclosing = generateSequence(declaring.classId) { it.outerClassId }.toSet()
        val scope = program.bodyScope?.takeIf { (it.declaration.symbol as? FirClassLikeSymbol<*>)?.classId in enclosing }
            ?: program.captureScope(declaring.fir)
        val cached = entered[scope]
        if (cached != null) return cached
        addAll(scope.entry(program, body = null, declared = captured.map { it.key }.toSet()))
        val accesses = mutableMapOf<FirBasedSymbol<*>, PropertyAccessEmbedding>()
        for ((symbol, access) in scope.accesses().map { it.key to it.value }) {
            val existing = captured[symbol]
            if (existing != null) {
                accesses[symbol] = existing
            } else {
                captured[symbol] = access
                accesses[symbol] = access
            }
        }
        entered[scope] = accesses
        return entered.getValue(scope)
    }

    private fun capturesOf(constructor: FirConstructorSymbol) =
        capturesOf(constructor.resolvedReturnType.toRegularClassSymbol(program.session)!!)
    private fun superArguments(
        context: StmtConversionContext, delegation: FirDelegatedConstructorCall, parent: FirConstructorSymbol,
    ): Map<SubstitutedArgument, ExpEmbedding> {
        val parentArguments = mutableMapOf<SubstitutedArgument, ExpEmbedding>()
        val deferredChecks = context.passSuperArguments(delegation, parent, parentArguments)
        val sourceParameters = if (parent.origin == FirDeclarationOrigin.Source) parent.signatureParameterSymbols else emptyList()
        for (parameter in sourceParameters) {
            val key = SubstitutedArgument.ValueParameter(parameter)
            if (key in parentArguments) continue
            val defaultConverter = MethodConverter(program, signature,
                InlineParameterResolver(parentArguments, null, target), program.scopeIndexProducer.getFresh(),
                OwnershipFrame.root(program.uniquenessAnalysisOf(parent), emptyList()),
                captures = capturesOf(parent), constructionReceiver = receiver)
            val defaultContext = if (anonymousSuperCall == null) defaultConverter.statementCtxt() else defaultConverter.statementContext()
            val value = program.freshAnonVar(program.embedType(parameter.resolvedReturnType))
            val converted = parameter.fir.defaultValue?.let { defaultContext.convertExpecting(it, parameter.resolvedReturnType) }
                ?: context.omittedArgument(delegation, parameter, value.type)
            actions.add(Declare(value, converted,
                targetOwned = context(program.checkerContext) { parameter.isUnique() }))
            parentArguments[key] = value
        }
        deferredChecks.forEach { (parameter, evaluated) ->
            val variable = program.freshAnonVar(program.embedType(parameter.resolvedReturnType))
            passSuperArgument(parameter, variable, context.checkedCast(evaluated, variable.type), parentArguments)
        }
        return parentArguments
    }
    private fun initialize(symbol: FirConstructorSymbol, arguments: Map<SubstitutedArgument, ExpEmbedding>, delegated: Boolean = false) {
        val declaring = symbol.resolvedReturnType.toRegularClassSymbol(program.session)!!
        val phases = ConstructionPhases(declaring)
        val boundary = EstablishConstruction(receiver, program.embedCallableResult(symbol).pretype as ClassTypeEmbedding)
        val bodyTarget = if (symbol.isPrimary) target else program.returnTargetProducer.getFresh(buildType { unit() })
        val resolver = InlineParameterResolver(arguments + (SubstitutedArgument.DispatchThis to receiver), null, bodyTarget)
        val context = MethodConverter(program, signature, resolver, program.scopeIndexProducer.getFresh(),
            OwnershipFrame.root(program.uniquenessAnalysisOf(symbol), emptyList()), captures = capturesOf(declaring),
            constructionReceiver = receiver, constructionPhases = phases, constructionBoundary = boundary).statementContext()
        if (delegated) symbol.fir.constructorSpecification(program.session)?.let { specification ->
            val requirements = MethodConverter(program, signature, resolver, program.scopeIndexProducer.getFresh(),
                OwnershipFrame.specification(symbol, program.specificationAnalysis(specification), emptyList()), captures = capturesOf(declaring),
                specificationHolder = symbol).statementContext()
            val clauses = checkNotNull(specification.spec.precond) { "A constructor specification has preconditions." }
            val conditions = clauses.statements.filter { it.decreasesCall() == null }
            addAll(requirements.collectInvariants(clauses, conditions).withProofClause(KotlinCondition.ProofClause.PRECONDITION, symbol)
                .map { Assert(it).withPosition(clauses.source) })
        }
        fun initializerContext(declaration: FirDeclaration): StmtConversionContext {
            val analysis = context(program.checkerContext) {
                program.session.uniquenessFacts.initializationAnalysis(declaration, declaring)
            }
            if (analysis == null) onUniquenessError()
            val frame = OwnershipFrame.withStorage(analysis, receiver) { facts, state ->
                OwnedShape(receiver, facts.movedBelow(state, declaring).map { path ->
                    path.map { part -> program.embedProperty(part as org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol).ownedStep
                        ?: error("A moved construction field has no owned storage.") }
                })
            }
            return MethodConverter(program, signature, resolver, program.scopeIndexProducer.getFresh(), frame,
                captures = capturesOf(declaring), constructionReceiver = receiver, constructionPhases = phases,
                constructionBoundary = boundary).statementContext()
        }
        val delegation = symbol.fir.delegatedConstructor
        val parent = delegation?.calleeReference?.toResolvedConstructorSymbol()
        if (parent != null) {
            val passed = program.executionAudit.body(symbol, delegation) { superArguments(context, delegation, parent) }
            if (parent.origin == FirDeclarationOrigin.Source) initialize(parent, passed, delegated = true)
            else addAll(with(program) { libraryFieldTypes(parent, receiver) })
        }
        val delegatesWithinClass = parent?.resolvedReturnType?.toRegularClassSymbol(program.session) == declaring
        if (!delegatesWithinClass) initializeMembers(declaring, ::initializerContext)
        if (!symbol.isPrimary) symbol.fir.body?.let { body ->
            actions.add(Declare(bodyTarget.variable, null))
            actions.add(FunctionExp(null, program.executionAudit.body(symbol, body) { context.convert(body) }, bodyTarget.label!!))
        }
        actions.add(boundary.withPosition(symbol.fir.source))
        with(program) { parts.recordConstructionPart(symbol.fir) }
    }
    private fun initializeMembers(declaring: FirRegularClassSymbol, initializerContext: (FirDeclaration) -> StmtConversionContext) {
        for (declaration in declaring.fir.declarations) {
            when (declaration) {
                is FirProperty -> declaration.initializer?.let { initializer ->
                    val value = program.executionAudit.body(declaration.symbol, initializer) {
                        initializerContext(declaration).convertExpecting(initializer, declaration.returnTypeRef.coneType)
                    }
                    val property = program.embedProperty(declaration.symbol)
                    val field = (property.getter as? BackingFieldGetter)?.field
                    if (field != null && field !is UserFieldEmbedding) throw UnsupportedFeatureException(
                        declaration.source, "initialization of a library-encoded field",
                    )
                    val store = with(program) { constructionStore(receiver, property, value) }
                    addInitializer(declaration, store.withPosition(declaration.source))
                }
                is FirAnonymousInitializer -> declaration.body?.let { body ->
                    addInitializer(declaration, program.executionAudit.body(declaration.symbol, body) { initializerContext(declaration).convert(body) })
                }
                else -> Unit
            }
        }
    }

    fun build(owner: FirRegularClassSymbol, constructor: FirConstructorSymbol): List<ExpEmbedding> {
        capturesOf(owner)
        val arguments: Map<SubstitutedArgument, ExpEmbedding> = if (anonymousSuperCall != null) {
            superArguments(anonymousSuperCall.creator, anonymousSuperCall.delegation, constructor)
        } else signature.parameterVariables(constructor).associate { (parameter, value) ->
            SubstitutedArgument.ValueParameter(parameter) to value
        }
        actions.add(AllocateObject(receiver, type, with(program) { constructionFields(owner) },
            exact = anonymousSuperCall != null || !owner.isSealed))
        if (owner.classId != StandardClassIds.Any) {
            initialize(constructor, arguments, delegated = anonymousSuperCall != null)
        }
        if (anonymousSuperCall != null) actions.add(EstablishConstruction(receiver, type))
        return actions
    }
}
