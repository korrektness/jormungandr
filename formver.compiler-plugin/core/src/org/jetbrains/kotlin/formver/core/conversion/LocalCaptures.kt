/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.declarations.utils.isInner
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.expressions.FirCallableReferenceAccess
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousObjectSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.resolve.toSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.diagnostics.DiagnosticContext
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.diagnostics.KtDiagnostic
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.containingClassLookupTag
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.names.embedNameByShape
import org.jetbrains.kotlin.formver.core.domains.BoundedIntegerDomain
import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.embeddings.expression.IntegerKind
import org.jetbrains.kotlin.formver.core.embeddings.callables.SpecialFunctions
import org.jetbrains.kotlin.formver.core.linearization.subExps
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirVariable
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassLikeSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirDelegateFieldSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.*
import org.jetbrains.kotlin.formver.core.isBorrowed
import org.jetbrains.kotlin.formver.core.isUnique
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.formver.core.names.ParameterScope
import org.jetbrains.kotlin.formver.core.names.PretypeName
import org.jetbrains.kotlin.formver.viper.ast.Exp

private class LocalUseCollector : FirVisitorVoid() {
    private val declared = mutableSetOf<FirBasedSymbol<*>>()
    private val used = linkedSetOf<FirVariableSymbol<*>>()

    override fun visitElement(element: FirElement) {
        if (element is FirVariable) declared += element.symbol
        if (element is FirQualifiedAccessExpression) when (val symbol = element.calleeReference.symbol) {
            is FirValueParameterSymbol -> used += symbol
            is FirPropertySymbol -> if (symbol.isCaptureCandidate && !symbol.name.isSpecial) used += symbol
            else -> Unit
        }
        element.acceptChildren(this)
    }

    fun captures(): List<FirVariableSymbol<*>> = used.filterNot { it in declared }

    fun readsAnyOf(symbols: Set<FirBasedSymbol<*>>): Boolean = used.any { it in symbols }
}

private fun FirElement.localUses(): LocalUseCollector {
    val collector = LocalUseCollector()
    accept(collector)
    return collector
}

/**
 * The parameters and locals declared outside [this] local function or class that its code reads or writes, in order of
 * first use.
 */
fun FirDeclaration.capturedLocals(): List<FirVariableSymbol<*>> = localUses().captures()

/**
 * The receivers of enclosing declarations that code of [this] local function or class reads, with the type of each, in
 * order of first use. A receiver of a class or function declared inside [this] is its own.
 */
fun FirElement.capturedReceivers(): Map<FirBasedSymbol<*>, ConeKotlinType> =
    receiverReads(ReceiverReadPolicy.Enclosing).mapValues { (symbol, _) -> symbol.declaredReceiverType() }

/** The receivers that [this] reads and that neither it nor the class it is a member of declares. */
private fun FirDeclaration.enclosingReceiverReads(): Set<FirBasedSymbol<*>> {
    val own = (symbol as? FirCallableSymbol<*>)?.callableId?.classId
    return capturedReceivers().keys.filterNotTo(mutableSetOf()) { it is FirClassSymbol<*> && it.classId == own }
}

/** Whether [this] is an inner class or an anonymous object, whose code reads the receivers of enclosing classes. */
private val FirBasedSymbol<*>.readsOuterReceivers: Boolean
    get() = this is FirAnonymousObjectSymbol || this is FirRegularClassSymbol && isInner

/** Whether [this] is a member of an inner class or an anonymous object, or is declared inside one. */
private fun FirDeclaration.isInOuterReceiverScope(): Boolean = when (val symbol = symbol) {
    is FirCallableSymbol<*> -> symbol.containingClassLookupTag()?.toSymbol(moduleData.session)?.readsOuterReceivers == true
    else -> symbol.readsOuterReceivers
}

private fun FirPropertySymbol.isCallableReferenceAlias(): Boolean = when (val initializer = resolvedInitializer) {
    is FirCallableReferenceAccess -> true
    is FirPropertyAccessExpression -> (initializer.calleeReference.symbol as? FirPropertySymbol)?.let {
        it.isLocal && it.isVal && it.isCallableReferenceAlias()
    } == true
    else -> false
}

/** Whether this property is a lexical local rather than a member of a class with a local callable ID. */
internal val FirPropertySymbol.isLexicalLocal: Boolean
    get() = isLocal && dispatchReceiverType == null

/** Whether capture conversion handles this property. Delegated members read their own storage through accessors. */
private val FirPropertySymbol.isCaptureCandidate: Boolean
    get() = if (hasDelegate) isLexicalLocal else isLocal

