/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.containingClassLookupTag
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousObject
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.expressions.FirAnonymousObjectExpression
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirAnonymousObjectSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.BooleanLit
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionExp
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildFunctionPretype
import org.jetbrains.kotlin.formver.core.names.ClassKotlinName
import org.jetbrains.kotlin.formver.core.names.ClassScope
import org.jetbrains.kotlin.formver.core.names.PretypeName
import org.jetbrains.kotlin.formver.core.names.ScopedName
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.locality.plugin.neverVerify
import org.jetbrains.kotlin.name.FqName

@OptIn(DirectDeclarationsAccess::class)
internal val FirClassSymbol<*>.enumEntries: List<FirEnumEntrySymbol>
    get() = declarationSymbols.filterIsInstance<FirEnumEntrySymbol>()

/** The object that this entry creates, or null when it has no argument list and no body. */
@OptIn(SymbolInternals::class)
private val FirEnumEntrySymbol.entryObject: FirAnonymousObject?
    get() = (fir.initializer as? FirAnonymousObjectExpression)?.anonymousObject

/** The objects that the entries of this class create. */
internal val FirClassSymbol<*>.entryObjects: List<FirAnonymousObjectSymbol>
    get() = enumEntries.mapNotNull { it.entryObject?.symbol }

/**
 * The constructor of the object that this entry creates, which passes the entry's arguments to a constructor of the enum. It is
 * null when the entry has no argument list and no body, and so runs a constructor of the enum without parameters.
 */
@OptIn(DirectDeclarationsAccess::class)
val FirEnumEntrySymbol.entryConstructor: FirConstructorSymbol?
    get() = entryObject?.declarations?.firstNotNullOfOrNull { (it as? FirConstructor)?.symbol }

/** The entries of this class that have an [entryConstructor]. */
val FirRegularClassSymbol.entriesWithConstructor: List<FirEnumEntrySymbol>
    get() = enumEntries.filter { it.entryConstructor != null }

/** The constructor of the enum that the [entryConstructor] of this entry calls. */
@OptIn(SymbolInternals::class)
private val FirEnumEntrySymbol.calledConstructor: FirConstructorSymbol?
    get() = entryConstructor?.fir?.delegatedConstructor?.calleeReference?.toResolvedConstructorSymbol()

/**
 * The constructors of the enum that the construction of this entry verifies: the one that it calls and those that this one
 * delegates to, or none when it calls a `@NeverVerify` constructor.
 */
@OptIn(SymbolInternals::class)
fun FirEnumEntrySymbol.verifiedEnumConstructors(session: FirSession): List<FirConstructorSymbol> {
    val called = calledConstructor?.takeUnless { it.neverVerify(session) } ?: return emptyList()
    return generateSequence(called) { constructor ->
        constructor.fir.delegatedConstructor?.calleeReference?.toResolvedConstructorSymbol()
            ?.takeIf { it.containingClassLookupTag() == called.containingClassLookupTag() }
    }.toList()
}

/** The method that constructs [entry] of the enum [owner] on a new object. [constructor] is its [entryConstructor]. */
@OptIn(DirectDeclarationsAccess::class)
context(program: ProgramConversionContext)
internal fun entryConstruction(
    entry: FirEnumEntrySymbol, owner: FirRegularClassSymbol, constructor: FirConstructorSymbol, onUniquenessError: () -> Unit,
): LambdaValueMethod {
    val literal = checkNotNull(entry.entryObject).symbol
    val hasMembers = literal.declarationSymbols.size > 1
    val type = if (hasMembers) program.typeResolver.embedAnonymousClass(literal) { program.embedType(it).pretype.name }.asTypeEmbedding()
        else program.embedType(entry.resolvedReturnType)
    val enumName = owner.classId.embedName()
    val name = ScopedName(ClassScope(enumName.scope, ClassKotlinName(FqName("${owner.classId.relativeClassName}.${entry.name}"))),
        PretypeName("construct"))
    val (contractless, target) = buildFunctionPretype { withReturnType(type) }.toGenericAccessorSignature(isPure = false)
        .toNamedSignature(name).toNonInlineSignature(symbol = null).toCompleteSignature(entry.source) {}
    val exceptionFree = program.exceptionFreeByDefault(checkNotNull(entry.calledConstructor), pure = false)
    val signature = contractless.copy(throwsOnlyIf = BooleanLit(false).takeIf { exceptionFree }, exceptionFree = exceptionFree)
    val construction = Construction(program, signature, target, signature.exceptionEscape(constructor), onUniquenessError)
    val steps = construction.build(literal, constructor, exact = hasMembers)
    return LambdaValueMethod(signature, target,
        ConvertedMethodBody(FunctionExp(signature, steps.toBlock(), target.label!!), target, constructionParts = construction.parts))
}
