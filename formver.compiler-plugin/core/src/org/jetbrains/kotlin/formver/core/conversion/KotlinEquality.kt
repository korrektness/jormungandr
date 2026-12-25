/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.formver.common.hasUserModel
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.fir.analysis.checkers.unsubstitutedScope
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.getSealedClassInheritors
import org.jetbrains.kotlin.fir.declarations.utils.isData
import org.jetbrains.kotlin.fir.declarations.utils.isExpect
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isInlineOrValue
import org.jetbrains.kotlin.fir.declarations.utils.correspondingValueParameterFromPrimaryConstructor
import org.jetbrains.kotlin.fir.declarations.utils.isSealed
import org.jetbrains.kotlin.fir.expressions.FirEqualityOperatorCall
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirLiteralExpression
import org.jetbrains.kotlin.fir.expressions.FirResolvedQualifier
import org.jetbrains.kotlin.fir.expressions.FirTypeOperatorCall
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.resolve.defaultType
import org.jetbrains.kotlin.fir.resolve.symbol
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.scopes.ScopeFunctionRequiresPrewarm
import org.jetbrains.kotlin.fir.scopes.processAllFunctions
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.types.*
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.common.isLibraryDeclaration
import org.jetbrains.kotlin.formver.core.domains.DeclaredEquality
import org.jetbrains.kotlin.formver.core.domains.GeneratedEquality
import org.jetbrains.kotlin.formver.core.domains.StructuralEquality
import org.jetbrains.kotlin.formver.core.embeddings.callables.FunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.LawfulHash
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.core.embeddings.properties.ClassPropertyAccess
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomGetter
import org.jetbrains.kotlin.formver.core.embeddings.types.*
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.readonly.plugin.isLawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulEquality
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulTypeParameters
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.types.AbstractTypeChecker
import org.jetbrains.kotlin.types.ConstantValueKind
import org.jetbrains.kotlin.util.OperatorNameConventions

/** What Kotlin `a == b` does, given the static type of `a`. */
private sealed interface EqualityKind {
    /** The values are injected into `Ref` one-to-one, so equal values are equal references. */
    data object Value : EqualityKind

    /** `equals` is `Any.equals` or `Enum.equals` for every value of the type. */
    data object Identity : EqualityKind

    /** The generated `equals` of the source data class [cls]. */
    data class Structural(val cls: FirRegularClassSymbol) : EqualityKind

    /** The source member [equals], called through its specification. */
    data class Declared(val equals: FirNamedFunctionSymbol) : EqualityKind

    data object Floating : EqualityKind

    /** The `equals` of a `@LawfulEquality` type parameter: an equivalence relation that never changes. */
    data object Lawful : EqualityKind

    /** An `equals` the conversion does not know. */
    data object Dynamic : EqualityKind
}

private val valuePretypes = setOf(
    UnitTypeEmbedding, NothingTypeEmbedding, IntTypeEmbedding, LongTypeEmbedding, ShortTypeEmbedding,
    ByteTypeEmbedding, UByteTypeEmbedding, UShortTypeEmbedding, UIntTypeEmbedding, ULongTypeEmbedding, BooleanTypeEmbedding,
    CharTypeEmbedding, StringTypeEmbedding, MultisetTypeEmbedding, IterationSequenceTypeEmbedding,
)

/** `Any?.hashCode()` of the standard library. */
private val nullableHashCodeId = CallableId(StandardClassIds.BASE_KOTLIN_PACKAGE, OperatorNameConventions.HASH_CODE)

private val unsignedPretypes = setOf(UByteTypeEmbedding, UShortTypeEmbedding, UIntTypeEmbedding, ULongTypeEmbedding)

/** The classes whose values are injected into `Ref` and boxed on the JVM. */
private val injectedClassIds = listOf(
    StandardClassIds.Int, StandardClassIds.Long, StandardClassIds.Short, StandardClassIds.Byte,
    StandardClassIds.Char, StandardClassIds.Boolean, StandardClassIds.String,
    StandardClassIds.UByte, StandardClassIds.UShort, StandardClassIds.UInt, StandardClassIds.ULong,
    StandardClassIds.Double, StandardClassIds.Float,
)

