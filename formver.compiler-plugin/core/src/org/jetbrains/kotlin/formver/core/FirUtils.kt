/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core

import org.jetbrains.kotlin.formver.uniqueness.plugin.constructsAlwaysShared
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.expressions.FirContextArgumentListOwner
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.contracts.FirEffectDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclarationDataKey
import org.jetbrains.kotlin.fir.declarations.FirDeclarationDataRegistry
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.hasAnnotation
import org.jetbrains.kotlin.fir.declarations.utils.isInline
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirQualifiedAccessExpression
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.readonly.plugin.isPure as isReadOnlyPure
import org.jetbrains.kotlin.fir.symbols.impl.FirReceiverParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirVariableSymbol
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.names.SpecialPackages
import org.jetbrains.kotlin.formver.locality.plugin.Locality
import org.jetbrains.kotlin.formver.locality.plugin.resolveLocality
import org.jetbrains.kotlin.formver.uniqueness.plugin.Uniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveDeclaredUniqueness
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveResultUniqueness
import org.jetbrains.kotlin.formver.viper.ast.Position
import org.jetbrains.kotlin.fir.resolve.ScopeSession
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.scopes.overriddenFunctions
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.unwrapFakeOverrides
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.text

// val FirElement.calleeSymbol: FirBasedSymbol<*>
//     get() = toReference()?.toResolvedBaseSymbol()!!
// val FirElement.calleeCallableSymbol: FirCallableSymbol<*>
//     get() = calleeReference?.toResolvedCallableSymbol()!!
val FirFunctionCall.functionCallArguments: List<FirExpression>
    get() = listOfNotNull(boundDispatchReceiver, extensionReceiver) + contextAndExplicitArguments

/** The arguments this call passes after its receivers, in signature order: its context arguments, then its explicit ones. */
val FirFunctionCall.contextAndExplicitArguments: List<FirExpression>
    get() = contextArguments + argumentList.arguments

/** The parameters a signature of this function lists: its context parameters, then its value parameters. */
val FirFunctionSymbol<*>.signatureParameterSymbols: List<FirValueParameterSymbol>
    get() = ((this as? FirPropertyAccessorSymbol)?.propertySymbol?.contextParameterSymbols ?: contextParameterSymbols) + valueParameterSymbols

/**
 * [this] function, or the function it overrides directly or transitively, whose parameter at [index] of its signature
 * declares a default value: the declaration whose default Kotlin runs when a call of this function omits it.
 */
fun FirFunctionSymbol<*>.defaultDeclaration(index: Int, session: FirSession, scopeSession: ScopeSession): FirFunctionSymbol<*>? {
    if (signatureParameterSymbols[index].hasDefaultValue) return this
    if (this !is FirNamedFunctionSymbol) return null
    val owner = getContainingClassSymbol() as? FirClassSymbol<*> ?: return null
    return overriddenFunctions(owner, session, scopeSession)
        .firstNotNullOfOrNull { it.unwrapFakeOverrides().defaultDeclaration(index, session, scopeSession) }
}

/**
 * The arguments this call passes to [callee], each with the parameter it binds: the context arguments in parameter
 * order, then the explicit arguments as written. A parameter left to its default has no entry.
 */
fun <T> T.parameterArguments(callee: FirFunctionSymbol<*>): List<Pair<FirValueParameterSymbol, FirExpression>>
        where T : FirCall, T : FirContextArgumentListOwner {
    check(contextArguments.size == callee.contextParameterSymbols.size) {
        "A call to ${callee.callableId} passes ${contextArguments.size} context arguments for " +
            "${callee.contextParameterSymbols.size} context parameters."
    }
    return callee.contextParameterSymbols.zip(contextArguments) +
        resolvedArgumentMapping.orEmpty().map { (argument, parameter) -> parameter.symbol to argument }
}

/**
 * The receiver passed for the callee's dispatch receiver parameter. A static member has no such parameter, but FIR
 * still records the class qualifier it is called through as the dispatch receiver.
 */
val FirQualifiedAccessExpression.boundDispatchReceiver: FirExpression?
    get() = dispatchReceiver?.takeIf { toResolvedCallableSymbol()?.containingDeclarationReceiverType() != null }

private fun FirCallableSymbol<*>.containingDeclarationReceiverType(): ConeKotlinType? = when (this) {
    is FirPropertyAccessorSymbol -> propertySymbol.dispatchReceiverType
    else -> dispatchReceiverType
}

val FirFunctionSymbol<*>.effects: List<FirEffectDeclaration>
    get() = this.resolvedContractDescription?.effects ?: emptyList()
/**
 * The kind and source text of this element, for messages. FIR elements have no `toString`, so interpolating one
 * directly prints an identity hash that differs between runs.
 */
