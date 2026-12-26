/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousFunction
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirEnumEntry
import org.jetbrains.kotlin.fir.declarations.FirField
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.FirPropertyAccessor
import org.jetbrains.kotlin.fir.declarations.FirRegularClass
import org.jetbrains.kotlin.fir.declarations.InlineStatus
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirFunctionTypeConversionExpression
import org.jetbrains.kotlin.fir.expressions.FirFunctionConversionKind
import org.jetbrains.kotlin.fir.expressions.arguments
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.fir.expressions.unwrapArgument
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirEnumEntrySymbol
import org.jetbrains.kotlin.fir.visitors.FirVisitorVoid
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.core.isBorrowed
import org.jetbrains.kotlin.formver.core.isUnique
import org.jetbrains.kotlin.formver.locality.plugin.unconvertedInitializer
import org.jetbrains.kotlin.formver.uniqueness.plugin.specifiedLambda

/** The initializer code of a declaration. */
class InitializerCode(
    /** The code that the class program converts with its constructors. */
    val converted: List<FirElement>,
    /** The code that no program converts. */
    val unconverted: List<FirElement>,
) {
    val writtenLambdas: WrittenLambdaBodies by lazy { (converted + unconverted).writtenLambdas() }

    /** The callbacks that [unconverted] creates, other than those written in another callback and specified lambdas. */
    context(converter: ProgramConversionContext)
    fun unconvertedCallbacks(): List<InitializerCallback> {
        val collector = InitializerCallbackCollector(converter)
        unconverted.forEach { it.accept(collector) }
        return collector.callbacks.toList()
    }
}

fun FirProperty.initializerCode(): InitializerCode = InitializerCode(emptyList(), listOfNotNull(initializer, unconvertedInitializer))

/** The initializer and constructor code of this class, whose class program converts the constructors in [converted] and [entries]. */
@OptIn(DirectDeclarationsAccess::class)
fun FirRegularClass.initializerCode(
    converted: List<FirConstructorSymbol>, entries: List<FirEnumEntrySymbol> = emptyList(),
): InitializerCode {
    val properties = declarations.filterIsInstance<FirProperty>()
    val constructors = declarations.filterIsInstance<FirConstructor>()
    val initializers: List<FirElement> = declarations.mapNotNull {
        (it as? FirProperty)?.initializer ?: (it as? FirField)?.initializer ?: it as? FirAnonymousInitializer
    }
    val (inProgram, outside) = constructors.partition { it.symbol in converted }
    val (entriesInProgram, entriesOutside) = declarations.filterIsInstance<FirEnumEntry>().partition { it.symbol in entries }
    val uncovered: List<FirElement> = properties.mapNotNull { it.unconvertedInitializer } + outside +
        inProgram.flatMap { constructor -> constructor.valueParameters.mapNotNull { it.defaultValue } } +
        entriesOutside.mapNotNull { it.initializer }
    return if (converted.isEmpty()) InitializerCode(emptyList(), initializers + uncovered)
        else InitializerCode(initializers + inProgram + entriesInProgram.mapNotNull { it.initializer }, uncovered)
}

/** A function value that initializer code creates: the literal [function], or the SAM conversion [sam]. */
data class InitializerCallback(val function: FirAnonymousFunction?, val sam: FirExpression? = null, val samArgument: FirExpression? = null) {
    /** The literal whose body is to be verified; throws when that body cannot be verified separately. */
    context(converter: ProgramConversionContext)
    fun checkedFunction(): FirAnonymousFunction {
        val literal = if (sam != null) converter.checkedSamCallback(sam, samArgument) else checkNotNull(function)
        val captured = literal.capturedLocals
        literal.rejectDelegatedCaptures(captured)
        val restricted = context(converter.checkerContext) { captured.firstOrNull { it.isUnique() || it.isBorrowed() } }
        if (restricted != null) throw UnsupportedFeatureException(
            literal.source, "a callback capturing owned or borrowed '${restricted.name}'",
        )
        return literal
    }
}

private class InitializerCallbackCollector(private val converter: ProgramConversionContext) : FirVisitorVoid() {
    val callbacks = linkedSetOf<InitializerCallback>()
    private val ranInPlace = mutableSetOf<FirAnonymousFunction>()

    override fun visitElement(element: FirElement) {
        when (element) {
            is FirNamedFunction, is FirRegularClass, is FirPropertyAccessor -> return
            is FirExpression -> if (context(converter.checkerContext) { element.specifiedLambda() } != null) return
            is FirAnonymousFunction -> if (element.inlineStatus != InlineStatus.Inline && element !in ranInPlace) {
                callbacks += InitializerCallback(element)
                return
            }
            else -> Unit
        }
        when (element) {
            is FirFunctionTypeConversionExpression ->
                if (element.kind == FirFunctionConversionKind.Sam) return visitSam(element, element.expression)
            is FirFunctionCall -> {
                val symbol = element.toResolvedCallableSymbol()
                if (symbol?.callableId?.packageName == formverPluginPackage) return
                if (symbol?.origin == FirDeclarationOrigin.SamConstructor) return visitSam(element, element.arguments.singleOrNull())
                if (element.runsLambdaArguments) for (argument in element.arguments) markRanInPlace(argument)
            }
            else -> Unit
        }
        element.acceptChildren(this)
    }

    private fun visitSam(conversion: FirExpression, argument: FirExpression?) {
        val literal = argument?.literal()
        callbacks += InitializerCallback(literal, conversion, argument)
        if (literal == null) argument?.accept(this)
    }

    private fun markRanInPlace(argument: FirExpression) {
        argument.literal()?.let { ranInPlace.add(it) }
    }

    private fun FirExpression.literal(): FirAnonymousFunction? =
        (unwrapArgument() as? FirAnonymousFunctionExpression)?.anonymousFunction
}