/**
 * Kotlin `a == b` for the [call] that compares [left] and [right]: a call of `a.equals(b)`, or `b === null` when `a`
 * is null. See the equality section of SPECIFICATIONS.md.
 */
internal fun StmtConversionContext.convertEquality(
    call: FirEqualityOperatorCall, left: ExpEmbedding, right: ExpEmbedding,
): ExpEmbedding {
    val (leftArg, rightArg) = call.arguments
    if (leftArg.isNullLiteral() || rightArg.isNullLiteral()) return EqCmp(left, right)
    val leftType = leftArg.resolvedType
    if (leftType.isFloating() && rightArg.resolvedType.isFloating()) {
        return primitiveFloatingEquality(leftArg, rightArg, left, right)
    }
    val kind = equalityKind(leftType)
    if (kind == EqualityKind.Identity) singletonOperand(call)?.let { return Is(left, it) }
    if (kind == EqualityKind.Value || kind == EqualityKind.Identity) return EqCmp(left, right)
    registerLawfulClassArguments(leftType)
    val owned = ownsBefore(call, leftArg) || ownsBefore(call, rightArg)
    return EqualityLowering(this, call, maySpecifyUnknown = isModelElement(leftType))
        .lower(kind, left, right, leftType.isMarkedOrFlexiblyNullable, owned)
}

/**
 * The rejection reason for executed `a === b` when both operands may hold one injected type.
 * Specification evaluation compares model references; see SPECIFICATIONS.md, "Equality".
 */
internal fun StmtConversionContext.identityExecutionRejection(call: FirEqualityOperatorCall): String? {
    val (left, right) = call.arguments.map { it.resolvedType }
    if (isModelElement(left) && isModelElement(right)) return null
    val shared = injectedClassIds.firstOrNull { id ->
        val injected = id.constructClassLikeType()
        mayHold(left, injected) && mayHold(right, injected)
    } ?: return null
    return "`===` on operands that may both hold a boxed ${shared.shortClassName}"
}

private fun StmtConversionContext.isModelElement(type: ConeKotlinType): Boolean {
    val parameter = type.lowerBoundIfFlexible() as? ConeTypeParameterType ?: return false
    val owner = parameter.lookupTag.symbol.containingDeclarationSymbol
    return session.externalSpecifications?.isSpecificationDeclaration(owner) == true
}

private fun StmtConversionContext.mayHold(type: ConeKotlinType, injected: ConeKotlinType): Boolean = when (type) {
    is ConeFlexibleType -> mayHold(type.upperBound, injected)
    is ConeDefinitelyNotNullType -> mayHold(type.original, injected)
    is ConeIntersectionType -> type.intersectedTypes.all { mayHold(it, injected) }
    is ConeTypeParameterType ->
        type.lookupTag.symbol.resolvedBounds.all { mayHold(it.coneType, injected) }
    else -> AbstractTypeChecker.isSubtypeOf(
        session.typeContext, injected, type.fullyExpandedType(session).withNullability(true, session.typeContext),
    )
}

private fun FirExpression.isNullLiteral(): Boolean = this is FirLiteralExpression && kind == ConstantValueKind.Null

private fun boundsOf(expanded: ConeKotlinType): List<ConeKotlinType>? = when (expanded) {
    is ConeTypeParameterType -> expanded.lookupTag.symbol.resolvedBounds.map { it.coneType }
    is ConeDefinitelyNotNullType -> listOf(expanded.original)
    is ConeIntersectionType -> expanded.intersectedTypes.toList()
    else -> null
}

private fun ProgramConversionContext.equalityKind(type: ConeKotlinType): EqualityKind {
    val expanded = type.fullyExpandedType(session).lowerBoundIfFlexible()
    if (expanded is ConeClassLikeType && embedType(expanded).pretype in valuePretypes) return EqualityKind.Value
    // Every value of a type parameter is a value of each bound, so a bound with value or identity equality decides it.
    val bounds = boundsOf(expanded)
    if (bounds != null) {
        val kinds = bounds.map { equalityKind(it) }
        val lawful = expanded is ConeTypeParameterType && expanded.lookupTag.symbol.isLawfulEquality(session)
        return kinds.firstOrNull { it == EqualityKind.Value || it == EqualityKind.Identity || it == EqualityKind.Floating }
            ?: EqualityKind.Lawful.takeIf { lawful || it in kinds } ?: EqualityKind.Dynamic
    }
    val cls = expanded.toRegularClassSymbol(session) ?: return EqualityKind.Dynamic
    if (expanded.isFloating()) {
        typeResolver.floatingTypes[embedType(expanded).getNonNullable()] = cls.classId
        return EqualityKind.Floating
    }
    return classEqualityKind(cls)
}

