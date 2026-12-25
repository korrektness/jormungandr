/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

import org.jetbrains.kotlin.fir.symbols.FirBasedSymbol
import org.jetbrains.kotlin.formver.core.asPosition
import org.jetbrains.kotlin.formver.core.embeddings.modelOrigin
import org.jetbrains.kotlin.formver.core.conversion.StmtConversionContext
import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.domains.Injection
import org.jetbrains.kotlin.formver.core.domains.viperType
import org.jetbrains.kotlin.formver.core.embeddings.ExpVisitor
import org.jetbrains.kotlin.formver.core.embeddings.SourceRole
import org.jetbrains.kotlin.formver.core.embeddings.asInfo
import org.jetbrains.kotlin.formver.core.embeddings.properties.PropertyAccessEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.fillHoles
import org.jetbrains.kotlin.formver.core.embeddings.types.injectionOrNull
import org.jetbrains.kotlin.formver.core.linearization.LinearizationContext
import org.jetbrains.kotlin.formver.core.names.AnonymousBuiltinName
import org.jetbrains.kotlin.formver.core.names.AnonymousName
import org.jetbrains.kotlin.formver.core.linearization.OwnedPath
import org.jetbrains.kotlin.formver.core.names.FunctionResultVariableName
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.*

/**
 * Embedding of a variable.
 *
 * Special Case: The special 'result' value in Viper is treated as a VariableEmbedding because our existing functions for constructing postconditions
 *               expect a VariableEmbedding and on the ExpEmbedding level it behaves similar enough to a general VariableEmbedding.
 *               In Viper however, this special case is not treated as a variable, which is why there is a case distinction in .toViper().
 */
sealed interface VariableEmbedding : ExpEmbedding, PropertyAccessEmbedding {
    val name: SymbolicName
    override val type: TypeEmbedding
    val viewOf: org.jetbrains.kotlin.formver.core.linearization.OwnedPath? get() = null
    val viewSource: org.jetbrains.kotlin.formver.uniqueness.plugin.Path? get() = null
    val isUnique: Boolean
        get() = false
    val isBorrowed: Boolean
        get() = false

    /** Whether this is a formal parameter the callee cannot reach, so that a call keeps what it holds of the argument. */
    val isUnused: Boolean
        get() = false
    val modelInfo: Info
        get() = sourceRole.asInfo

    fun toLocalVarDecl(
        pos: Position = Position.NoPosition,
        info: Info = modelInfo,
    ): Declaration.LocalVarDecl = Declaration.LocalVarDecl(name, Type.Ref, pos, info)

    fun toLocalVarUse(
        pos: Position = Position.NoPosition,
        info: Info = Info.NoInfo,
    ): Exp.LocalVar = Exp.LocalVar(name, Type.Ref, pos, info)

    fun toViperExp(ctx: LinearizationContext): Exp = when (name) {
        is FunctionResultVariableName -> Exp.Result(Type.Ref, ctx.source.asPosition, sourceRole.asInfo)
        else -> Exp.LocalVar(ctx.resolveVariableName(name), Type.Ref, ctx.source.asPosition, sourceRole.asInfo)
    }

    val isOriginallyRef: Boolean
        get() = true

    override fun getValue(ctx: StmtConversionContext): ExpEmbedding = this
    override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding = Assign(this, value.withType(type))

    fun pureInvariants(): List<ExpEmbedding> = type.pureInvariants().fillHoles(this)
    fun provenInvariants(): List<ExpEmbedding> = listOf(type.subTypeInvariant().fillHole(this))
    fun accessInvariants(ctx: TypeResolver): List<ExpEmbedding> = type.accessInvariants(ctx).fillHoles(this)
    fun uniquePredicateAccessInvariant(ctx: TypeResolver) = type.uniquePredicateAccessInvariant(ctx)?.fillHole(this)

    fun allAccessInvariants(ctx: TypeResolver) = accessInvariants(ctx)

    override fun <R> accept(v: ExpVisitor<R>): R = v.visitVariableEmbedding(this)
}