/** The kind of lexical capture an anonymous object method cannot model, or null when supported. */
context(checker: CheckerContext)
internal fun FirVariableSymbol<*>.unsupportedObjectCapture(): String? = when {
    isUnique() || isBorrowed() -> "owned or borrowed local"
    this !is FirPropertySymbol -> null
    hasDelegate && !hasSharedDelegateCapture() -> "delegated local"
    isVar -> "mutable local"
    isCallableReferenceAlias() -> "callable reference alias"
    else -> null
}

private val FirDeclaration.isAnonymousObjectMethod: Boolean
    get() = this is FirNamedFunction && symbol.containingClassLookupTag()?.toSymbol(moduleData.session) is FirAnonymousObjectSymbol

private val FirDeclaration.isLocalFunction: Boolean
    get() = this is FirNamedFunction && symbol.callableId.isLocal && symbol.containingClassLookupTag() == null

/** Whether [this] is a local function or class, or a member of a local class. */
fun FirDeclaration.isLocallyScoped(): Boolean = when (val symbol = symbol) {
    is FirCallableSymbol<*> -> symbol.callableId?.let { it.isLocal || it.classId?.isLocal == true } == true
    is FirClassLikeSymbol<*> -> symbol.classId.isLocal
    else -> false
}

/** Whether a leading specification block of [this] reads a value that it captures. */
fun FirFunction.contractReadsCapture(): Boolean {
    if (!isLocallyScoped() && !isInOuterReceiverScope()) return false
    val statements = body?.statements ?: return false
    val specification = extractFirSpecification(statements, returnTypeRef.coneType)
    val blocks = listOfNotNull(specification.precond, specification.postcond, specification.throwsOnlyIf) +
        leadingExceptionalPostconditionCalls(statements).mapNotNull { it.exceptionalPostconditionLambda?.body }
    if (blocks.isEmpty()) return false
    val captured = capturedLocals().toSet<FirBasedSymbol<*>>() + enclosingReceiverReads()
    return blocks.any { block -> block.localUses().readsAnyOf(captured) || block.capturedReceivers().keys.any { it in captured } }
}

/** A captured parameter or `val`: the local declaration knows it by its type and its stable creation facts. */
val FirVariableSymbol<*>.isImmutableCapture: Boolean
    get() = this is FirValueParameterSymbol || this is FirPropertySymbol && isVal

/**
 * The values that the local function or class [declaration] captures, the variables that stand for its immutable
 * captures inside it, and those that stand for the enclosing receivers and delegate storage it reads.
 */