private fun ProgramConversionContext.equalsImplementation(cls: FirRegularClassSymbol): FirNamedFunctionSymbol =
    memberImplementation(cls, OperatorNameConventions.EQUALS) {
        it.valueParameterSymbols.size == 1 && it.valueParameterSymbols.single().resolvedReturnType.isNullableAny
    }

private fun ProgramConversionContext.hashCodeImplementation(cls: FirRegularClassSymbol): FirNamedFunctionSymbol =
    memberImplementation(cls, OperatorNameConventions.HASH_CODE) { it.valueParameterSymbols.isEmpty() }

/**
 * The member of `Any` with [name] that instances of exactly [cls] run. The scope of a class may name `Any`'s declaration for
 * a member that both a superclass and an interface supply, so the superclasses decide whether it is overridden.
 */
@OptIn(ScopeFunctionRequiresPrewarm::class)
private fun ProgramConversionContext.memberImplementation(
    cls: FirRegularClassSymbol, name: Name, matches: (FirNamedFunctionSymbol) -> Boolean,
): FirNamedFunctionSymbol {
    val candidates = mutableListOf<FirNamedFunctionSymbol>()
    context(checkerContext) {
        cls.unsubstitutedScope().processFunctionsByName(name) { if (it.receiverParameterSymbol == null && matches(it)) candidates += it }
    }
    val member = candidates.single().unwrapFakeOverrides()
    if (member.callableId.classId != StandardClassIds.Any) return member
    val superclass = cls.resolvedSuperTypes.mapNotNull { it.toRegularClassSymbol(session) }.firstOrNull { it.classKind == ClassKind.CLASS }
    return superclass?.let { memberImplementation(it, name, matches) } ?: member
}

private fun ProgramConversionContext.classEqualityKind(cls: FirRegularClassSymbol): EqualityKind {
    // The `actual` class may override `equals`.
    if (cls.isExpect) return EqualityKind.Dynamic
    val implementation = equalsImplementation(cls)
    val declaringClass = implementation.callableId.classId
    val isSource = cls.origin == FirDeclarationOrigin.Source
    return when {
        cls.isData && (declaringClass == StandardClassIds.Any || declaringClass == cls.classId &&
                implementation.origin != FirDeclarationOrigin.Source) ->
            if (isSource) EqualityKind.Structural(cls) else EqualityKind.Dynamic
        declaringClass == StandardClassIds.Any || declaringClass == StandardClassIds.Enum ->
            if (hasIdentityEquality(cls, mutableSetOf())) EqualityKind.Identity.also { registerIdentityClass(cls) }
            else EqualityKind.Dynamic
        implementation.origin == FirDeclarationOrigin.Source -> EqualityKind.Declared(implementation)
        else -> EqualityKind.Dynamic
    }
}

private fun ProgramConversionContext.registerIdentityClass(cls: FirRegularClassSymbol) {
    val embedding = embedType(cls.defaultType()).pretype as? ClassTypeEmbedding ?: return
    typeResolver.identityEqualityClasses.add(embedding)
}

/** Whether every value of [cls], including values of its subclasses, has `Any.equals` or `Enum.equals`. */
private fun ProgramConversionContext.hasIdentityEquality(
    cls: FirRegularClassSymbol, visited: MutableSet<FirRegularClassSymbol>,
): Boolean {
    if (!visited.add(cls)) return true
    if (cls.isInlineOrValue || cls.isData || cls.isExpect) return false
    val declaringClass = equalsImplementation(cls).callableId.classId
    if (declaringClass != StandardClassIds.Any && declaringClass != StandardClassIds.Enum) return false
    return when {
        cls.classKind == ClassKind.ENUM_CLASS || cls.classKind == ClassKind.OBJECT -> true
        cls.isSealed -> sealedInheritors(cls).all { it != null && hasIdentityEquality(it, visited) }
        else -> cls.isFinal && cls.classKind == ClassKind.CLASS
    }
}

