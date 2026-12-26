/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.unwrapUseSiteSubstitutionOverrides
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.expressions.FirThisReceiverExpression
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.isFormverFunctionNamed
import org.jetbrains.kotlin.fir.moduleData
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.getAnnotationByClassId
import org.jetbrains.kotlin.fir.declarations.utils.correspondingValueParameterFromPrimaryConstructor
import org.jetbrains.kotlin.fir.declarations.getStringArgument
import org.jetbrains.kotlin.fir.references.symbol
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.resolve.providers.symbolProvider
import org.jetbrains.kotlin.fir.resolve.providers.firProvider
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.formver.common.externalFunctionId
import org.jetbrains.kotlin.formver.common.externalConstructorId
import org.jetbrains.kotlin.formver.common.externalPropertyId
import org.jetbrains.kotlin.fir.resolve.substitution.substitutorByMap
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.classLikeLookupTagIfAny
import org.jetbrains.kotlin.fir.types.ConeTypeParameterType
import org.jetbrains.kotlin.formver.core.annotationId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.formver.readonly.plugin.lawfulTypeParameters
import org.jetbrains.kotlin.formver.uniqueness.plugin.FunctionUniquenessAnalysis
import org.jetbrains.kotlin.formver.uniqueness.plugin.firstInitializer
import org.jetbrains.kotlin.formver.uniqueness.plugin.uniquenessFacts

val specOfId = annotationId("SpecOf")

/**
 * A specification together with the function it is written in: that function's value parameters are the ones the
 * specification names. The specification of a primary constructor is written in [initializer]. The uniqueness analysis of
 * [initializer], or else of [holder], is the one that the specification's reads are checked against.
 */
data class UserSpecification(val holder: FirFunction, val spec: FirSpecification, val initializer: FirAnonymousInitializer? = null)

/** The specification this function is checked against, with its holder, or `null` when it has none. */
@OptIn(SymbolInternals::class)
fun FirFunctionSymbol<*>.checkedSpecification(session: FirSession, checkerContext: CheckerContext): UserSpecification? {
    // Constructor requirements are parameter-only; property models carry their getter contracts.
    return when (val declaration = unwrapUseSiteSubstitutionOverrides().fir) {
        is FirConstructor -> declaration.constructorSpecification(session)
        is FirNamedFunction -> if (declaration.symbol.isGeneratedCopy) declaration.symbol.copiedConstructorSpecification(session)
            else context(checkerContext) { declaration.symbol.specificationOwner() }?.fir?.userSpecification(session)
        is FirPropertyAccessor -> if (declaration.isGetter) declaration.propertySymbol.userSpecification(session)
            else declaration.symbol.takeIf { it.exportsContract(session) }?.setterContract()?.let { UserSpecification(declaration, it) }
        else -> null
    }
}

/** The uniqueness checker's facts for the code that [specification] is written in; `null` when that code has errors. */
internal fun ProgramConversionContext.specificationAnalysis(specification: UserSpecification): FunctionUniquenessAnalysis? {
    val initializer = specification.initializer ?: return uniquenessAnalysisOf(specification.holder.symbol)
    val owner = checkNotNull(specification.holder.symbol.resolvedReturnType.toRegularClassSymbol(session)) { "A constructor constructs a class." }
    return context(checkerContext) { session.uniquenessFacts.initializationAnalysis(initializer, owner) }
}

/**
 * Parameter-only entry requirements of a constructor: the leading `preconditions` block of a secondary constructor's body, or
 * of the first `init` block of the class for its primary constructor. In the latter, a read of a property that the primary
 * constructor declares stands for the parameter. A `postconditions` or `throwsOnlyIf` block after it is unsupported, and so is
 * a specification block that leads the first `init` block of a class without a primary constructor.
 */
@OptIn(DirectDeclarationsAccess::class)
fun FirConstructor.constructorSpecification(session: FirSession): UserSpecification? {
    val owner = symbol.resolvedReturnType.toRegularClassSymbol(session) ?: return null
    if (owner.declarationSymbols.none { it is FirConstructorSymbol && it.isPrimary }) {
        val stray = leadingSpecificationBlocks(owner.firstInitializer()?.body?.statements.orEmpty())
        (stray.pre ?: stray.post ?: stray.throwsOnlyIf)?.let { block ->
            throw UnsupportedFeatureException(block.source, "specification block in an `init` block of a class without a primary constructor")
        }
    }
    val initializer = if (isPrimary) owner.firstInitializer() ?: return null else null
    val blocks = leadingSpecificationBlocks((initializer?.body ?: body)?.statements.orEmpty())
    blocks.post?.let { block -> throw UnsupportedFeatureException(block.source, "`postconditions` on a constructor") }
    blocks.throwsOnlyIf?.let { block -> throw UnsupportedFeatureException(block.source, "`throwsOnlyIf` on a constructor") }
    val precond = blocks.pre?.body ?: return null
    if (owner.classKind != ClassKind.CLASS) throw UnsupportedFeatureException(
        precond.source, "constructor preconditions of an object or enum class",
    )
    precond.accept(object : FirVisitorVoid() {
        override fun visitElement(element: FirElement) {
            if (element is FirThisReceiverExpression) throw UnsupportedFeatureException(
                element.source, "constructor preconditions reading this",
            )
            if (element is FirPropertyAccessExpression && symbol.parameterReadBy(element) != null) return
            element.acceptChildren(this)
        }
    })
    return UserSpecification(this, FirSpecification(precond, null, null), initializer)
}