class CaptureScope(
    val declaration: FirDeclaration,
    val variables: Map<FirVariableSymbol<*>, VariableEmbedding>,
    val receivers: Map<FirBasedSymbol<*>, VariableEmbedding>,
    private val delegates: Map<FirDelegateFieldSymbol, VariableEmbedding>,
    /** The variables that receive the writes to each captured `var`, which no read sees. */
    val sinks: Map<FirVariableSymbol<*>, VariableEmbedding>,
    /** Whether converting the declaration statement records its facts: only in a converter that collects them. */
    val recordsSites: Boolean,
    /** Whether the declaration captures locals as well as receivers: false for an inner class or anonymous object. */
    capturesLocals: Boolean = true,
) {
    val captured: List<FirVariableSymbol<*>> = if (capturesLocals) declaration.capturedLocals() else emptyList()

    /** The fact alternatives recorded at each conversion of the declaration statement. */
    val sites = mutableListOf<() -> List<Exp>>()

    fun accesses(): Map<FirBasedSymbol<*>, PropertyAccessEmbedding> =
        variables + delegates + receivers + sinks.mapValues { DetachedVarAccess(it.value) }

    /**
     * Declares the immutable captures, delegate storage, receivers and write sinks, except those in [declared].
     * Assumes their declared type invariants (except for write sinks), the types [captureTypesOnEntry] gives ordinary
     * captures of a [body] that is an anonymous object method or local function, and the facts of every declaration site.
     */
    fun entry(
        program: ProgramConversionContext, body: FirFunction?, declared: Set<FirBasedSymbol<*>> = emptySet(),
    ): List<ExpEmbedding> = buildList {
        sinks.filterKeys { it !in declared }.values.forEach { add(Declare(it, null)) }
        (variables + delegates + receivers).filterKeys { it !in declared }.values.forEach { variable ->
            add(Declare(variable, null))
            add(variable.withInvariants {
                proven = true
            })
        }
        body?.takeIf { it.isAnonymousObjectMethod || it.isLocalFunction }?.let { function ->
            addAll(with(program) { function.captureTypesOnEntry(variables + receivers) })
        }
        val facts = facts()
        if (facts.isNotEmpty()) add(InhaleDirect(facts.toConjunction()))
    }

    /** What holds of the immutable captures at one of the declaration sites, as Kotlin Booleans. */
    fun facts(): List<ExpEmbedding> {
        val boolean = buildType { boolean() }
        return factExps().map { ExpWrapper(boolean.injection.toRef(it), boolean) }
    }

    /** What holds of the immutable captures at one of the declaration sites. */
    fun factExps(): List<Exp> = combineCreationAlternatives(sites.map { it() })

    companion object {
        fun of(declaration: FirDeclaration, program: ProgramConversionContext, recordsSites: Boolean): CaptureScope {
            if (declaration.symbol.readsOuterReceivers && !declaration.symbol.isLocalRegularClass) {
                return CaptureScope(declaration, emptyMap(), receiversOf(declaration, program), emptyMap(), emptyMap(), recordsSites,
                    capturesLocals = false)
            }
            val captured = declaration.capturedLocals()
            val anonymousMethod = declaration.isAnonymousObjectMethod
            val delegated = captured.filterIsInstance<FirPropertySymbol>().filter { it.hasDelegate }
            if (anonymousMethod) context(program.checkerContext) {
                for (symbol in captured) {
                    val kind = symbol.unsupportedObjectCapture() ?: continue
                    throw UnsupportedFeatureException(declaration.source, "an anonymous object method that captures $kind '${symbol.name}'")
                }
            } else if (delegated.isNotEmpty()) {
                throw UnsupportedFeatureException(declaration.source, "a local declaration that captures delegated local '${delegated.first().name}'")
            }
            val delegates = delegated.associate { symbol ->
                val field = symbol.delegateFieldSymbol!!
                field to PlaceholderVariableEmbedding(
                    ScopedName(ParameterScope, PretypeName("captured_delegate_${symbol.name.asString()}_${symbol.source?.startOffset}")),
                    program.embedType(symbol.delegate!!), isUnique = false,
                )
            }
            val variables = captured.filter { it.isImmutableCapture && it !in delegated }.associateWith { symbol ->
                PlaceholderVariableEmbedding(
                    ScopedName(ParameterScope, PretypeName("captured_${symbol.name.asString()}_${symbol.source?.startOffset}")),
                    program.embedType(symbol.resolvedReturnType), isUnique = false,
                )
            }
            val receivers = receiversOf(declaration, program)
            val sinks = captured.filterNot { it.isImmutableCapture }.associateWith { symbol ->
                PlaceholderVariableEmbedding(
                    ScopedName(ParameterScope, PretypeName("captured_write_${symbol.name.asString()}_${symbol.source?.startOffset}")),
                    program.embedType(symbol.resolvedReturnType), isUnique = false,
                )
            }
            return CaptureScope(declaration, variables, receivers, delegates, sinks, recordsSites)
        }

        private fun receiversOf(declaration: FirDeclaration, program: ProgramConversionContext): Map<FirBasedSymbol<*>, VariableEmbedding> =
            declaration.capturedReceivers().entries.mapIndexed { index, (symbol, type) ->
                symbol to PlaceholderVariableEmbedding(
                    ScopedName(ParameterScope, PretypeName("captured_this_${index}_${declaration.source?.startOffset}")),
                    program.embedType(type), isUnique = false,
                )
            }.toMap()
    }
}

/**
 * Converts the statement that declares the local function or class [declaration]: records the facts that hold for its
 * immutable captures here and sets the shared-local flag of each `var` of the enclosing body that it assigns.
 */
fun StmtConversionContext.declareLocal(declaration: FirDeclaration): ExpEmbedding {
    val scope = captureScope(declaration)
    scope.captured.filterIsInstance<FirPropertySymbol>().firstOrNull { resolveCallableReference(it) != null }?.let { alias ->
        val owner = when (val symbol = declaration.symbol) {
            is FirCallableSymbol<*> -> symbol.callableId ?: symbol.name
            is FirClassLikeSymbol<*> -> symbol.classId
            else -> symbol
        }
        throw UnsupportedFeatureException(declaration.source, "local declaration $owner captures callable reference alias '${alias.name}'")
    }
    if (scope.recordsSites && scope.variables.isNotEmpty()) {
        val immutable = scope.variables.map { (symbol, variable) -> currentValue(symbol) to variable as ExpEmbedding }
        scope.sites += creationFactContext(immutable, scope.variables.values.mapTo(mutableSetOf()) { it.name })
    }
    val flags = declaration.writtenCapturedVars().filter { it in scope.captured && capturedAccess(it) == null }.map {
        val flag = sharedLocalFlag(it)
            ?: throw SnaktInternalException(declaration.source, "Assigned local var '${it.name}' has no shared-local flag")
        Assign(flag, BooleanLit(true))
    }
    return blockOf(flags.toBlock(), UnitLit)
}

