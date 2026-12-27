/*
 * Copyright 2010-2025 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.properties

import org.jetbrains.kotlin.formver.core.embeddings.expression.ForgettingRead
import org.jetbrains.kotlin.formver.core.conversion.Effect
import org.jetbrains.kotlin.formver.core.conversion.SharedAccess
import org.jetbrains.kotlin.formver.core.conversion.StmtConversionContext
import org.jetbrains.kotlin.formver.core.conversion.keepsSharedState
import org.jetbrains.kotlin.formver.core.embeddings.expression.ExpEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.expression.FieldAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.Invocation
import org.jetbrains.kotlin.formver.core.embeddings.expression.propertyWrite
import org.jetbrains.kotlin.formver.core.embeddings.expression.withSharedAccess
import org.jetbrains.kotlin.formver.core.embeddings.expression.withNewTypeInvariants
import org.jetbrains.kotlin.formver.core.embeddings.types.TypeEmbedding

// We assume that thanks to the checks done by the Kotlin compiler, a property with a
// missing getter or setter will never be accessed.
/**
 * [receiverOwned] says whether the uniqueness checker finds [receiver] `Unique` at the access, and [sharedAccess] how the
 * access relates to the shared state, or `null` when it does not. [storedRead] replaces the property's getter and
 * [sharedAccess] for reads.
 */
class ClassPropertyAccess(
    val receiver: ExpEmbedding,
    val property: PropertyEmbedding,
    val type: TypeEmbedding,
    val receiverOwned: Boolean = false,
    val sharedAccess: SharedAccess? = null,
    private val storedRead: Pair<GetterEmbedding, SharedAccess>? = null,
) : PropertyAccessEmbedding {
    override fun getValue(ctx: StmtConversionContext): ExpEmbedding {
        val getter = storedRead?.first ?: property.getter!!
        val sharedAccess = storedRead?.second ?: sharedAccess
        if (getter is CustomGetter) return getter.read(
            listOf(receiver), ctx, type, mapOf(0 to receiverOwned),
            forgetShared = sharedAccess == SharedAccess.VOLATILE, storage = property.hasDefaultBehaviour,
        )
        val read = getter.getValue(receiver, ctx.typeResolver, receiverOwned)
        val value = when {
            read is FieldAccess -> read.copy(sharedAccess = sharedAccess)
            sharedAccess == SharedAccess.VOLATILE -> ForgettingRead(read)
            else -> read
        }
        return value.withNewTypeInvariants(type) {
            proven = true
        }
    }

    // set value must already have correct type so no need to worry
    override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding =
        property.setter!!.setValue(receiver, value, ctx, receiverOwned).let {
            val write = it.propertyWrite() ?: return@let it
            (it as Invocation).withSharedAccess(write, sharedAccess)
        }
}

/**
 * A call to an accessor with its dispatch receiver, extension receiver and context arguments in signature order.
 * A read forgets the shared state unless [effect] keeps it. [ownedArguments] says by position whether the uniqueness
 * checker finds the [arguments] `Unique` at the access.
 */
class AccessorCallPropertyAccess(
    val arguments: List<ExpEmbedding>,
    val property: PropertyEmbedding,
    val type: TypeEmbedding,
    val effect: Effect,
    private val ownedArguments: Map<Int, Boolean>,
) : PropertyAccessEmbedding {
    override fun getValue(ctx: StmtConversionContext): ExpEmbedding =
        (property.getter as CustomGetter).read(arguments, ctx, type, ownedArguments, forgetShared = !effect.keepsSharedState)

    override fun setValue(value: ExpEmbedding, ctx: StmtConversionContext): ExpEmbedding =
        (property.setter as CustomSetter).write(arguments, value, ctx)
}
