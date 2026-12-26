/*
 * Copyright 2010-2024 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.types

import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain
import org.jetbrains.kotlin.formver.core.names.FunctionTypeName
import org.jetbrains.kotlin.formver.core.names.ListOfNames
import org.jetbrains.kotlin.formver.viper.ast.Exp

data class FunctionTypeEmbedding(
    val dispatchReceiverType: TypeEmbedding?,
    val extensionReceiverType: TypeEmbedding?,
    val paramTypes: List<TypeEmbedding>,
    val returnType: TypeEmbedding,
    val returnsUnique: Boolean,
    /**
     * The number of type arguments before the result in the Kotlin type. It exceeds the number of [formalArgTypes]
     * for a function type with context parameters.
     */
    private val arity: Int = listOfNotNull(dispatchReceiverType, extensionReceiverType).size + paramTypes.size,
    private val isSuspend: Boolean = false,
) : PretypeEmbedding {
    /** Function types of different arity are different classes at runtime, so each has a runtime type of its own. */
    override val runtimeType: Exp by lazy {
        val kind = if (isSuspend) RuntimeTypeDomain.suspendFunctionType else RuntimeTypeDomain.functionType
        kind(Exp.IntLit(arity))
    }

    private val argsTypeNames = ListOfNames(formalArgTypes.map { it.name })
    override val name: FunctionTypeName = FunctionTypeName(argsTypeNames, returnType.name)

    /**
     * The flattened structure of the callable parameters: in case the callable has a receiver
     * it becomes the first argument of the function.
     *
     * `Foo.(Int) -> Int --> (Foo, Int) -> Int`
     */
    val formalArgTypes: List<TypeEmbedding>
        get() = listOfNotNull(dispatchReceiverType, extensionReceiverType) + paramTypes
}
