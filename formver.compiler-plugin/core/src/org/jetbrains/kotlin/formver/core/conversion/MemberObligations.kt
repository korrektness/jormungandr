/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.formver.common.KotlinCondition
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.expression.Assert
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.IntLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.Is
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.And
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.GeIntInt
import org.jetbrains.kotlin.formver.core.embeddings.expression.withPosition
import org.jetbrains.kotlin.formver.core.embeddings.expression.withType
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.utils.isActual
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.locality.plugin.pairsAsMember
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.formver.common.PluginConfiguration
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds
import org.jetbrains.kotlin.formver.core.isDeclaredObserverOrOverride
import org.jetbrains.kotlin.formver.core.isObserverOrOverride
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.locality.plugin.Implementation
import org.jetbrains.kotlin.formver.locality.plugin.MemberPair
import org.jetbrains.kotlin.formver.locality.plugin.memberPairs
import org.jetbrains.kotlin.formver.locality.plugin.overrideFamily
import org.jetbrains.kotlin.formver.locality.plugin.ownsDispatchReceiver

/** How the precondition, postcondition and `throwsOnlyIf` condition of a member pair are settled. */
sealed interface ContractCheck {
    /** Nothing is proved, for [reason]. */
    data class Trivial(val reason: Reason) : ContractCheck

    /** A refinement method proves the implementation against the contract that callers of [contract] use. */
    data class Proved(val contract: FirNamedFunctionSymbol) : ContractCheck

    /** SnaKt cannot prove the pair; [shape] names the unsupported form. */
    data class Refused(val shape: String) : ContractCheck

    enum class Reason {
        /** Callers of a property assume its type, and that its accessors throw nothing when the implementation's are checked for it. */
        PROPERTY,

        /** A `@SpecOf` function is a specification, which nothing calls. */
        SPECIFICATION_FUNCTION,

        /** The member has no code in this class. */
        NO_CODE,

        /** The promise promises nothing, and the implementation neither requires anything nor may throw more. */
        NOTHING_TO_PROVE,

        /** The promise is the declaration of the implementation in this class, whose contract is its own. */
        OWN_CONTRACT,

        /** A declaration that the implementation overrides directly is checked against this promise where it is declared. */
        THROUGH_DIRECT_PROMISE,

        /** The implementation is checked against this promise where it is declared, and means the same in this class. */
        CHECKED_WHERE_DECLARED,

        /** The observer rules report this implementation of an observer, which is not `@Pure`. */
        REPORTED_OBSERVER,
    }
}

/**
 * Whether an implementation with the specification [implementation] must be proved to refine the contract that callers
 * of [promise] use: [promise] promises something, the implementation requires something, or the implementation may throw
 * where [promise] is exception-free by default. Code outside the sources [throwsUnchecked].
 */
context(checkerContext: CheckerContext)
internal fun needsRefinement(
    promise: FirNamedFunctionSymbol, implementation: FirSpecification?, throwsUnchecked: Boolean, config: PluginConfiguration,
): Boolean {
    val session = checkerContext.session
    return promise.specificationOwner() != null ||
        implementation?.precond?.statements.orEmpty().any { it.decreasesCall() == null } ||
        (throwsUnchecked || implementation?.throwsOnlyIf != null) && promise.isExceptionFreeByDefault(config, session, promise.isPure(session))
}

/**
 * How the logical clauses of [this] pair are settled. [ownerReinterprets] says that the class of the pair has observers or
 * class laws, with which an inherited contract means something else than where it is declared.
 */
