/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.common

import org.jetbrains.kotlin.fir.declarations.FirFile
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.getAnnotationByClassId
import org.jetbrains.kotlin.fir.declarations.getStringArgument
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.extensions.FirDeclarationPredicateRegistrar
import org.jetbrains.kotlin.fir.extensions.FirExtensionSessionComponent
import org.jetbrains.kotlin.fir.extensions.predicate.LookupPredicate
import org.jetbrains.kotlin.fir.extensions.predicateBasedProvider
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.scopes.getDeclaredConstructors
import org.jetbrains.kotlin.fir.scopes.unsubstitutedScope
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.*
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name

private fun annotationId(name: String) = ClassId.topLevel(FqName("org.jetbrains.kotlin.formver.plugin.$name"))
val externalSpecId = annotationId("ExternalSpec")
val externalFunctionId = annotationId("ExternalFunction")
val externalConstructorId = annotationId("ExternalConstructor")
val externalPropertyId = annotationId("ExternalProperty")
val externalMemberId = annotationId("ExternalMember")

/**
 * A binding failure, or a binding to a declaration that SnaKt verified, attached to [symbol], a source declaration of
 * the session whose registry found it, so that the checkers of that session reach it.
 */
data class ExternalSpecificationError(val symbol: FirBasedSymbol<*>, val condition: KotlinCondition.ExternalSpec)

/** Which external specification models a callable: one that the user supplies, one that SnaKt bundles, or none. */
enum class CalleeModel { USER, BUNDLED, NONE }

/** A function's external specification and the origin of that specification. */
data class FunctionBinding(val model: FirFunctionSymbol<*>, val kind: CalleeModel) {
    val userModel: FirFunctionSymbol<*>? get() = model.takeIf { kind == CalleeModel.USER }
}

/** Session-local bindings; all analyses see the same resolved declarations. */
@OptIn(DirectDeclarationsAccess::class, SymbolInternals::class, ScopeFunctionRequiresPrewarm::class)
class ExternalSpecificationRegistry(session: FirSession, private val sources: ExternalSpecSources) : FirExtensionSessionComponent(session) {
    override val componentClass = ExternalSpecificationRegistry::class

    private val predicate = LookupPredicate.create {
        annotated(externalSpecId.asSingleFqName()) or annotated(externalFunctionId.asSingleFqName()) or
            annotated(externalPropertyId.asSingleFqName()) or annotated(externalMemberId.asSingleFqName()) or
            annotated(externalConstructorId.asSingleFqName())
    }

    override fun FirDeclarationPredicateRegistrar.registerPredicates() {
        register(predicate)
    }

    private val classes = linkedMapOf<FirRegularClassSymbol, FirRegularClassSymbol>()
    private val callables = linkedMapOf<FirCallableSymbol<*>, FirCallableSymbol<*>>()
    private val models: MutableSet<FirBasedSymbol<*>> = mutableSetOf()
    private val failures = mutableListOf<ExternalSpecificationError>()
    private val rebindings: MutableList<ExternalSpecificationError> = mutableListOf()
    private var initialized = false

    val errors: List<ExternalSpecificationError>
        get() { initialize(); return failures }

    private val errorsBySymbol by lazy { errors.groupBy { it.symbol } }

    fun errorsOf(symbol: FirBasedSymbol<*>): List<ExternalSpecificationError> = errorsBySymbol[symbol].orEmpty()

    private val rebindingsBySymbol by lazy { initialize(); rebindings.groupBy { it.symbol } }

    /** The bindings of the model [symbol] to a declaration that SnaKt verified, which the model's contract replaces. */
    fun rebindingsOf(symbol: FirBasedSymbol<*>): List<ExternalSpecificationError> = rebindingsBySymbol[symbol].orEmpty()