@OptIn(SymbolInternals::class)
private fun ProgramConversionContext.sealedInheritors(cls: FirRegularClassSymbol): List<FirRegularClassSymbol?> =
    cls.fir.getSealedClassInheritors(session)
        .map { session.symbolProvider.getClassLikeSymbolByClassId(it) as? FirRegularClassSymbol }

/**
 * Whether no value of [type] has a `hashCode` written in source or in a library class, given that its equality is by
 * value, by identity or generated. The `hashCode` that comes with such an equality agrees with it.
 */
private fun ProgramConversionContext.keepsHashCode(type: ConeKotlinType): Boolean {
    val expanded = type.fullyExpandedType(session).lowerBoundIfFlexible()
    boundsOf(expanded)?.let { bounds ->
        return bounds.any { (equalityKind(it) == EqualityKind.Value || equalityKind(it) == EqualityKind.Identity) && keepsHashCode(it) }
    }
    if (equalityKind(expanded) == EqualityKind.Value) return true
    return keepsHashCode(expanded.toRegularClassSymbol(session) ?: return false, mutableSetOf())
}

private fun ProgramConversionContext.keepsHashCode(cls: FirRegularClassSymbol, visited: MutableSet<FirRegularClassSymbol>): Boolean {
    if (!visited.add(cls)) return true
    val implementation = hashCodeImplementation(cls)
    val declaringClass = implementation.callableId.classId
    val generated = cls.isData && declaringClass == cls.classId && implementation.origin != FirDeclarationOrigin.Source
    if (declaringClass != StandardClassIds.Any && declaringClass != StandardClassIds.Enum && !generated) return false
    return !cls.isSealed || sealedInheritors(cls).all { it != null && keepsHashCode(it, visited) }
}

/**
 * The type of the object that [call] compares against on its right, when its `equals` is `Any.equals` or the
 * generated `equals` of a data object. An object has one instance, so a value of that type is equal to the object.
 */
private fun StmtConversionContext.singletonOperand(call: FirEqualityOperatorCall): TypeEmbedding? {
    val qualifier = call.arguments[1] as? FirResolvedQualifier ?: return null
    val cls = qualifier.accessedObjectSymbol ?: return null
    if (cls.isExpect || cls.isInlineOrValue || cls.classId == StandardClassIds.Unit) return null
    val declaringClass = equalsImplementation(cls).callableId.classId
    val generatedEquals = when {
        declaringClass == StandardClassIds.Any -> true
        !cls.isData -> false
        cls.origin == FirDeclarationOrigin.Source -> classEqualityKind(cls) is EqualityKind.Structural
        cls.origin == FirDeclarationOrigin.Library -> declaringClass == cls.classId
        else -> false
    }
    if (!generatedEquals) return null
    return embedType(cls.defaultType())
}

/**
 * Registers the values of [type] with [TypeResolver.fixedEquality] when their `==` is by value, by identity, declared
 * by a `@LawfulEquality` class, or the generated `equals` of a data class whose components are `val`s with such an `==`.
 * A class that overrides only `hashCode` and any other type stay unregistered.
 * A type parameter or intersection registers each of its bounds that qualifies by itself.
 */
internal fun ProgramConversionContext.registerFixedEquality(type: ConeKotlinType) {
    boundsOf(type.fullyExpandedType(session).lowerBoundIfFlexible())?.let { bounds ->
        bounds.forEach { registerFixedEquality(it) }
        return
    }
    when (val kind = equalityKind(type)) {
        EqualityKind.Value, EqualityKind.Identity -> {
            val pretype = embedType(type).pretype
            if (keepsHashCode(type) && (pretype is ClassTypeEmbedding || pretype in unsignedPretypes)) {
                typeResolver.fixedEquality.registerReference(pretype.runtimeType)
            }
        }
        is EqualityKind.Structural -> structuralEquality(kind.cls, emptySet())?.let(typeResolver.fixedEquality::registerClass)
        is EqualityKind.Declared -> declaredEquality(kind)?.let(typeResolver.fixedEquality::registerClass)
        EqualityKind.Floating, EqualityKind.Lawful, EqualityKind.Dynamic -> {}
    }
}

