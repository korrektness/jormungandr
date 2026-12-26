/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.symbols.impl.FirNamedFunctionSymbol
import org.jetbrains.kotlin.formver.locality.plugin.pairsAsMember
import org.jetbrains.kotlin.descriptors.ClassKind
import org.jetbrains.kotlin.descriptors.Visibilities
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.declarations.DirectDeclarationsAccess
import org.jetbrains.kotlin.fir.declarations.FirAnonymousObject
import org.jetbrains.kotlin.fir.declarations.FirConstructor
import org.jetbrains.kotlin.fir.declarations.FirDeclarationOrigin
import org.jetbrains.kotlin.fir.declarations.FirNamedFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.declarations.utils.isOverride
import org.jetbrains.kotlin.fir.declarations.utils.isAbstract
import org.jetbrains.kotlin.fir.declarations.utils.isInner
import org.jetbrains.kotlin.fir.declarations.utils.visibility
import org.jetbrains.kotlin.fir.expressions.FirAnonymousFunctionExpression
import org.jetbrains.kotlin.fir.expressions.FirAnonymousObjectExpression
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.references.toResolvedConstructorSymbol
import org.jetbrains.kotlin.fir.resolve.toRegularClassSymbol
import org.jetbrains.kotlin.fir.symbols.SymbolInternals
import org.jetbrains.kotlin.fir.symbols.impl.FirConstructorSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirRegularClassSymbol
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.common.externalSpecifications
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionExp
import org.jetbrains.kotlin.formver.core.embeddings.expression.InlineCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.blockOf
import org.jetbrains.kotlin.formver.core.embeddings.expression.toBlock
import org.jetbrains.kotlin.formver.core.embeddings.expression.withInvariants
import org.jetbrains.kotlin.formver.core.embeddings.types.asTypeEmbedding
import org.jetbrains.kotlin.formver.core.isBorrowed
import org.jetbrains.kotlin.formver.core.isManual
import org.jetbrains.kotlin.formver.core.isPure
import org.jetbrains.kotlin.formver.core.isUnique
import org.jetbrains.kotlin.formver.core.signatureParameterSymbols
import org.jetbrains.kotlin.formver.core.names.embedName
import org.jetbrains.kotlin.formver.uniqueness.plugin.resolveConstructionEscape
import org.jetbrains.kotlin.name.StandardClassIds

internal sealed interface AnonymousConstructionPlan

internal data object InterfaceLiteral : AnonymousConstructionPlan

internal data class AnonymousSuperclass(
    val owner: FirRegularClassSymbol,
    val constructor: FirConstructorSymbol,
    val delegation: FirDelegatedConstructorCall,
    val hasMethods: Boolean,
) : AnonymousConstructionPlan

/** Selects the construction plan shared by nominal type embedding and expression conversion, or null if unsupported. */
context(program: ProgramConversionContext)
@OptIn(DirectDeclarationsAccess::class, SymbolInternals::class)
internal fun FirAnonymousObject.eligibleSuperclass(): AnonymousConstructionPlan? =
    program.typeResolver.anonymousSuperclass(symbol) {
        val primary = declarations.filterIsInstance<FirConstructor>().singleOrNull() ?: return@anonymousSuperclass null
        val methods = declarations.filterIsInstance<FirNamedFunction>()
        if (declarations.size != methods.size + 1) return@anonymousSuperclass null
        if (!primary.isPrimary || primary.body != null) return@anonymousSuperclass null
        val delegation = primary.delegatedConstructor ?: return@anonymousSuperclass null
        val constructor = delegation.calleeReference.toResolvedConstructorSymbol() ?: return@anonymousSuperclass null
        val owner = symbol.resolvedSuperTypes.singleOrNull()?.toRegularClassSymbol(program.session)
            ?: return@anonymousSuperclass null
        val interfaceLiteral = owner.classKind == ClassKind.INTERFACE
        val parent = constructor.resolvedReturnType.toRegularClassSymbol(program.session)
        if (interfaceLiteral) {
            if (methods.isEmpty() || parent?.classId != StandardClassIds.Any || !owner.supportsAnonymousInterface()) {
                return@anonymousSuperclass null
            }
        } else {
            if (owner.classKind != ClassKind.CLASS || owner != parent) return@anonymousSuperclass null
            if (!constructor.supportsAnonymousArguments() || !owner.supportsAnonymousConstruction()) return@anonymousSuperclass null
            if (constructionFailures(owner, program.session).isNotEmpty()) return@anonymousSuperclass null
        }
        context(program.checkerContext) {
            if (owner.interfaceLaws().isNotEmpty()) return@anonymousSuperclass null
            if (owner.isAbstract && !owner.memberObligations(program.config).isEmpty) return@anonymousSuperclass null
        }
        if (methods.isNotEmpty()) {
            if (!interfaceLiteral && !owner.isAbstract) return@anonymousSuperclass null
            context(program.checkerContext) {
                for (method in methods) {
                    if (!method.isOverride && !method.isPlainHelper(program.session)) return@anonymousSuperclass null
                    if (method.symbol.pairsAsMember().any { (it.promise as FirNamedFunctionSymbol).specificationOwner() != null }) {
                        return@anonymousSuperclass null
                    }
                    if (method.capturedLocals().any { !it.isStableObjectCapture || it.isUnique() }) return@anonymousSuperclass null
                }
            }
        }
        if (interfaceLiteral) InterfaceLiteral else AnonymousSuperclass(owner, constructor, delegation, methods.isNotEmpty())
    }