context(checkerContext: CheckerContext)
@OptIn(SymbolInternals::class)
fun MemberPair.contractCheck(config: PluginConfiguration, ownerReinterprets: Boolean): ContractCheck {
    val session = checkerContext.session
    if (member !is FirNamedFunctionSymbol) return propertyCheck(config)
    settledWithoutContract()?.let { return it }
    val promised = promise as FirNamedFunctionSymbol
    val implementation = implementation
    val described = implementation.described as FirNamedFunctionSymbol
    val needed = needsRefinement(promised, described.checkedSpecification(session, checkerContext)?.spec, !implementation.isInSources, config)
    if (needed) return refinement()
    val keepsBodyChecked = !implementation.symbol.isPure(session) && described == promised && when (implementation) {
        is Implementation.Inherited -> ownerReinterprets && described.fir.body != null
        is Implementation.Forwarded -> implementation.isInSources && described.ownsDispatchReceiver(session)
        else -> false
    }
    return if (keepsBodyChecked) ContractCheck.Proved(described) else ContractCheck.Trivial(ContractCheck.Reason.NOTHING_TO_PROVE)
}

/**
 * How [this] pair of a property is settled. Callers of a promise whose accessors are exception-free by default assume
 * that a read or write throws nothing, so an implementation whose accessors are not checked for that is refused: code
 * outside the sources, a delegated property and a `lateinit` property. Callers of a promise that [isLibrarySizePromise]
 * assume that its value is at least 0, which a getter body proves in the class that declares it as an override of the
 * promise unless it is `@Pure`, so a property that the class declares without a getter body or with a `@Pure` getter, or
 * inherits from a class of the sources where it does not override the promise, is refused.
 */
context(checkerContext: CheckerContext)
@OptIn(SymbolInternals::class)
private fun MemberPair.propertyCheck(config: PluginConfiguration): ContractCheck {
    val session = checkerContext.session
    val promised = promise as? FirPropertySymbol
    val described = implementation.described as? FirPropertySymbol
    val unchecked = promised != null && described != null && implementation !is Implementation.Abstract &&
        promised.hasExceptionFreeAccessors(config, session) && !described.hasExceptionFreeAccessors(config, session)
    if (unchecked) return ContractCheck.Refused(
        "the property '${member.name}', whose accessors are not checked to throw nothing, which implements the exception-free '${promise.callableId}'"
    )
    val unproved = described != null && promise.isLibrarySizePromise() && when (implementation) {
        is Implementation.Written -> !described.isAbstract &&
            (described.fir.getter?.body == null || described.getterSymbol?.isPure(session) == true)
        is Implementation.Inherited -> !isOverriddenWhereDeclared
        else -> false
    }
    return if (!unproved) ContractCheck.Trivial(ContractCheck.Reason.PROPERTY) else ContractCheck.Refused(
        "the property '${member.name}', which no getter body that is not `@Pure` proves to be at least 0, which implements '${promise.callableId}'"
    )
}

private val librarySizePromises = listOf(StandardClassIds.Collection, StandardClassIds.Map).map { CallableId(it, Name.identifier("size")) }

/** Whether this is `size` as Collection or Map declares it, which a reader assumes to be at least 0. */
fun FirCallableSymbol<*>.isLibrarySizePromise(): Boolean = unwrapFakeOverrides().callableId in librarySizePromises

/** The result for a pair of a function that is settled whatever its contracts say, or null when they decide. */
context(checkerContext: CheckerContext)
private fun MemberPair.settledWithoutContract(): ContractCheck? {
    val session = checkerContext.session
    val function = member as FirNamedFunctionSymbol
    if (function.specOfTargetName(session) != null) return ContractCheck.Trivial(ContractCheck.Reason.SPECIFICATION_FUNCTION)
    val implementation = implementation
    return when {
        implementation is Implementation.Abstract -> ContractCheck.Trivial(ContractCheck.Reason.NO_CODE)
        implementation is Implementation.Unknown && isExpect ->
            ContractCheck.Refused("no single member for the `expect` member '${promise.name}'")
        implementation.hasOwnDeclaration && promise == implementation.symbol -> ContractCheck.Trivial(ContractCheck.Reason.OWN_CONTRACT)
        implementation !is Implementation.Written && !implementation.symbol.isPure(session) && function.isDeclaredObserverOrOverride() ->
            ContractCheck.Trivial(ContractCheck.Reason.REPORTED_OBSERVER)
        else -> null
    }
}