    /** The trusted assumption that the binding of [target], a bound dependency class or callable, makes. */
    fun bindingAssumption(target: FirBasedSymbol<*>): TrustedAssumption {
        initialize()
        val declaration = when (target) {
            is FirCallableSymbol<*> -> target.unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides().let {
                if (it is FirPropertyAccessorSymbol) it.propertySymbol else it
            }
            else -> target
        }
        val (model, name) = when (declaration) {
            is FirRegularClassSymbol -> classes[declaration] to declaration.classId.asSingleFqName().asString()
            is FirCallableSymbol<*> -> modelCallable(declaration) to declaration.trustName
            else -> null to null
        }
        checkNotNull(model) { "$target has no external binding." }
        val kind = when {
            declaration.isVerified() -> TrustedAssumption.Kind.REBINDS_VERIFIED
            isBundledModel(model) -> TrustedAssumption.Kind.BUNDLED_SPEC
            else -> TrustedAssumption.Kind.USER_SPEC
        }
        return TrustedAssumption(kind, name!!)
    }

    fun modelClass(symbol: FirRegularClassSymbol): FirRegularClassSymbol? {
        initialize()
        return classes[symbol]
    }

    fun calleeModel(symbol: FirCallableSymbol<*>): CalleeModel {
        initialize()
        return modelCallable(symbol)?.let(::modelKind) ?: CalleeModel.NONE
    }

    fun functionBinding(symbol: FirFunctionSymbol<*>): FunctionBinding? {
        initialize()
        val model = modelCallable(symbol) ?: return null
        return FunctionBinding(model as FirFunctionSymbol<*>, modelKind(model))
    }

    private fun modelKind(model: FirCallableSymbol<*>): CalleeModel =
        if (isBundledModel(model)) CalleeModel.BUNDLED else CalleeModel.USER

    private fun isBundledModel(model: FirBasedSymbol<*>): Boolean =
        containerFile(model)?.sourceFile?.path?.let(sources::isBundled) == true

    /** Whether a dependency receiver class has a bound extension contract. */
    fun hasExtensionModel(receiver: ConeKotlinType): Boolean {
        initialize()
        val receiverClass = receiver.classId ?: return false
        return callables.keys.any { it.resolvedReceiverTypeRef?.coneType?.classId == receiverClass }
    }

    fun isSpecificationFile(path: String?): Boolean = sources.isExternalSpec(path)

    /** Whether [symbol] is declared in an external specification file. */
    fun isSpecificationDeclaration(symbol: FirBasedSymbol<*>): Boolean =
        containerFile(symbol)?.let { sources.isExternalSpec(it) } == true

    fun isModel(symbol: FirBasedSymbol<*>): Boolean {
        initialize()
        return symbol in models
    }

    /**
     * The model bound to [symbol], or null when [symbol] is not bound. A constructor binds to a top-level function;
     * other bindings preserve symbol kind.
     */
    fun modelSymbol(symbol: FirBasedSymbol<*>): FirBasedSymbol<*>? {
        initialize()
        return when (symbol) {
            is FirValueParameterSymbol -> {
                val owner = symbol.containingDeclarationSymbol as? FirCallableSymbol<*> ?: return null
                val model = modelCallable(owner) ?: return null
                val index = (owner as FirFunctionSymbol<*>).valueParameterSymbols.indexOf(symbol)
                (model as FirFunctionSymbol<*>).valueParameterSymbols[index]
            }
            is FirReceiverParameterSymbol -> {
                val owner = symbol.containingDeclarationSymbol as? FirCallableSymbol<*> ?: return null
                modelCallable(owner)?.let { checkNotNull(it.receiverParameterSymbol) { "Bound model $it has no receiver." } }
            }
            is FirCallableSymbol<*> -> modelCallable(symbol)
            // Classes are bound through modelClass, whose models are interfaces rather than class substitutes.
            else -> null
        }
    }

    private val targets by lazy { initialize(); callables.entries.associate { (target, model) -> model to target } }

    /** The declaration that the model [symbol] is bound to, or null when [symbol] is not a bound model. */
    fun boundTarget(symbol: FirCallableSymbol<*>): FirCallableSymbol<*>? = targets[symbol]

