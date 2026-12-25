/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.linearization

import org.jetbrains.kotlin.formver.core.conversion.FreshEntityProducer
import org.jetbrains.kotlin.formver.core.embeddings.LabelLink
import org.jetbrains.kotlin.formver.core.embeddings.expression.AnonymousVariableEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.LoopVariant
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding
import org.jetbrains.kotlin.formver.viper.ast.Position

/** A jump leaving [localLabels] is redirected through a pending completion handler. */
data class JumpInterceptor(
    val localLabels: Set<SymbolicName>,
    val redirect: (LabelLink, LinearizationContext) -> LabelLink,
)

class SharedLinearizationState(
    private val producer: FreshEntityProducer<AnonymousVariableEmbedding, TypeEmbedding>,
    val returnSites: ReturnSites? = null,
    val termination: MethodTermination? = null,
) {
    val jumpInterceptors = mutableListOf<JumpInterceptor>()
    val loopVariants = mutableMapOf<SymbolicName, LoopVariant>()

    /** The linearized writes to columns that a class law of shared objects reads, in order. */
    val lawWrites = mutableListOf<Pair<SymbolicName, Position>>()

    /** The names of the variables declared in the blocks that are complete. */
    val closedLocals = mutableSetOf<SymbolicName>()

    /**
     * Whether the code linearized so far gave a shared path to an object that the function owned at that point. What the
     * columns say about such an object may be stale while the function owns it again.
     */
    var sharedOwned: Boolean = false
    fun freshAnonVar(type: TypeEmbedding) = producer.getFresh(type)
}