/**
 * Embedding of a variable that is only used as a local placeholder, e.g. the return value or parameters
 * in a type signature.
 */
data class PlaceholderVariableEmbedding(
    override val name: SymbolicName,
    override val type: TypeEmbedding,
    override val isUnique: Boolean = false,
    override val isBorrowed: Boolean = false,
    override val isUnused: Boolean = false,
) : VariableEmbedding {
    override val modelInfo: Info
        get() = when (name) {
            org.jetbrains.kotlin.formver.core.names.DispatchReceiverName,
            org.jetbrains.kotlin.formver.core.names.ExtensionReceiverName -> Info.Wrapped(
                type.modelOrigin("this", null, isUnique || isBorrowed, parameter = true),
            )
            // Inlined calls return through deeper return variables.
            org.jetbrains.kotlin.formver.core.names.ReturnVariableName(0) -> Info.Wrapped(
                type.modelOrigin("result", null, isUnique, result = true),
            )
            else -> Info.NoInfo
        }
}

/**
 * Embedding of an anonymous variable. One that captures an operand has the paths whose objects the operand may be in [capturedPaths]:
 * these paths keep what the function owns of the objects.
 */
class AnonymousVariableEmbedding private constructor(
    override val name: SymbolicName,
    override val type: TypeEmbedding,
    val capturedPaths: List<OwnedPath>,
) : VariableEmbedding {
    constructor(n: Int, type: TypeEmbedding) : this(AnonymousName(n), type, emptyList())

    fun capturing(paths: List<OwnedPath>): AnonymousVariableEmbedding = AnonymousVariableEmbedding(name, type, paths)
}

class AnonymousBuiltinVariableEmbedding(n: Int, override val type: TypeEmbedding) : VariableEmbedding {
    override val name: SymbolicName = AnonymousBuiltinName(n)
    private val injection: Injection? = type.injectionOrNull
    override fun toViperExp(ctx: LinearizationContext): Exp {
        val inner = Exp.LocalVar(name, injection.viperType, ctx.source.asPosition, sourceRole.asInfo)
        return injection?.let { it.toRef(inner) } ?: inner
    }

    override fun toLocalVarDecl(pos: Position, info: Info) =
        Declaration.LocalVarDecl(name, injection.viperType, pos, info)

    override fun toLocalVarUse(pos: Position, info: Info): Exp.LocalVar =
        Exp.LocalVar(name, injection.viperType, pos, info)

    override val isOriginallyRef: Boolean
        get() = injection == null
}

/**
 * Embedding of a variable that comes from some FIR element.
 */
data class FirVariableEmbedding(
    override val name: SymbolicName,
    override val type: TypeEmbedding,
    val symbol: FirBasedSymbol<*>,
    override val isUnique: Boolean = false,
    override val isBorrowed: Boolean = false,
    override val viewOf: org.jetbrains.kotlin.formver.core.linearization.OwnedPath? = null,
    override val viewSource: org.jetbrains.kotlin.formver.uniqueness.plugin.Path? = null,
    /** Set for a `@Held` parameter, whose callee only reads the array. */
    val isHeld: Boolean = false,
) : VariableEmbedding {
    override val sourceRole: SourceRole
        get() = SourceRole.FirSymbolHolder(symbol, type.modelOrigin(
            (symbol as org.jetbrains.kotlin.fir.symbols.impl.FirCallableSymbol<*>).name.asString(),
            symbol.source, isUnique || isBorrowed,
            parameter = symbol is org.jetbrains.kotlin.fir.symbols.impl.FirValueParameterSymbol,
        ))
}

/**
 * Variable embedding generated at linearization phase.
 *
 * This can still correspond to an earlier variable, but it no longer carries any interesting information.
 */
data class LinearizationVariableEmbedding(override val name: SymbolicName, override val type: TypeEmbedding) :
    VariableEmbedding

val ExpEmbedding.underlyingVariable
    get() = this.ignoringCastsAndMetaNodes() as? VariableEmbedding