    private fun modelCallable(symbol: FirCallableSymbol<*>): FirCallableSymbol<*>? =
        callables[symbol.unwrapUseSiteSubstitutionOverrides().unwrapFakeOverrides()]

    private fun FirBasedSymbol<*>.bindingName(id: ClassId): String? {
        // This lookup is shared by declarations carrying different binding annotations.
        val annotation = getAnnotationByClassId(id, session) ?: return null
        val name = annotation.getStringArgument(Name.identifier("target"))
        if (name == null) {
            fail(this, ExternalSpecRule.MISSING_TARGET_ARGUMENT, id.shortClassName.asString())
            return null
        }
        if (name.split('.').any { !Name.isValidIdentifier(it) }) {
            fail(this, ExternalSpecRule.INVALID_TARGET_NAME, name)
            return null
        }
        return name
    }

    private fun containerFile(symbol: FirBasedSymbol<*>): FirFile? = when (symbol) {
        is FirClassLikeSymbol<*> -> symbol.moduleData.session.firProvider.getFirClassifierContainerFileIfAny(symbol)
        is FirCallableSymbol<*> -> symbol.moduleData.session.firProvider.getFirCallableContainerFile(symbol)
        else -> null
    }

    private fun FirBasedSymbol<*>.sourceName(): String = when (this) {
        is FirClassLikeSymbol<*> -> classId.asSingleFqName().asString()
        is FirCallableSymbol<*> -> callableId?.asSingleFqName()?.asString() ?: toString()
        else -> toString()
    }

    private fun fail(symbol: FirBasedSymbol<*>, rule: ExternalSpecRule, target: String? = null) {
        val condition = KotlinCondition.ExternalSpec(rule, target)
        // Every failing symbol comes from this session's sources; one without a source would have no checker to report it.
        check(symbol.origin == FirDeclarationOrigin.Source && symbol.source != null) {
            "External specification error on a non-source declaration $symbol: $condition"
        }
        failures += ExternalSpecificationError(symbol, condition)
    }

    // SnaKt verifies a property through its accessors, which carry the mark.
    private fun FirBasedSymbol<*>.isVerified(): Boolean =
        listOfNotNull(this, (this as? FirPropertySymbol)?.getterSymbol, (this as? FirPropertySymbol)?.setterSymbol)
            .any { it.getAnnotationByClassId(verifiedId, session) != null }

    private fun rebinds(model: FirBasedSymbol<*>, target: FirBasedSymbol<*>) {
        if (!target.isVerified()) return
        val condition = KotlinCondition.ExternalSpec(ExternalSpecRule.VERIFIED_TARGET, target.sourceName())
        rebindings += ExternalSpecificationError(model, condition)
    }

    private fun initialize() {
        if (initialized) return
        initialized = true
        // In a multiplatform compilation the specifications sit in the common fragment that the others depend on.
        val sessions = listOf(session) + session.moduleData.allDependsOnDependencies.map { it.session }
        val declarations = sessions.flatMap { it.predicateBasedProvider.getSymbolsByPredicate(predicate) }.filter { symbol ->
            val file = containerFile(symbol)
            if (file != null && sources.isExternalSpec(file)) true
            else { fail(symbol, ExternalSpecRule.OUTSIDE_SPECIFICATION_INPUTS, symbol.sourceName()); false }
        }
        bindClasses(declarations.filterIsInstance<FirRegularClassSymbol>())
        for (model in declarations.filterIsInstance<FirNamedFunctionSymbol>()) {
            val name = model.bindingName(externalFunctionId) ?: continue
            if (model.dispatchReceiverType != null) {
                fail(model, ExternalSpecRule.MODEL_NOT_TOP_LEVEL)
                continue
            }
            val fqName = FqName(name)
            val candidates = session.symbolProvider.getTopLevelFunctionSymbols(fqName.parent(), fqName.shortName())
                .filter { matches(model, it) }
            bind(model, candidates, name)
        }
        for (model in declarations.filterIsInstance<FirNamedFunctionSymbol>()) {
            val name = model.bindingName(externalConstructorId) ?: continue
            bindConstructor(model, name)
        }
        for (model in declarations.filterIsInstance<FirPropertySymbol>()) {
            val name = model.bindingName(externalPropertyId) ?: continue
            if (model.dispatchReceiverType != null) {
                fail(model, ExternalSpecRule.MODEL_NOT_TOP_LEVEL)
                continue
            }
            val fqName = FqName(name)
            val candidates = session.symbolProvider.getTopLevelPropertySymbols(fqName.parent(), fqName.shortName())
                .filter { matches(model, it) }
            bind(model, candidates, name)
        }
        for (member in declarations.filterIsInstance<FirCallableSymbol<*>>()) {
            val owner = member.getContainingClassSymbol()
            if (member.getAnnotationByClassId(externalMemberId, session) != null &&
                owner?.getAnnotationByClassId(externalSpecId, session) == null) {
                fail(member, ExternalSpecRule.MEMBER_OUTSIDE_CLASS_MODEL)
            }
        }
        if (failures.isNotEmpty()) {
            rebindings.clear()
            classes.clear()
            callables.clear()
            models.clear()
        }
    }