/**
 * Registers the generated `equals` of [type], or of each data class below the sealed class [type], for the tests that two
 * values are certainly unequal and that a value equals itself.
 */
internal fun StmtConversionContext.registerGeneratedEquality(type: ConeKotlinType) {
    val expanded = type.fullyExpandedType(session).lowerBoundIfFlexible()
    boundsOf(expanded)?.let { bounds ->
        bounds.forEach { registerGeneratedEquality(it) }
        return
    }
    registerGeneratedEquality(expanded.toRegularClassSymbol(session) ?: return)
}

/** Registers [cls] and returns whether every instance of it has a generated `equals`. */
@OptIn(SymbolInternals::class)
private fun StmtConversionContext.registerGeneratedEquality(cls: FirRegularClassSymbol): Boolean {
    if (cls.isSealed) {
        val generated = cls.fir.getSealedClassInheritors(session).map { inheritor ->
            val child = session.symbolProvider.getClassLikeSymbolByClassId(inheritor) as? FirRegularClassSymbol
            child != null && registerGeneratedEquality(child)
        }.all { it }
        if (generated) typeResolver.fixedEquality.registerGeneratedFamily(embedType(cls.defaultType()).pretype.runtimeType)
        return generated
    }
    if (equalityKind(cls.defaultType()) !is EqualityKind.Structural) return false
    typeResolver.fixedEquality.registerGenerated(generatedEquality(cls, emptySet()))
    return true
}

private fun StmtConversionContext.generatedEquality(
    cls: FirRegularClassSymbol, enclosing: Set<FirRegularClassSymbol>,
): GeneratedEquality {
    val components = componentsOf(cls).mapNotNull { symbol ->
        val property = embedProperty(symbol)
        val getter = property.getter as? CustomGetter
        if (getter == null || !property.isVal || !property.hasDefaultBehaviour) return@mapNotNull null
        val difference = when (val kind = equalityKind(symbol.resolvedReturnType)) {
            EqualityKind.Value, EqualityKind.Identity -> GeneratedEquality.Difference.Reference
            is EqualityKind.Structural -> if (kind.cls in enclosing + cls) null
                else GeneratedEquality.Difference.Nested(generatedEquality(kind.cls, enclosing + cls))
            is EqualityKind.Declared -> declaredEquality(kind)?.let { GeneratedEquality.Difference.Fixed(it) }
            EqualityKind.Floating, EqualityKind.Lawful, EqualityKind.Dynamic -> null
        }
        difference?.let { GeneratedEquality.Component(getter.getterMethod.name, it) }
    }
    return GeneratedEquality(embedType(cls.defaultType()).pretype.runtimeType, components)
}

/**
 * Whether `==` on every value of [type] is known and never changes: it is by value, by identity, on floating-point
 * numbers, of a `@LawfulEquality` type parameter, or the `equals` of a class that [registerFixedEquality] registers.
 */
fun ProgramConversionContext.hasKnownEquality(type: ConeKotlinType): Boolean =
    when (val kind = equalityKind(type)) {
        EqualityKind.Value, EqualityKind.Floating, EqualityKind.Lawful -> true
        EqualityKind.Identity -> keepsHashCode(type)
        is EqualityKind.Structural -> structuralEquality(kind.cls, emptySet()) != null
        is EqualityKind.Declared -> declaredEquality(kind) != null
        EqualityKind.Dynamic -> false
    }

/**
 * Requires known equality of the type that each `@LawfulEquality` type parameter of [callee] stands for in [call]; see
 * [hasKnownEquality].
 */
internal fun StmtConversionContext.requireLawfulTypeArguments(call: FirFunctionCall, callee: FirFunctionSymbol<*>) {
    for (index in callee.lawfulTypeParameters(session)) {
        val argument = call.typeArguments.getOrNull(index)?.toConeTypeProjection()?.type
        if (argument == null || !hasKnownEquality(argument)) {
            throw UnsupportedFeatureException(
                call.source, "`@LawfulEquality` type parameter of ${callee.callableId} for $argument, whose `equals` may change or is not known",
            )
        }
        registerFixedEquality(argument)
    }
}