private fun StmtConversionContext.currentValue(symbol: FirVariableSymbol<*>): ExpEmbedding =
    capturedAccess(symbol)?.getValue(this) ?: embedLocalSymbol(symbol)

/** Rejects two declarations that embed to one Viper name when one of them is local. */
class DistinctNames {
    private val names = mutableMapOf<SymbolicName, Pair<FirBasedSymbol<*>, Boolean>>()

    fun require(symbol: FirFunctionSymbol<*>, program: ProgramConversionContext) {
        val local = symbol.callableId?.isLocal == true && symbol.containingClassLookupTag() == null
        require(symbol.embedNameByShape(program), symbol, local, symbol.name)
    }

    fun require(name: SymbolicName, symbol: FirBasedSymbol<*>, local: Boolean, spelling: Name) {
        val first = names.getOrPut(name) { symbol to local }
        if (first.first != symbol && (local || first.second)) {
            throw UnsupportedFeatureException(symbol.source, "two declarations named `$spelling` in one program, one of them local")
        }
    }
}

private val FirBasedSymbol<*>.isLocalRegularClass: Boolean
    get() = this is FirRegularClassSymbol && classId.isLocal

/**
 * The local declaration whose captures the body of [declaration] reads, and the declarations that contain it. A local
 * function is its own scope; a member of a local class reads the captures of the outermost local class. Outside local
 * classes, an inner class or anonymous object reads its enclosing receivers. An anonymous object method that reads
 * captured locals has its own scope, whose only facts are the types Kotlin knows on entry.
 */
@OptIn(SymbolInternals::class)
fun localCaptureScopeOf(declaration: FirDeclaration, containing: List<FirBasedSymbol<*>>): Pair<FirDeclaration, List<FirBasedSymbol<*>>>? {
    if (declaration.isAnonymousObjectMethod && declaration.capturedLocals().isNotEmpty()) return declaration to containing
    if (declaration.isLocalFunction) return declaration to containing
    val chain = containing + declaration.symbol
    val index = chain.indexOfFirst { it.isLocalRegularClass }.takeIf { it >= 0 }
        ?: chain.indexOfLast { it.readsOuterReceivers }.takeIf { it >= 0 }
        ?: return null
    return chain[index].fir to chain.take(index)
}

/** The capture scopes of one program, and the scope that the body of its registered declaration reads. */
class LocalCaptureScopes(private val program: ProgramConverter, private val collectsFacts: Boolean) {
    private val scopes = mutableMapOf<FirDeclaration, CaptureScope>()
    val names = DistinctNames()

    var bodyScope: CaptureScope? = null
        private set

    fun scope(declaration: FirDeclaration): CaptureScope = scopes.getOrPut(declaration) { CaptureScope.of(declaration, program, collectsFacts) }

    /** Collects the captures that the body of the registered [declaration] reads. */
    fun prepare(declaration: FirDeclaration) {
        bodyScope = enclosing(declaration)
    }

    /** The capture scope whose values the body of [declaration] reads, with the facts it may assume. */
    fun enclosing(declaration: FirDeclaration): CaptureScope? {
        val (local, outer) = localCaptureScopeOf(declaration, program.checkerContext.containingDeclarations) ?: return null
        val scope = scope(local)
        if (!local.isAnonymousObjectMethod && scope.variables.isNotEmpty() && scope.sites.isEmpty()) {
            val facts = try {
                scratch.localCaptures.collect(local, outer).factExps()
            } catch (_: UnsupportedFeatureException) {
                // Best-effort: when the enclosing functions do not convert, the declaration gets no facts from them.
                emptyList()
            }
            scope.sites += { facts.filter(program.portableNames()) }
        }
        return scope
    }

    private val scratch by lazy {
        ProgramConverter(program.session, program.config, program.checkerContext, DiscardingReporter, anchor = null, collectsCaptureFacts = true)
    }