    /** Installs a class binding only once it passes every check, so a rejected model binds no members. */
    private fun bindClasses(holders: List<FirRegularClassSymbol>) {
        val pending = linkedMapOf<FirRegularClassSymbol, FirRegularClassSymbol>()
        for (model in holders) {
            val name = model.bindingName(externalSpecId) ?: continue
            val candidates = resolveClasses(name)
            val target = candidates.singleOrNull()
            when {
                model.classKind != ClassKind.INTERFACE -> fail(model, ExternalSpecRule.CLASS_MODEL_NOT_INTERFACE)
                candidates.size > 1 -> fail(model, ExternalSpecRule.AMBIGUOUS_CLASS, name)
                target == null -> fail(model, ExternalSpecRule.UNRESOLVED_CLASS, name)
                target.origin == FirDeclarationOrigin.Source -> fail(model, ExternalSpecRule.SOURCE_TARGET, name)
                pending.containsKey(target) -> fail(model, ExternalSpecRule.DUPLICATE_CLASS, name)
                model.typeParameterSymbols.size != target.typeParameterSymbols.size -> fail(model, ExternalSpecRule.TYPE_PARAMETERS, name)
                else -> pending[target] = model
            }
        }
        // Bounds may mention any pending model, so they are compared once every candidate binding is known.
        classes.putAll(pending)
        val valid = pending.filter { (target, model) ->
            sameTypeParameters(model.typeParameterSymbols, target.typeParameterSymbols).also { same ->
                if (!same) fail(model, ExternalSpecRule.TYPE_PARAMETER_BOUNDS, target.classId.asString())
            }
        }
        classes.clear()
        classes.putAll(valid)
        models += valid.values
        for ((target, model) in valid) {
            rebinds(model, target)
            bindMembers(target, model)
        }
    }

    private fun bindConstructor(model: FirNamedFunctionSymbol, name: String) {
        if (model.dispatchReceiverType != null || model.resolvedReceiverTypeRef != null) {
            fail(model, ExternalSpecRule.MODEL_NOT_TOP_LEVEL)
            return
        }
        val targets = resolveClasses(name)
        val target = targets.singleOrNull()
        if (target == null) {
            fail(model, if (targets.isEmpty()) ExternalSpecRule.UNRESOLVED_CLASS else ExternalSpecRule.AMBIGUOUS_CLASS, name)
            return
        }
        val classModel = classes[target]
        if (classModel == null || !constructorResultMatches(model, classModel)) {
            fail(model, ExternalSpecRule.CONSTRUCTOR_RESULT, "$name -> ${model.resolvedReturnType.renderReadable()}")
            return
        }
        if (!sameTypeParameters(model.typeParameterSymbols, target.typeParameterSymbols)) {
            fail(model, ExternalSpecRule.TYPE_PARAMETER_BOUNDS, name)
            return
        }
        val params = model.typeParameterSymbols.zip(target.typeParameterSymbols).toMap()
        val scope = target.unsubstitutedScope(session, ScopeSession(), false, org.jetbrains.kotlin.fir.declarations.FirResolvePhase.BODY_RESOLVE)
        val candidates = scope.getDeclaredConstructors().filter { constructor ->
            constructor.resolvedStatus.visibility == org.jetbrains.kotlin.descriptors.Visibilities.Public &&
                constructor.contextParameterSymbols.isEmpty() && model.contextParameterSymbols.isEmpty() && !model.resolvedStatus.isSuspend &&
                model.valueParameterSymbols.size == constructor.valueParameterSymbols.size &&
                model.valueParameterSymbols.zip(constructor.valueParameterSymbols).all { (own, theirs) ->
                    own.isVararg == theirs.isVararg && sameType(own.resolvedReturnType, theirs.resolvedReturnType, params)
                }
        }
        bind(model, candidates, name)
    }