/**
 * Records a cast to a [target] whose lawful equality the program trusts; see [isTrustedLawfulCast]. Rejects any other cast to
 * a [target] that names a type parameter whose equality is known only from `@LawfulEquality` on it or on a bound, unless
 * the static type of the operand establishes it.
 */
internal fun StmtConversionContext.checkLawfulCast(call: FirTypeOperatorCall, target: ConeKotlinType) {
    val established = if (target is ConeClassLikeType) target.withNullability(true, session.typeContext) else target
    if (AbstractTypeChecker.isSubtypeOf(session.typeContext, call.arguments.single().resolvedType, established)) return
    if (context(checkerContext) { isTrustedLawfulCast(call) }) return trust.recordUncheckedCast(call)
    val namesLawful = target.contains { it is ConeTypeParameterType && equalityKind(it) == EqualityKind.Lawful }
    if (namesLawful) {
        throw UnsupportedFeatureException(call.source, "cast to ${target.renderReadable()}, which names a `@LawfulEquality` type parameter")
    }
}

/** The name under which the program holds the function for `hashCode` on values whose equal values are the same reference. */
internal const val REFERENCE_HASH = "hashCode"

/**
 * Converts `x.hashCode()`, unless it has a user's external model, for an `x` of a `@LawfulEquality` type parameter, and, in a `@Pure`
 * body or a specification, for an `x` whose equal values are the same reference; `null` for any other call.
 */
internal fun StmtConversionContext.convertHashCode(call: FirFunctionCall): ExpEmbedding? {
    val symbol = (call.toResolvedCallableSymbol() as? FirNamedFunctionSymbol)
        ?.takeIf { !it.hasUserModel(session) } ?: return null
    if (symbol.name != OperatorNameConventions.HASH_CODE || symbol.valueParameterSymbols.isNotEmpty()) return null
    val receiver = call.extensionReceiver?.also { if (symbol.callableId != nullableHashCodeId) return null }
        ?: call.dispatchReceiver ?: return null
    val type = receiver.resolvedType
    val kind = equalityKind(type)
    if (kind == EqualityKind.Lawful) {
        typeResolver.markLawfulHashUsed().forEach { embedAnyFunction(it) }
        registerFixedEquality(type)
        executionAudit.exempt(call)
        return LawfulHash(convertArgumentOf(call, receiver))
    }
    if (allowsOpaqueExpression || !symbol.isLibraryDeclaration()) return null
    if (kind != EqualityKind.Value && kind != EqualityKind.Identity || !keepsHashCode(type)) return null
    executionAudit.exempt(call)
    return FloatingOperation(REFERENCE_HASH, listOf(convert(receiver)), buildType { int() })
}

private fun ProgramConversionContext.declaredEquality(kind: EqualityKind.Declared): DeclaredEquality? {
    val cls = kind.equals.getContainingClassSymbol() as? FirRegularClassSymbol ?: return null
    val equality = cls.lawfulEquality(session) ?: return null
    trust.recordOptOut(equality.hashCode)
    val equals = embedAnyFunction(equality.equals) as NonInlineFunctionSignature
    typeResolver.registerLawfulHashCode(equality.hashCode).forEach { embedAnyFunction(it) }
    return DeclaredEquality(embedType(cls.defaultType()).pretype.runtimeType, equals.name, equality.hashCode.embedName(this))
}