/** The parameter of this primary constructor that declares the property of `this` that [access] reads. */
internal fun FirConstructorSymbol.parameterReadBy(access: FirPropertyAccessExpression): FirValueParameterSymbol? {
    if (!isPrimary) return null
    val receiver = access.dispatchReceiver as? FirThisReceiverExpression ?: return null
    if ((receiver.calleeReference.symbol as? FirRegularClassSymbol)?.toLookupTag() != resolvedReturnType.classLikeLookupTagIfAny) return null
    val parameter = (access.calleeReference.symbol as? FirPropertySymbol)?.correspondingValueParameterFromPrimaryConstructor
    return parameter?.takeIf { it in valueParameterSymbols }
}

/** Whether this is the `copy` that Kotlin generates for a data class. */
internal val FirFunctionSymbol<*>.isGeneratedCopy: Boolean
    get() = origin == FirDeclarationOrigin.Synthetic.DataClassMember && name.asString() == "copy"

/** The requirements of the primary constructor that this generated `copy` passes its parameters to. */
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirFunctionSymbol<*>.copiedConstructorSpecification(session: FirSession): UserSpecification? =
    resolvedReturnType.toRegularClassSymbol(session)?.declarationSymbols.orEmpty().filterIsInstance<FirConstructorSymbol>()
        .firstOrNull { it.isPrimary }?.fir?.constructorSpecification(session)

/** The name a `@SpecOf` annotation on this function gives, or `null` when it has none. */
fun FirNamedFunctionSymbol.specOfTargetName(session: FirSession): String? =
    getAnnotationByClassId(specOfId, session)?.getStringArgument(Name.identifier("name"))

/** The [functionsDeclaredBeside] this one that have the name its `@SpecOf` gives and [hasParameterTypesOf] it. */
fun FirNamedFunctionSymbol.specOfTargets(session: FirSession): List<FirNamedFunctionSymbol> {
    val name = specOfTargetName(session) ?: return emptyList()
    return functionsDeclaredBeside(session).filter { it.name.asString() == name && hasParameterTypesOf(it, session) }
}

/**
 * The top-level `@ExternalProperty` models in this function's package that have the name its `@SpecOf` gives and that
 * this function [hasParameterTypesOf]. A function with value parameters names no property.
 */
fun FirNamedFunctionSymbol.specOfPropertyTargets(session: FirSession): List<FirPropertySymbol> {
    val name = specOfTargetName(session) ?: return emptyList()
    if (getContainingClassSymbol() != null || valueParameterSymbols.isNotEmpty()) return emptyList()
    return session.symbolProvider.getTopLevelPropertySymbols(callableId.packageName, Name.identifier(name))
        .filter { it.getAnnotationByClassId(externalPropertyId, session) != null && hasParameterTypesOf(it, session) }
}

/** The `@SpecOf` functions declared in the file of this `@ExternalProperty` model that name it. */
@OptIn(DirectDeclarationsAccess::class)
fun FirPropertySymbol.specOfSiblings(session: FirSession): List<FirNamedFunctionSymbol> {
    if (getAnnotationByClassId(externalPropertyId, session) == null) return emptyList()
    val file = session.firProvider.getFirCallableContainerFile(this) ?: return emptyList()
    return file.declarations.filterIsInstance<FirNamedFunction>().map { it.symbol }
        .filter { it.specOfTargetName(session) == name.asString() && this in it.specOfPropertyTargets(session) }
}

/** The `@SpecOf` functions declared next to this function that name it. */
fun FirNamedFunctionSymbol.specOfSiblings(session: FirSession): List<FirNamedFunctionSymbol> {
    return functionsDeclaredBeside(session)
        .filter { it.specOfTargetName(session) == name.asString() && this in it.specOfTargets(session) }
}

