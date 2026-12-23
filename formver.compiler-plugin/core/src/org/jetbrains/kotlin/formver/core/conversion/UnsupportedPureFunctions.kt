/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirPropertyAccessorSymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.isObserverOrOverride
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.readonly.plugin.isLawfulEqualityMember

/**
 * Rejects a `@Pure` function that no Viper function can stand for. The failure is placed at the declaration when it is
 * the [registered] one, and at the call otherwise.
 */
context(converter: ProgramConversionContext)
internal fun FirFunctionSymbol<*>.rejectUnsupportedPure(registered: FirBasedSymbol<*>?) {
    if (!isPure(converter.session)) return
    val location = source.takeIf { this == registered }
    val lawfulOverride = isLawfulEqualityMember(converter.session)
    if (isOpenOrOverride && !lawfulOverride && !context(converter.checkerContext) { isObserverOrOverride() }) {
        throw UnsupportedFeatureException(location, "a `@Pure` function that is open or overrides another")
    }
    if (hasReifiedTypeParameter) {
        throw UnsupportedFeatureException(location, "a `@Pure` function with a reified type parameter")
    }
}

private val FirFunctionSymbol<*>.hasReifiedTypeParameter: Boolean
    get() = ((this as? FirPropertyAccessorSymbol)?.propertySymbol ?: this).typeParameterSymbols.any { it.isReified }