val FirElement.description: String
    get() {
        val kind = this::class.simpleName.orEmpty().removePrefix("Fir").removeSuffix("Impl")
            .removePrefix("Simple").removePrefix("Regular")
            .replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase()
        val lines = source.text?.lines().orEmpty()
        return "$kind `${lines.firstOrNull().orEmpty()}${if (lines.size > 1) " ..." else ""}`"
    }

val KtSourceElement?.asPosition: Position
    get() = when (this) {
        null -> Position.NoPosition
        else -> Position.Wrapped(this)
    }
val FirBasedSymbol<*>.asSourceRole: SourceRole
    get() = SourceRole.FirSymbolHolder(this)

fun annotationId(name: String): ClassId =
    ClassId(FqName.fromSegments(SpecialPackages.formver), Name.identifier(name))

private fun callableId(packageName: List<String>, className: String?, name: String): CallableId =
    CallableId(
        FqName.fromSegments(packageName),
        className?.let { FqName.fromSegments(listOf(it)) },
        Name.identifier(name)
    )

fun formverCallableId(className: String?, name: String): CallableId =
    callableId(SpecialPackages.formver, className, name)

fun kotlinCallableId(className: String?, name: String): CallableId = callableId(SpecialPackages.kotlin, className, name)

/**
 * Whether [this] parameter, receiver or property is declared `@Unique`, as the uniqueness checker reads it.
 */
context(context: CheckerContext)
fun FirBasedSymbol<*>.isUnique(): Boolean = resolveDeclaredUniqueness() == Uniqueness.Unique

/**
 * Whether [this] parameter or receiver is borrowed, as the locality checker reads it.
 */
context(context: CheckerContext)
fun FirBasedSymbol<*>.isBorrowed(): Boolean =
    when (this) {
        is FirVariableSymbol<*> -> resolveLocality() == Locality.Local
        is FirReceiverParameterSymbol -> resolveLocality() == Locality.Local
        else -> false
    }

/**
 * Whether calls to [this] function return a unique object, as the uniqueness checker reads it, or an object that the call
 * shares after it returns ([constructsAlwaysShared]).
 */
context(context: CheckerContext)
fun FirFunctionSymbol<*>.returnsUnique(): Boolean =
    resolveResultUniqueness() == Uniqueness.Unique || this is FirConstructorSymbol && constructsAlwaysShared(context.session)

fun FirBasedSymbol<*>.isPure(session: FirSession): Boolean = isReadOnlyPure(session)

fun FirBasedSymbol<*>.isLaw(session: FirSession) = hasAnnotation(annotationId("Law"), session)

fun FirBasedSymbol<*>.isLemma(session: FirSession) = hasAnnotation(annotationId("Lemma"), session)

fun FirBasedSymbol<*>.isManual(session: FirSession) = hasAnnotation(annotationId("Manual"), session)

fun FirFunctionSymbol<*>.isFormverFunctionNamed(name: String) =
    this is FirNamedFunctionSymbol && callableId == formverCallableId(className = null, name)

fun FirFunctionSymbol<*>.isInvariantBuilderFunctionNamed(name: String) =
    this is FirNamedFunctionSymbol && callableId == formverCallableId("InvariantBuilder", name)

@OptIn(SymbolInternals::class)
val FirFunctionSymbol<*>.shouldBeInlined
    get() = isInline && fir.body != null

private object ViperProgram : FirDeclarationDataKey()
private object ShouldVerify : FirDeclarationDataKey()
private object LambdaPrograms : FirDeclarationDataKey()
private object Trust : FirDeclarationDataKey()
private object VerificationSkipped : FirDeclarationDataKey()

data class LambdaVerificationProgram(
    val program: viper.silver.ast.Program,
    val shouldVerify: Boolean,
    val trust: org.jetbrains.kotlin.formver.core.conversion.TrustedAssumptionCollector,
    /** The name that progress messages and the trust report give the lambda's verification. */
    val label: String,
)

var FirDeclaration.lambdaPrograms: List<LambdaVerificationProgram>? by FirDeclarationDataRegistry.data(LambdaPrograms)

var FirDeclaration.viperProgram: viper.silver.ast.Program? by FirDeclarationDataRegistry.data(ViperProgram)
var FirDeclaration.shouldVerify: Boolean? by FirDeclarationDataRegistry.data(ShouldVerify)

/** The trusted assumptions of [viperProgram]. */
var FirDeclaration.trust: org.jetbrains.kotlin.formver.core.conversion.TrustedAssumptionCollector? by
    FirDeclarationDataRegistry.data(Trust)

/** Whether SnaKt reported `VERIFICATION_SKIPPED` on this declaration. */
var FirDeclaration.verificationSkipped: Boolean? by FirDeclarationDataRegistry.data(VerificationSkipped)