    private fun constructorResultMatches(model: FirNamedFunctionSymbol, classModel: FirRegularClassSymbol): Boolean {
        val result = model.resolvedReturnType
        return !result.isMarkedNullable && result.classId == classModel.classId &&
            result.typeArguments.size == model.typeParameterSymbols.size &&
            result.typeArguments.zip(model.typeParameterSymbols).all { (argument, parameter) ->
                argument.kind == ProjectionKind.INVARIANT && argument.type?.isMarkedNullable == false &&
                    (argument.type as? ConeTypeParameterType)?.lookupTag?.symbol == parameter
            }
    }

    private fun resolveClasses(name: String): List<FirRegularClassSymbol> {
        val candidates = mutableListOf<FirRegularClassSymbol>()
        val parts = name.split('.')
        for (split in parts.size - 1 downTo 0) {
            val id = ClassId(FqName(parts.take(split).joinToString(".")), FqName(parts.drop(split).joinToString(".")), false)
            // Each split probes a package/nested-class interpretation; the caller diagnoses the final candidate set.
            (session.symbolProvider.getClassLikeSymbolByClassId(id) as? FirRegularClassSymbol)?.let { candidates += it }
        }
        return candidates.distinct()
    }

    private fun bindMembers(target: FirRegularClassSymbol, model: FirRegularClassSymbol) {
        val scope = target.unsubstitutedScope(session, ScopeSession(), false, org.jetbrains.kotlin.fir.declarations.FirResolvePhase.BODY_RESOLVE)
        for (member in model.declarationSymbols) {
            if (member !is FirCallableSymbol<*>) {
                fail(member, ExternalSpecRule.UNSUPPORTED_MEMBER)
                continue
            }
            // Ghost observers belong to the model's verification view and have no dependency member.
            if (member.getAnnotationByClassId(annotationId("GhostObserver"), session) != null) {
                models += member
                continue
            }
            // Laws and contract holders are specification declarations, not dependency members.
            if (member.getAnnotationByClassId(annotationId("Law"), session) != null ||
                member.getAnnotationByClassId(annotationId("SpecOf"), session) != null) continue
            val name = Name.identifier(member.bindingName(externalMemberId) ?: member.name.asString())
            val candidates = mutableListOf<FirCallableSymbol<*>>()
            val callable: FirCallableSymbol<*> = member
            when (member) {
                is FirNamedFunctionSymbol -> scope.processFunctionsByName(name) { if (matches(callable, it)) candidates += it }
                is FirPropertySymbol -> scope.processPropertiesByName(name) { if (it is FirPropertySymbol && matches(callable, it)) candidates += it }
                else -> { fail(member, ExternalSpecRule.UNSUPPORTED_MEMBER); continue }
            }
            bind(member, candidates, "${target.classId}.$name")
        }
    }