private fun ProgramConversionContext.structuralEquality(
    cls: FirRegularClassSymbol, enclosing: Set<FirRegularClassSymbol>,
): StructuralEquality? {
    if (cls in enclosing || !keepsHashCode(cls, mutableSetOf())) return null
    val components = componentsOf(cls).map { symbol ->
        val property = embedProperty(symbol)
        val getter = property.getter as? CustomGetter ?: return null
        if (!property.isVal || !property.hasDefaultBehaviour) return null
        val equality = when (val kind = equalityKind(symbol.resolvedReturnType)) {
            EqualityKind.Value, EqualityKind.Identity -> if (keepsHashCode(symbol.resolvedReturnType)) null else return null
            is EqualityKind.Structural -> structuralEquality(kind.cls, enclosing + cls) ?: return null
            is EqualityKind.Declared -> declaredEquality(kind) ?: return null
            EqualityKind.Floating, EqualityKind.Lawful, EqualityKind.Dynamic -> return null
        }
        StructuralEquality.Component(getter.getterMethod.name, equality)
    }
    return StructuralEquality(embedType(cls.defaultType()).pretype.runtimeType, components)
}

@OptIn(DirectDeclarationsAccess::class)
private fun componentsOf(cls: FirRegularClassSymbol): List<FirPropertySymbol> =
    cls.declarationSymbols.filterIsInstance<FirPropertySymbol>().filter { it.correspondingValueParameterFromPrimaryConstructor != null }

/**
 * Builds the two forms of an `==` at [call] whose `equals` is neither identity nor value equality. A specification may
 * compare values whose `equals` may change or is not known only when [maySpecifyUnknown] holds.
 */
private class EqualityLowering(val ctx: StmtConversionContext, val call: FirEqualityOperatorCall, val maySpecifyUnknown: Boolean) {
    private var specifiesUnknown = false

    /** The data classes whose structural comparison is being built, to stop at a recursive component. */
    private val expanding = mutableSetOf<FirRegularClassSymbol>()

    fun lower(
        kind: EqualityKind, left: ExpEmbedding, right: ExpEmbedding, leftNullable: Boolean, owned: Boolean,
    ): ExpEmbedding {
        val leftVar = ctx.freshAnonVar(left.type)
        val rightVar = ctx.freshAnonVar(right.type)
        val executed = if (owned) null else blockOf(
            Declare(leftVar, left),
            Declare(rightVar, right),
            executedGuarded(kind, leftVar, rightVar, leftNullable).let { comparison ->
                val target = if (kind == EqualityKind.Dynamic) ctx.singletonOperand(call) else null
                if (target == null) comparison else SequentialOr(Is(leftVar, target), comparison)
            },
        )
        val specified = specifiedGuarded(kind, left, right, leftNullable)
        return ObjectEquality(
            left, right, executed,
            specified = specified,
            unsupportedExecution = "`==` on an owned value whose `equals` is not identity or value equality"
                .takeIf { owned },
            unsupportedSpecification = "`==` in a specification on a value whose `equals` may change or is not known"
                .takeIf { specifiesUnknown && !maySpecifyUnknown },
        )
    }

    private fun executedGuarded(
        kind: EqualityKind, left: ExpEmbedding, right: ExpEmbedding, leftNullable: Boolean,
    ): ExpEmbedding = nullGuarded(left, right, leftNullable) { l, r -> executed(kind, l, r) }

    /** The relation's axioms give its value for a null left operand, so only an expanded comparison needs a guard. */
    private fun specifiedGuarded(
        kind: EqualityKind, left: ExpEmbedding, right: ExpEmbedding, leftNullable: Boolean,
    ): ExpEmbedding =
        if (specifiedAsRelation(kind)) specifiedRelation(kind, left, right)
        else nullGuarded(left, right, leftNullable) { l, r -> specified(kind, l, r) }

    private fun specifiedAsRelation(kind: EqualityKind): Boolean = when (kind) {
        EqualityKind.Value, EqualityKind.Identity -> false
        is EqualityKind.Structural -> kind.cls in expanding || !componentsOf(kind.cls).all { it.isVal }
        is EqualityKind.Declared -> (ctx.embedAnyFunction(kind.equals) as? FunctionSignature)?.isPure != true
        EqualityKind.Floating, EqualityKind.Lawful, EqualityKind.Dynamic -> true
    }

    /** `l == r` given [compare] for a non-null `l`. */
    private fun nullGuarded(
        left: ExpEmbedding, right: ExpEmbedding, leftNullable: Boolean,
        compare: (ExpEmbedding, ExpEmbedding) -> ExpEmbedding,
    ): ExpEmbedding = if (!leftNullable) compare(left, right)
    else SequentialOr(
        SequentialAnd(EqCmp(left, NullLit), EqCmp(right, NullLit)),
        SequentialAnd(NeCmp(left, NullLit), compare(left.withType(left.type.getNonNullable()), right)),
    )

