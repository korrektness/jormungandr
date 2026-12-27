/*
 * Copyright 2010-2025 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.properties

import org.jetbrains.kotlin.formver.core.conversion.StmtConversionContext
import org.jetbrains.kotlin.formver.core.conversion.callUses
import org.jetbrains.kotlin.formver.core.conversion.generatedCallModes
import org.jetbrains.kotlin.formver.core.conversion.TypeResolver
import org.jetbrains.kotlin.formver.core.embeddings.callables.NonInlineFunctionSignature
import org.jetbrains.kotlin.formver.core.embeddings.callables.insertCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.ForgettingRead
import org.jetbrains.kotlin.formver.core.embeddings.expression.FunctionCall
import org.jetbrains.kotlin.formver.core.embeddings.expression.UniqueValAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.withNewTypeInvariants
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

class CustomGetter(val getterMethod: NonInlineFunctionSignature) : GetterEmbedding {
    /** A getter call in a body. A function representing immutable storage reads the value without calling user code. */
    internal fun read(
        arguments: List<ExpEmbedding>, ctx: StmtConversionContext, type: TypeEmbedding,
        owned: Map<Int, Boolean>, forgetShared: Boolean, storage: Boolean = false,
    ): ExpEmbedding {
        val read = if (storage) getterMethod.insertCall(arguments, ctx.callUses(getterMethod.generatedCallModes(arguments.size)))
            else getterMethod.insertCall(arguments, ctx)
        val value = if (read is FunctionCall) read.copy(ownedArguments = owned) else read
        val result = if (forgetShared && getterMethod.isPure) ForgettingRead(value) else value
        return result.withNewTypeInvariants(type) { proven = true }
    }

    override fun getValue(
        receiver: ExpEmbedding,
        ctx: TypeResolver,
        receiverOwned: Boolean,
    ): ExpEmbedding = getterMethod.insertCall(listOf(receiver))


    override fun getValueSimple(
        receiver : ExpEmbedding,
        ctx: TypeResolver,
    ): ExpEmbedding = getterMethod.insertCall(listOf(receiver))
}

class CustomSetter(header: Lazy<NonInlineFunctionSignature>) : SetterEmbedding {
    val setterMethod: NonInlineFunctionSignature by header

    internal fun write(arguments: List<ExpEmbedding>, value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding =
        setterMethod.insertCall(arguments + value, ctx, setterMethod.callableType.returnType)

    override fun setValue(
        receiver: ExpEmbedding,
        value: ExpEmbedding,
        ctx: StmtConversionContext,
        receiverOwned: Boolean,
    ): ExpEmbedding = write(listOf(receiver), value, ctx)
}

/** The getter of a `@Unique` `val` with default behaviour: a read through [step]. */
class UniqueValGetter(val step: UniqueValStep) : GetterEmbedding {
    override fun getValue(
        receiver: ExpEmbedding,
        ctx: TypeResolver,
        receiverOwned: Boolean,
    ): ExpEmbedding = UniqueValAccess(receiver, step, receiverOwned)

    override fun getValueSimple(
        receiver: ExpEmbedding,
        ctx: TypeResolver,
    ): ExpEmbedding = step.valueOf(receiver)
}
