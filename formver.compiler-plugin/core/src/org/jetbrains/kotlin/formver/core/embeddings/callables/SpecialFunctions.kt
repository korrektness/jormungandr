/*
 * Copyright 2010-2023 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.callables

import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings
import org.jetbrains.kotlin.formver.core.embeddings.expression.BitwiseOperators
import org.jetbrains.kotlin.formver.core.embeddings.expression.IntegerOperators


object SpecialFunctions {
    val all
        get() = (OperatorExpEmbeddings.allTemplates + IntegerOperators.templates).map { it.refsOperation } +
                org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding.repeatFunction +
                org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding.repeatFunction +
                BitwiseOperators.allFunctions

    val iterationSequence
        get() = OperatorExpEmbeddings.iterationSequenceTemplates.map { it.refsOperation } +
                org.jetbrains.kotlin.formver.core.domains.IterationSequenceElementFunction

    val multiset
        get() = OperatorExpEmbeddings.multisetTemplates.map { it.refsOperation }

    /**
     * The names of every built-in function, whether or not a program uses it.
     *
     * Silicon checks every function in a program, but built-in helpers are pruned to those
     * called, so name registration must cover every call site.
     */
    val allNames
        get() = (all + iterationSequence + multiset).map { it.name }.toSet()
}