/** Sibling members, or top-level declarations beside an external function model. */
@OptIn(DirectDeclarationsAccess::class)
fun FirNamedFunctionSymbol.functionsDeclaredBeside(session: FirSession): List<FirNamedFunctionSymbol> {
    val owner = getContainingClassSymbol() as? FirClassSymbol<*>
    if (owner != null) return owner.declarationSymbols.filterIsInstance<FirNamedFunctionSymbol>().filter { it != this }
    val targetName = specOfTargetName(session)
    if (targetName != null) return session.symbolProvider
        .getTopLevelFunctionSymbols(callableId.packageName, Name.identifier(targetName))
        .filter { it != this && it.isExternalFunctionModel(session) }
    if (!isExternalFunctionModel(session)) return emptyList()
    // In a multiplatform compilation the model can sit in a fragment this session depends on.
    val file = checkNotNull(moduleData.session.firProvider.getFirCallableContainerFile(this)) {
        "A source external function model must have a containing file."
    }
    return file.declarations.filterIsInstance<FirNamedFunction>().map { it.symbol }.filter { it != this }
}

private fun FirNamedFunctionSymbol.isExternalFunctionModel(session: FirSession): Boolean =
    getAnnotationByClassId(externalFunctionId, session) != null || getAnnotationByClassId(externalConstructorId, session) != null

/**
 * Whether this function has the type parameters of [target] and, with its type parameters read as those of
 * [target], the same extension receiver, context parameter and value parameter types. Ownership annotations are not
 * compared.
 */
private fun FirNamedFunctionSymbol.hasParameterTypesOf(target: FirCallableSymbol<*>, session: FirSession): Boolean {
    val targetFunction = target as? FirFunctionSymbol<*>
    val targetParameters = targetFunction?.signatureParameterSymbols.orEmpty()
    if (contextParameterSymbols.size != targetFunction?.contextParameterSymbols.orEmpty().size) return false
    if (typeParameterSymbols.size != target.typeParameterSymbols.size) return false
    if (lawfulTypeParameters(session) != targetFunction?.lawfulTypeParameters(session).orEmpty()) return false
    if (signatureParameterSymbols.size != targetParameters.size) return false
    val substitutor = substitutorByMap(
        typeParameterSymbols.zip(target.typeParameterSymbols) { own, theirs ->
            own to ConeTypeParameterType(theirs.toLookupTag(), isMarkedNullable = false)
        }.toMap(),
        session,
    )
    val receiver = resolvedReceiverTypeRef?.coneType
    val targetReceiver = target.resolvedReceiverTypeRef?.coneType
    if ((receiver == null) != (targetReceiver == null)) return false
    if (receiver != null && !substitutor.substituteOrSelf(receiver).sameUpToAttributes(targetReceiver!!)) return false
    return signatureParameterSymbols.zip(targetParameters).all { (own, theirs) ->
        substitutor.substituteOrSelf(own.resolvedReturnType).sameUpToAttributes(theirs.resolvedReturnType)
    }
}

/** Compares a holder's type with the target's return type under positional type-parameter substitution. */
fun FirNamedFunctionSymbol.specificationResultMatches(type: ConeKotlinType, target: FirCallableSymbol<*>, session: FirSession): Boolean {
    val substitutor = substitutorByMap(
        typeParameterSymbols.zip(target.typeParameterSymbols) { own, theirs ->
            own to ConeTypeParameterType(theirs.toLookupTag(), isMarkedNullable = false)
        }.toMap(), session,
    )
    return substitutor.substituteOrSelf(type).sameUpToAttributes(target.resolvedReturnType)
}

/** The specification written as the leading statements of this function's body, or `null` when it has none. */
fun FirFunction.ownSpecification(returnType: ConeKotlinType = symbol.resolvedReturnType): FirSpecification? {
    val body = body ?: return null
    return extractFirSpecification(body, returnType)
        .takeIf { it.precond != null || it.postcond != null || it.throwsOnlyIf != null }
}

/**
 * The specification of this function: the one in its own body, else the one of the `@SpecOf` function declared
 * next to it, else `null`. A `@SpecOf` function is looked for only next to a source declaration.
 */
@OptIn(SymbolInternals::class)
fun FirNamedFunction.userSpecification(session: FirSession): UserSpecification? {
    ownSpecification()?.let { return UserSpecification(this, it) }
    if (origin != FirDeclarationOrigin.Source) return null
    return symbol.specOfSiblings(session).singleOrNull()?.fir?.specificationOf(symbol, session)
}

/** The specification of this `@ExternalProperty` model's getter: the one of the `@SpecOf` function that names it. */
@OptIn(SymbolInternals::class)
fun FirPropertySymbol.userSpecification(session: FirSession): UserSpecification? =
    specOfSiblings(session).singleOrNull()?.fir?.specificationOf(this, session)

/** The specification this `@SpecOf` function gives [target]. */
private fun FirNamedFunction.specificationOf(target: FirCallableSymbol<*>, session: FirSession): UserSpecification? {
    // A holder whose postconditions name another result type is reported by the `@SpecOf` checker.
    val resultType = body?.postconditionsResultType()
    if (resultType != null && !symbol.specificationResultMatches(resultType, target, session)) return null
    return ownSpecification(resultType ?: target.resolvedReturnType)?.let { UserSpecification(this, it) }
}