    private fun bind(model: FirCallableSymbol<*>, candidates: List<FirCallableSymbol<*>>, name: String) {
        val target = candidates.singleOrNull()?.unwrapFakeOverrides()
        when {
            target == null -> fail(model, ExternalSpecRule.NO_COMPATIBLE_TARGET, name)
            target.origin == FirDeclarationOrigin.Source -> fail(model, ExternalSpecRule.SOURCE_TARGET, name)
            callables.containsKey(target) -> fail(model, ExternalSpecRule.DUPLICATE_MEMBER, name)
            else -> {
                callables[target] = model
                models += model
                rebinds(model, target)
                if (target is FirPropertySymbol && model is FirPropertySymbol) {
                    // Field-only dependency properties have no accessor symbols; the property binding supplies metadata.
                    target.getterSymbol?.let { getter ->
                        val sourceGetter = checkNotNull(model.getterSymbol)
                        callables[getter] = sourceGetter
                        models += sourceGetter
                    }
                    target.setterSymbol?.takeIf { model.isVar }?.let { setter ->
                        val sourceSetter = checkNotNull(model.setterSymbol)
                        callables[setter] = sourceSetter
                        models += sourceSetter
                    }
                }
            }
        }
    }

    private fun matches(model: FirCallableSymbol<*>, target: FirCallableSymbol<*>): Boolean {
        // Consumers substitute a model for its target symbol, so both must be the same kind of declaration.
        if (model::class != target::class) return false
        if (!sameTypeParameters(model.typeParameterSymbols, target.typeParameterSymbols)) return false
        if (model.contextParameterSymbols.isNotEmpty() || target.contextParameterSymbols.isNotEmpty()) return false
        val params = model.typeParameterSymbols.zip(target.typeParameterSymbols).toMap()
        if (!sameType(model.resolvedReturnType, target.resolvedReturnType, params)) return false
        val receiver = model.resolvedReceiverTypeRef?.coneType
        val targetReceiver = target.resolvedReceiverTypeRef?.coneType
        if ((receiver == null) != (targetReceiver == null)) return false
        if (receiver != null && !sameType(receiver, targetReceiver!!, params)) return false
        return when {
            model is FirNamedFunctionSymbol && target is FirNamedFunctionSymbol ->
                model.resolvedStatus.isSuspend == target.resolvedStatus.isSuspend &&
                    model.valueParameterSymbols.size == target.valueParameterSymbols.size &&
                    model.valueParameterSymbols.zip(target.valueParameterSymbols).all { (a, b) ->
                        a.isVararg == b.isVararg && sameType(a.resolvedReturnType, b.resolvedReturnType, params)
                    }
            model is FirPropertySymbol && target is FirPropertySymbol ->
                (model.isVar == target.isVar || !model.isVar &&
                    target.setterSymbol?.resolvedStatus?.visibility == org.jetbrains.kotlin.descriptors.Visibilities.Private) &&
                    sameAccessorKind(model.getterSymbol, target.getterSymbol) &&
                    (!model.isVar || sameAccessorKind(model.setterSymbol, target.setterSymbol))
            else -> false
        }
    }

    // A field-only target has no accessor to bind; any target accessor needs a model accessor of the same kind.
    private fun sameAccessorKind(model: FirPropertyAccessorSymbol?, target: FirPropertyAccessorSymbol?): Boolean =
        target == null || model != null && model::class == target::class

    private fun sameTypeParameters(own: List<FirTypeParameterSymbol>, target: List<FirTypeParameterSymbol>): Boolean {
        if (own.size != target.size) return false
        val params = own.zip(target).toMap()
        return own.zip(target).all { (a, b) ->
            a.variance == b.variance && a.isReified == b.isReified &&
                a.resolvedBounds.size == b.resolvedBounds.size &&
                a.resolvedBounds.all { bound -> b.resolvedBounds.any { sameType(bound.coneType, it.coneType, params) } }
        }
    }

