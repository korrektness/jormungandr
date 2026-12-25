/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.embeddings.expression

/** A node that calls a function, or that stands for the value or the effect of such a call. */
sealed interface CallNode : ExpEmbedding

/** A node that assigns a variable, or writes a property or the contents of an object that may have existed before. */
sealed interface WriteNode : ExpEmbedding

/** A node that makes facts unknown, because code that the program does not show may run there or keep an object. */
sealed interface ForgetNode : ExpEmbedding

/** A node that is none of the others. Its children may be of any kind. */
sealed interface PlainNode : ExpEmbedding

/** The variable that this node itself assigns after its declaration. */
fun ExpEmbedding.assignedVariable(): VariableEmbedding? = when (this) {
    is Assign -> lhs
    is FieldModification, is BindOwnedField, is PrimitiveArraySet, is GenericArraySet, is ArrayBulkUpdate, is StringBuilderUpdate -> null
    is MethodCall, is FunctionCall, is RepresentationObserverCall, is InvokeFunctionObject, is InlineCall, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression, is ObjectEquality -> null
    is ForgetNode, is PlainNode -> null
}

/** The write that this node itself makes to a property. */
fun ExpEmbedding.propertyWrite(): FieldModification? = when (this) {
    is FieldModification -> this
    is Assign, is BindOwnedField, is PrimitiveArraySet, is GenericArraySet, is ArrayBulkUpdate, is StringBuilderUpdate -> null
    is MethodCall, is FunctionCall, is RepresentationObserverCall, is InvokeFunctionObject, is InlineCall, is PureCallbackApplication,
    is LemmaCall, is OpaqueExpression, is ObjectEquality -> null
    is ForgetNode, is PlainNode -> null
}