    @OptIn(SymbolInternals::class)
    private fun collect(declaration: FirDeclaration, containing: List<FirBasedSymbol<*>>): CaptureScope {
        val scope = scope(declaration)
        val owner = (containing.lastOrNull() as? FirNamedFunctionSymbol)?.fir as? FirNamedFunction
        if (owner == null || with(program) { SpecifiedLambda.collect(owner) }.isNotEmpty()) return scope.apply { sites.clear() }
        if (scope.variables.isEmpty() || scope.sites.isNotEmpty()) return scope
        val ownerScope = localCaptureScopeOf(owner, containing.dropLast(1))?.let { (local, outer) -> collect(local, outer) }
        convertBody(owner, ownerScope)
        return scope
    }

    /** Converts the body of [owner], which reads the captures of [ownerScope], for what its statements record, and discards it. */
    fun convertBody(owner: FirNamedFunction, ownerScope: CaptureScope?) = with(program) {
        val signature = embedCompleteSignature(owner.symbol)
        val context = createBodyConversionContext(owner.symbol, signature, uniquenessOutcomeOf(owner).analysis, ownerScope)
        if (signature.signature.isPure) context.convertPureBody(owner)
        else context.convertImpureBody(owner, signature.signature, signature.returnTarget, ownerScope?.entry(this, owner).orEmpty())
    }
}

private fun ProgramConverter.portableNames(): (Exp) -> Boolean {
    val domainFunctions = (RuntimeTypeDomain(typeResolver).functions + BoundedIntegerDomain(IntegerKind.entries).functions)
        .mapTo(mutableSetOf()) { it.name }
    val specialFunctions = (SpecialFunctions.all + SpecialFunctions.multiset.takeIf { typeResolver.usesMultiset }.orEmpty() +
        SpecialFunctions.iterationSequence.takeIf { typeResolver.usesIterationSequence }.orEmpty()).mapTo(mutableSetOf()) { it.name }
    fun Exp.portable(): Boolean = when (this) {
        is Exp.DomainFuncApp -> function.name in domainFunctions && args.all { it.portable() }
        is Exp.FuncApp -> functionName in specialFunctions && args.all { it.portable() }
        is Exp.FieldAccess, is Exp.Unfolding, is Exp.PredicateAccess, is Exp.PredicateInstance, is Exp.LetBinding -> false
        else -> subExps().all { it.portable() }
    }
    return { it.portable() }
}

private object DiscardingReporter : DiagnosticReporter() {
    override val hasErrors: Boolean get() = false
    override val hasWarningsForWError: Boolean get() = false

    override fun report(diagnostic: KtDiagnostic?, context: DiagnosticContext) {}
}

/** Throws when code of the locally scoped [this], which is [construct], reads a value it captures. */
fun FirDeclaration.rejectCaptureReads(source: KtSourceElement?, construct: String) {
    val scoped = isLocallyScoped()
    val readsLocal = (scoped || isAnonymousObjectMethod) && capturedLocals().isNotEmpty()
    val readsReceiver = (scoped || isInOuterReceiverScope()) && enclosingReceiverReads().isNotEmpty()
    if (readsLocal || readsReceiver) {
        throw UnsupportedFeatureException(source, "$construct that reads a captured variable")
    }
}

/** Rejects captures that cannot be represented by a stable variable at method entry. */
internal fun FirFunction.rejectUnsupportedBodyCaptures(source: KtSourceElement?, pure: Boolean, scope: CaptureScope?) {
    if (pure) rejectCaptureReads(source, "a `@Pure` function")
    if (scope == null && isAnonymousObjectMethod && capturedLocals().isNotEmpty()) {
        throw UnsupportedFeatureException(source, "an anonymous object method embedded without its capture scope")
    }
}

/** Throws when the contract of the locally scoped [this] reads a value it captures, at its source when it is [registered]. */
@OptIn(SymbolInternals::class)
fun FirFunctionSymbol<*>.rejectContractCaptureReads(registered: FirBasedSymbol<*>?) {
    if (fir.contractReadsCapture()) {
        throw UnsupportedFeatureException(source.takeIf { this == registered }, "a contract that reads a captured variable")
    }
}

/** Adds the facts of [scope] to the creation-path facts of [this] body context. */
fun StmtConversionContext.withCaptureFacts(scope: CaptureScope?): StmtConversionContext =
    if (scope == null) this else (this as StmtConverter).copy(creationPathFacts = creationPathFacts + scope.facts())
