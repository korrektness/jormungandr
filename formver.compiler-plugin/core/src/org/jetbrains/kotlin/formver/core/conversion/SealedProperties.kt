/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.symbols.impl.FirPropertySymbol
import org.jetbrains.kotlin.formver.core.embeddings.expression.EqCmp
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.Is
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.And
import org.jetbrains.kotlin.formver.core.embeddings.expression.OperatorExpEmbeddings.Implies
import org.jetbrains.kotlin.formver.core.embeddings.expression.withType

/** The value [result] of an abstract property of [receiver] is that of the one of [implementations] in its class. */
internal fun ProgramConversionContext.sealedGetterFact(
    implementations: List<FirPropertySymbol>, receiver: ExpEmbedding, result: ExpEmbedding,
): ExpEmbedding? = implementations.map { implementation ->
    val type = embedType(implementation.dispatchReceiverType!!)
    val value = embedProperty(implementation).getter!!.getValue(receiver.withType(type), typeResolver, receiverOwned = false)
    Implies(Is(receiver, type), EqCmp(result, value))
}.reduceOrNull { left, right -> And(left, right) }