/** Whether [this] is a private method that is neither a `@SpecOf` specification nor `@Pure`. */
private fun FirNamedFunction.isPlainHelper(session: FirSession): Boolean =
    visibility == Visibilities.Private && !symbol.isPure(session) && symbol.specOfTargetName(session) == null

context(program: ProgramConversionContext)
private fun FirRegularClassSymbol.supportsAnonymousInterface(): Boolean {
    if (origin != FirDeclarationOrigin.Source || classId.isLocal || isManual(program.session)) return false
    if (program.session.externalSpecifications?.modelClass(this) != null || context(program.checkerContext) { hasObserverFamily() }) return false
    return resolvedSuperTypes.mapNotNull { it.toRegularClassSymbol(program.session) }
        .all { it.classId == StandardClassIds.Any || it.supportsAnonymousInterface() }
}

context(program: ProgramConversionContext)
private fun FirConstructorSymbol.supportsAnonymousArguments(): Boolean =
    contextParameterSymbols.isEmpty() && context(program.checkerContext) {
        signatureParameterSymbols.none { it.isUnique() || it.isBorrowed() }
    }

context(program: ProgramConversionContext)
@OptIn(SymbolInternals::class, DirectDeclarationsAccess::class)
private fun FirRegularClassSymbol.supportsAnonymousConstruction(): Boolean {
    if (classId == StandardClassIds.Any) return true
    val session = program.session
    if (origin != FirDeclarationOrigin.Source || classId.isLocal || isInner) return false
    if (typeParameterSymbols.isNotEmpty() || isManual(session) || session.externalSpecifications?.modelClass(this) != null) return false
    if (context(program.checkerContext) { hasObserverFamily() }) return false
    if (SpecifiedLambda.collect(fir, classId.embedName()).isNotEmpty()) return false
    if (fir.declarations.filterIsInstance<FirProperty>().any { it.initializer is FirAnonymousFunctionExpression }) return false
    return resolvedSuperTypes.mapNotNull { it.toRegularClassSymbol(session) }
        .filter { it.classKind == ClassKind.CLASS }.all { it.supportsAnonymousConstruction() }
}

/** Checks construction on the literal's receiver for [AnonymousSuperclass]. An [InterfaceLiteral] yields only its nominal type. */
internal fun StmtConversionContext.convertAnonymousObject(expression: FirAnonymousObjectExpression): ExpEmbedding? {
    val literal = expression.anonymousObject
    val plan = with(this) { literal.eligibleSuperclass() } ?: return null
    fun unsupported(shape: String): Nothing = throw UnsupportedFeatureException(expression.source, shape)
    if (!typeResolver.activeAnonymousConstruction.add(literal.symbol)) unsupported("recursive anonymous object construction")
    try {
        val type = typeResolver.embedAnonymousClass(literal.symbol) { embedType(it).pretype.name }
        fun nominalResult(): ExpEmbedding {
            val result = declareAnonVar(type.asTypeEmbedding(), null)
            return blockOf(result, result.variable.withInvariants { proven = true })
        }
        val (owner, parent, delegation, hasMethods) = when (plan) {
            InterfaceLiteral -> return nominalResult()
            is AnonymousSuperclass -> plan
        }
        val target = returnTargetProducer.getFresh(type.asTypeEmbedding())
        val signature = with(this) { parent.toFunctionSignature().signature }
        val construction = Construction(this, signature, target, exceptionEscape,
            { unsupported("anonymous superclass initialization with ownership errors") }, AnonymousSuperCall(this, delegation))
        val call = InlineCall(emptyList(), emptyList(), FunctionExp(null, construction.build(owner, parent).toBlock(), target.label!!),
            target.variable, target.variable, returnsUnique = parent.resolveConstructionEscape(session) == null,
            abandonConstructionOnExit = true)
        if (!hasMethods) return call
        return blockOf(call, nominalResult())
    } finally {
        typeResolver.activeAnonymousConstruction.remove(literal.symbol)
    }
}