    // A failed signature comparison excludes a candidate; bind reports an empty or ambiguous candidate set.
    private fun sameType(a: ConeKotlinType, b: ConeKotlinType, params: Map<FirTypeParameterSymbol, FirTypeParameterSymbol>): Boolean {
        if (a.isMarkedNullable != b.isMarkedNullable) return false
        if (a is ConeTypeParameterType && b is ConeTypeParameterType) {
            val own = a.lookupTag.symbol
            val theirs = b.lookupTag.symbol
            if (params[own] == theirs || own == theirs) return true
            return classes.any { (target, model) ->
                model.typeParameterSymbols.indexOf(own).let { index -> index >= 0 && target.typeParameterSymbols.getOrNull(index) == theirs }
            }
        }
        val ownId = a.classId ?: return false
        val targetId = classes.entries.firstOrNull { it.value.classId == ownId }?.key?.classId ?: ownId
        if (targetId != b.classId || a.typeArguments.size != b.typeArguments.size) return false
        return a.typeArguments.zip(b.typeArguments).all { (own, theirs) ->
            if (own === ConeStarProjection || theirs === ConeStarProjection) own === theirs
            else own.kind == theirs.kind && sameType(own.type!!, theirs.type!!, params)
        }
    }
}

private val externalRegistryAccessor = FirSession.nullableSessionComponentAccessor<ExternalSpecificationRegistry>()
/** Sessions without this component have no external bindings to consume or diagnose. */
val FirSession.externalSpecifications: ExternalSpecificationRegistry? by externalRegistryAccessor

/** Loaded specification bodies describe trusted contracts and carry no implementation-checking obligations. */
fun FirSession.isExternalSpecificationFile(path: String?): Boolean = externalSpecifications?.isSpecificationFile(path) == true

/** The source declaration whose verification metadata applies to this dependency symbol. */
fun FirBasedSymbol<*>.externalSpecificationSymbol(session: FirSession): FirBasedSymbol<*> =
    session.externalSpecifications?.modelSymbol(this) ?: this

/** Constructor models are functions; callers consume their function metadata rather than construction facts. */
fun FirFunctionSymbol<*>.externalSpecificationSymbol(session: FirSession): FirFunctionSymbol<*> =
    (this as FirBasedSymbol<*>).externalSpecificationSymbol(session) as FirFunctionSymbol<*>

fun FirCallableSymbol<*>.externalSpecificationSymbol(session: FirSession): FirCallableSymbol<*> =
    (this as FirBasedSymbol<*>).externalSpecificationSymbol(session) as FirCallableSymbol<*>

fun FirVariableSymbol<*>.externalSpecificationSymbol(session: FirSession): FirVariableSymbol<*> =
    (this as FirBasedSymbol<*>).externalSpecificationSymbol(session) as FirVariableSymbol<*>

fun FirPropertySymbol.externalSpecificationSymbol(session: FirSession): FirPropertySymbol =
    (this as FirBasedSymbol<*>).externalSpecificationSymbol(session) as FirPropertySymbol

fun FirReceiverParameterSymbol.externalSpecificationSymbol(session: FirSession): FirReceiverParameterSymbol =
    (this as FirBasedSymbol<*>).externalSpecificationSymbol(session) as FirReceiverParameterSymbol

/** Which external specification models [this] callable; a model itself has none. */
fun FirCallableSymbol<*>.calleeModel(session: FirSession): CalleeModel =
    session.externalSpecifications?.calleeModel(this) ?: CalleeModel.NONE

/** Whether [this] library callable is bound to a model in a specification that the user supplies. */
fun FirCallableSymbol<*>.hasUserModel(session: FirSession): Boolean = calleeModel(session) == CalleeModel.USER

/** How the trust report names a callable: its id, parameter types and result type, with an extension receiver as `this`. */
val FirCallableSymbol<*>.trustName: String
    get() {
        val receiver = listOfNotNull(resolvedReceiverTypeRef?.coneType?.let { "this: ${it.renderReadable()}" })
        val parameters = receiver + (this as? FirFunctionSymbol<*>)?.valueParameterSymbols.orEmpty()
            .map { it.resolvedReturnType.renderReadable() }
        return "${callableId?.asSingleFqName() ?: name}(${parameters.joinToString(", ")}): ${resolvedReturnType.renderReadable()}"
    }