/** Whether [symbol] is a declaration made for the class of the pair, which writes, generates or forwards it. */
private val Implementation.hasOwnDeclaration: Boolean
    get() = this is Implementation.Written || this is Implementation.Generated || this is Implementation.Forwarded

/** How [this] pair, whose promise needs a refinement, gets one. */
context(checkerContext: CheckerContext)
private fun MemberPair.refinement(): ContractCheck {
    val function = member as FirNamedFunctionSymbol
    val promised = promise as FirNamedFunctionSymbol
    val contract = promised.specificationOwner() ?: promised
    val pure = implementation.symbol.isPure(checkerContext.session)
    return when (val implementation = implementation) {
        is Implementation.Written -> when {
            isExpect && !function.isActual ->
                ContractCheck.Refused("the member '${function.name}' of the class of an `actual` type alias, which requires more than its `expect` member")
            !isDirect -> ContractCheck.Trivial(ContractCheck.Reason.THROUGH_DIRECT_PROMISE)
            else -> ContractCheck.Proved(promiseInSupertype as FirNamedFunctionSymbol)
        }
        is Implementation.Unknown ->
            ContractCheck.Refused("the member '${function.name}' of origin ${implementation.origin}, which implements '${promised.refinementSpelling}'")
        is Implementation.Abstract -> ContractCheck.Trivial(ContractCheck.Reason.NO_CODE)
        is Implementation.Inherited, is Implementation.Forwarded, is Implementation.Generated, is Implementation.Compiled -> when {
            isExpect ->
                ContractCheck.Refused("the member '${function.name}', which an `actual` class does not declare and which requires more than its `expect` member")
            implementation is Implementation.Forwarded && pure ->
                ContractCheck.Refused("the `@Pure` member '${function.name}', forwarded to a delegate, with a contract to check against '${promised.refinementSpelling}'")
            isOverriddenWhereDeclared && promised.specificationOwner() == null ->
                ContractCheck.Trivial(ContractCheck.Reason.CHECKED_WHERE_DECLARED)
            implementation.provesContractOnce(pure) &&
                implementation.symbol.overrideFamily().any { (it as FirNamedFunctionSymbol).specificationOwner() == contract } ->
                ContractCheck.Trivial(ContractCheck.Reason.CHECKED_WHERE_DECLARED)
            else -> ContractCheck.Proved(contract)
        }
    }
}

/**
 * The promises that the program of [this] function proves it against: those of its member pairs that need a refinement.
 * Throws for a pair that cannot be proved.
 */
context(checkerContext: CheckerContext)
internal fun FirNamedFunction.promisesProvedHere(config: PluginConfiguration): List<FirNamedFunctionSymbol> =
    symbol.pairsAsMember().mapNotNull { pair ->
        when (val check = pair.contractCheck(config, ownerReinterprets = false)) {
            is ContractCheck.Proved -> check.contract
            is ContractCheck.Refused -> throw UnsupportedFeatureException(source, check.shape)
            is ContractCheck.Trivial -> null
        }
    }

/**
 * Whether a proof of this implementation against a contract, made where it is declared, holds in every class that inherits
 * it: it is `@Pure` or has no body in the sources.
 */
@OptIn(SymbolInternals::class)
private fun Implementation.provesContractOnce(pure: Boolean): Boolean =
    (this is Implementation.Inherited || this is Implementation.Compiled) && (pure || (symbol as FirNamedFunctionSymbol).fir.body == null)

/** An implementation that a class does not declare, with the contracts that the class program proves it against. */
data class ProvedImplementation(val implementation: Implementation, val contracts: List<FirNamedFunctionSymbol>)

/** What the class program of a class settles for the members that the class does not declare. */
data class MemberObligations(val proved: List<ProvedImplementation>, val refused: List<String>) {
    val isEmpty: Boolean get() = proved.isEmpty() && refused.isEmpty()
}

