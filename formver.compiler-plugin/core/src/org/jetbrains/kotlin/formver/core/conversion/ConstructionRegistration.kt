/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.names.embedName

/** The code that initializes [enum] while only the entries in [existing] exist. */
internal class EnumInitialization(private val enum: FirRegularClassSymbol, private val existing: List<FirEnumEntrySymbol>) {
    /** Rejects a read of [entry] in this code when it does not exist yet. */
    fun checkExists(entry: FirEnumEntrySymbol) {
        if (entry in enum.enumEntries && entry !in existing) throw UnsupportedFeatureException(
            source = null, "a read of the enum entry '${entry.name}' in code that runs before it exists",
        )
    }
}

/** Registers the proof of a source constructor against its exported contract. */
@OptIn(SymbolInternals::class)
fun ProgramConverter.registerConstructor(symbol: FirConstructorSymbol) {
    val owner = symbol.resolvedReturnType.toRegularClassSymbol(session)!!
    registerConstruction(symbol) { onUniquenessError ->
        val signature = embedCompleteSignature(symbol)
        val contract = signature.signature as NonInlineFunctionSignature
        val body = initializing(owner, existing = emptyList()) {
            constructionBody(symbol, contract, signature.returnTarget, onUniquenessError)
        }
        LambdaValueMethod(contract, signature.returnTarget, body)
    }
}

/**
 * Registers the proof of the construction of [entry], whose [entryConstructor] is not null: the evaluation of its arguments,
 * the enum constructor that it calls, run on these arguments, and the initializers in its body.
 */
fun ProgramConverter.registerEnumEntry(entry: FirEnumEntrySymbol) {
    val owner = entry.resolvedReturnType.toRegularClassSymbol(session)!!
    val constructor = checkNotNull(entry.entryConstructor) { "The entry ${entry.name} has no constructor of its own." }
    registerConstruction(constructor) { onUniquenessError ->
        initializing(owner, existing = owner.enumEntries.takeWhile { it != entry }) {
            entryConstruction(entry, owner, constructor, onUniquenessError)
        }
    }
}

@OptIn(SymbolInternals::class)
private fun ProgramConverter.registerConstruction(
    constructor: FirConstructorSymbol, convert: (onUniquenessError: () -> Unit) -> LambdaValueMethod,
) {
    var hasInitializationErrors = false
    registerMethod(constructor.fir, { hasInitializationErrors || uniquenessOutcomeOf(constructor.fir).hasErrors }) {
        convert { hasInitializationErrors = true }
    }
}

/** Converts construction code of [owner] with [convert]. When [owner] is an enum, only its entries in [existing] exist. */
@OptIn(SymbolInternals::class)
internal fun <T> ProgramConverter.initializing(
    owner: FirRegularClassSymbol, existing: List<FirEnumEntrySymbol>, convert: context(ProgramConversionContext) () -> T,
): T {
    localCaptures.prepare(owner.fir)
    lambdaRegistry.prepare(with(this) { SpecifiedLambda.collect(owner.fir, owner.classId.embedName()) })
    enumInitialization = EnumInitialization(owner, existing)
    try {
        return convert(this)
    } finally {
        enumInitialization = null
    }
}