    private fun executed(kind: EqualityKind, left: ExpEmbedding, right: ExpEmbedding): ExpEmbedding = when (kind) {
        EqualityKind.Value, EqualityKind.Identity -> EqCmp(left, right)
        is EqualityKind.Structural -> structural(kind.cls, left, right, ::executedGuarded)
        is EqualityKind.Declared -> declaredCall(kind, left, right)
        EqualityKind.Floating -> EqualsRelation(left, right)
        EqualityKind.Lawful -> EqualsRelation(left, right, lawful = true)
        EqualityKind.Dynamic -> dynamic()
    }

    private fun dynamic(): ExpEmbedding = Block {
        if (ctx.mayThrow()) add(NonDeterministically(ctx.exceptionalExit(KotlinCondition.ExceptionSource.UNSPECIFIED_CALL)))
        add(ForgetSharedState)
        add(ctx.unconstrainedValue(buildType { boolean() }))
    }

    private fun specified(kind: EqualityKind, left: ExpEmbedding, right: ExpEmbedding): ExpEmbedding = when (kind) {
        EqualityKind.Value, EqualityKind.Identity -> EqCmp(left, right)
        is EqualityKind.Structural -> structural(kind.cls, left, right, ::specifiedGuarded)
        is EqualityKind.Declared -> declaredCall(kind, left, right)
        EqualityKind.Floating, EqualityKind.Lawful, EqualityKind.Dynamic -> specifiedRelation(kind, left, right)
    }

    private fun specifiedRelation(kind: EqualityKind, left: ExpEmbedding, right: ExpEmbedding): ExpEmbedding {
        if (kind == EqualityKind.Lawful) return EqualsRelation(left, right, lawful = true)
        if (kind != EqualityKind.Floating) specifiesUnknown = true
        return EqualsRelation(left, right)
    }

    private fun declaredCall(kind: EqualityKind.Declared, left: ExpEmbedding, right: ExpEmbedding): ExpEmbedding =
        ctx.withCallSite(call) {
            embedAnyFunction(kind.equals).insertCall(listOf(left, right), this, buildType { boolean() })
        }

    /** `left === right || right is D && the components of left and right are equal`, as a data class's `equals`. */
    private fun structural(
        cls: FirRegularClassSymbol, left: ExpEmbedding, right: ExpEmbedding,
        component: (EqualityKind, ExpEmbedding, ExpEmbedding, Boolean) -> ExpEmbedding,
    ): ExpEmbedding {
        val type = ctx.embedType(cls.defaultType())
        if (!expanding.add(cls)) return component(EqualityKind.Dynamic, left, right, false)
        val castRight = right.withType(type)
        val components = componentsOf(cls).map { property ->
            ctx.registerLawfulClassArguments(property.resolvedReturnType)
            val propertyType = ctx.embedType(property.resolvedReturnType)
            val embedding = ctx.embedProperty(property)
            val access = SharedAccess.VOLATILE.takeUnless { property.accessKeepsSharedState(ctx.session) }
            val l = ClassPropertyAccess(left.withType(type), embedding, propertyType, sharedAccess = access).withThreadEffect(property, ctx).getValue(ctx)
            val r = ClassPropertyAccess(castRight, embedding, propertyType, sharedAccess = access).withThreadEffect(property, ctx).getValue(ctx)
            when (val kind = ctx.equalityKind(property.resolvedReturnType)) {
                EqualityKind.Value, EqualityKind.Identity -> EqCmp(l, r)
                else -> component(kind, l, r, property.resolvedReturnType.isMarkedOrFlexiblyNullable)
            }
        }
        expanding.remove(cls)
        return SequentialOr(EqCmp(left, right), SequentialAnd(Is(right, type), components.toSequentialConjunction()))
    }
}

private fun List<ExpEmbedding>.toSequentialConjunction(): ExpEmbedding =
    if (isEmpty()) BooleanLit(true) else reduce { l, r -> SequentialAnd(l, r) }
