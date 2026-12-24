/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.utils.isFinal
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.properties.CustomSetter
import org.jetbrains.kotlin.formver.viper.SymbolicName

/** The contract that leads the body of [this] setter, or `null` when it has none. */
@OptIn(SymbolInternals::class)
internal fun FirPropertyAccessorSymbol.setterContract(): FirSpecification? =
    if (isSetter && origin == FirDeclarationOrigin.Source) fir.ownSpecification() else null

/** Whether [this] setter has a [setterContract] that its body proves and its callers check and rely on. */
internal fun FirPropertyAccessorSymbol.exportsContract(session: FirSession): Boolean =
    setterContract()?.let { unsupportedContract(it, session) == null } == true

/**
 * What makes [contract], the contract of [this] setter, an unsupported construct, or `null` when it is supported. An
 * override must not replace the setter, and no write through a supertype's property may skip a precondition.
 */
private fun FirPropertyAccessorSymbol.unsupportedContract(contract: FirSpecification, session: FirSession): String? {
    val owner = propertySymbol.dispatchReceiverType?.toRegularClassSymbol(session)
    val reachedThroughSupertype = owner != null && (!owner.isFinal || propertySymbol.isOverride)
    return when {
        !propertySymbol.hasOneImplementation(session) || contract.precond != null && reachedThroughSupertype ->
            "a contract on a setter that a write may bypass"
        contract.throwsOnlyIf != null -> "`throwsOnlyIf` on a setter"
        contract.precond?.statements.orEmpty().any { it.decreasesCall() != null } -> "`decreases` on a setter"
        else -> null
    }
}

/** Rejects a contract of [this] setter that is an unsupported construct. */
internal fun FirPropertyAccessorSymbol.rejectUnsupportedSetterContract(session: FirSession) {
    val contract = setterContract() ?: return
    unsupportedContract(contract, session)?.let { throw UnsupportedFeatureException(source, it) }
}

/**
 * Whether callers of [this] accessor use a header with its Kotlin parameters: it takes context parameters or
 * [exportsContract]. The header of any other accessor states its types alone.
 */
internal fun FirPropertyAccessorSymbol.hasTypedHeader(session: FirSession): Boolean =
    propertySymbol.contextParameterSymbols.isNotEmpty() || exportsContract(session)

/** The header [name] of [this] accessor, which [hasTypedHeader], with the contract that it exports. */
context(converter: ProgramConverter)
internal fun FirPropertyAccessorSymbol.typedHeader(name: SymbolicName): SignatureWithTarget<NonInlineFunctionSignature> {
    val header = toFunctionSignature().toNamedSignature(name).toNonInlineSignature(this)
    converter.trust.recordLibraryContract(propertySymbol, header.signature)
    val contract = if (exportsContract(converter.session)) converter.embedContract(this, header.signature, header.returnTarget) else null
    return header.toCompleteSignature(propertySymbol.source) {
        userFunctionContract()
        contract?.let {
            addPreconditions(it.preconditions)
            addPostconditions(it.postconditions)
        }
    }
}

/**
 * The setter of [property] with the header that [embedHeader] gives. An exported contract is embedded at the first
 * write, because it may read [property] itself.
 */
internal fun customSetter(
    property: FirPropertySymbol, session: FirSession, embedHeader: () -> NonInlineFunctionSignature,
): CustomSetter {
    val header = lazy(embedHeader)
    if (property.setterSymbol?.exportsContract(session) != true) header.value
    return CustomSetter(header)
}