/** Whether this class has observers or class laws, with which an inherited contract means something else than where it is declared. */
context(checkerContext: CheckerContext)
fun FirClassSymbol<*>.reinterpretsContracts(pairs: List<MemberPair>): Boolean =
    pairs.any { it.member.isObserverOrOverride() } || this is FirRegularClassSymbol &&
        (ownClassLaws(checkerContext.session).isNotEmpty() || hasSuperclassLaws(checkerContext.session))

/**
 * What the class program of this class settles for the pairs of the members that the class does not declare, other than
 * its `expect` promises: the refinements to prove, and the pairs that cannot be proved. A pair is refused as well when its
 * implementation has a platform-typed result although the promise excludes null, because Kotlin makes no check there.
 * A contract that only keeps a body without a specification checked is left out when another contract of the
 * implementation does that.
 */
context(checkerContext: CheckerContext)
fun FirClassSymbol<*>.memberObligations(config: PluginConfiguration): MemberObligations {
    val pairs = memberPairs(expect = null)
    val reinterprets = reinterpretsContracts(pairs)
    val refused = pairs.filter { it.implementation is Implementation.Written && it.member is FirPropertySymbol }
        .mapNotNullTo(mutableListOf()) { (it.contractCheck(config, reinterprets) as? ContractCheck.Refused)?.shape }
    val proved = pairs.filter { it.implementation !is Implementation.Written }.groupBy { it.implementation }.mapNotNull { (implementation, entries) ->
        val contracts = entries.sortedBy { (it.promise as? FirNamedFunctionSymbol)?.specificationOwner() == null }.mapNotNull { pair ->
            if (pair.returnsUncheckedNull(checkerContext.session)) refused += "platform-typed result of the inherited or delegated member " +
                "'${pair.member.name}', which overrides a declaration that excludes null"
            when (val check = pair.contractCheck(config, reinterprets)) {
                is ContractCheck.Proved -> check.contract
                is ContractCheck.Refused -> null.also { refused += check.shape }
                is ContractCheck.Trivial -> null
            }
        }.distinct()
        val bodyOnly = (implementation.described as? FirNamedFunctionSymbol)?.takeIf { it.specificationOwner() == null }
        val needed = if (bodyOnly != null && contracts.size > 1) contracts - bodyOnly else contracts
        if (needed.isEmpty()) null else ProvedImplementation(implementation, needed)
    }
    return MemberObligations(proved, refused.distinct())
}

/**
 * Whether the implementation of this pair, which the class does not declare, may return null although the promise excludes
 * it: its result has a platform type.
 */
fun MemberPair.returnsUncheckedNull(session: FirSession): Boolean =
    implementation !is Implementation.Written && implementation !is Implementation.Abstract && !isOverriddenWhereDeclared &&
        implementation.described != promise &&
        implementation.described.resolvedReturnType.isUncheckedPlatformValueOf(promiseInSupertype.resolvedReturnType, session)

/**
 * What the body of the accessor [declaration] proves of its result, [returnTarget], at its exit: that it is at least 0,
 * when [declaration] is the getter of a property that implements a promise that [isLibrarySizePromise]. The header of
 * the getter does not state it.
 */
context(checkerContext: CheckerContext)
internal fun sizePromiseChecks(declaration: FirPropertyAccessor, returnTarget: ReturnTarget): List<ExpEmbedding> {
    if (!declaration.isGetter || declaration.propertySymbol.pairsAsMember().none { it.promise.isLibrarySizePromise() }) return emptyList()
    val int = buildType { int() }
    val result = returnTarget.variable
    val role = SourceRole.Proof(KotlinCondition.ProofClause.POSTCONDITION, declaration.symbol)
    return listOf(Assert(And(Is(result, int), GeIntInt(result.withType(int), IntLit(0))), role).withPosition(declaration.source))
}
