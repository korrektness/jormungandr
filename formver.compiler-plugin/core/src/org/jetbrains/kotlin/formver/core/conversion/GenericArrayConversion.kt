/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.conversion

import org.jetbrains.kotlin.fir.expressions.FirExpression
import org.jetbrains.kotlin.formver.uniqueness.plugin.heldArraySymbol
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.formver.common.UnsupportedFeatureException
import org.jetbrains.kotlin.formver.intrinsics.plugin.ArrayBulk
import org.jetbrains.kotlin.fir.expressions.FirPropertyAccessExpression
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.ConeKotlinTypeProjectionOut
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.coneType
import org.jetbrains.kotlin.fir.types.resolvedType
import org.jetbrains.kotlin.formver.core.embeddings.types.GenericArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.PrimitiveArrayEmbedding
import org.jetbrains.kotlin.formver.core.embeddings.types.buildType
import org.jetbrains.kotlin.name.CallableId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.fir.expressions.toResolvedCallableSymbol
import org.jetbrains.kotlin.formver.common.SnaktInternalException
import org.jetbrains.kotlin.formver.core.embeddings.expression.*
import org.jetbrains.kotlin.formver.intrinsics.plugin.genericArrayGetId
import org.jetbrains.kotlin.formver.uniqueness.plugin.OperandMode

fun StmtConversionContext.convertArrayBulk(call: FirFunctionCall, kind: ArrayBulk): ExpEmbedding {
    val receiver = call.extensionReceiver!!
    val receiverOwned = ownershipBefore(call, receiver) == Ownership.Owned
    var destinationOwned = false
    val primitive = PrimitiveArrayEmbedding.of(call.toResolvedCallableSymbol()?.resolvedReceiverTypeRef?.coneType?.classId)
    val mapping = call.resolvedArgumentMapping!!
    if (kind == ArrayBulk.CopyInto) {
        val destination = mapping.entries.single { it.value.name.asString() == "destination" }.key
        destinationOwned = ownershipBefore(call, destination) == Ownership.Owned
        if (receiverOwned && destinationOwned && ownershipFrame.pathOf(receiver) == ownershipFrame.pathOf(destination))
            throw UnsupportedFeatureException(call.source, "copyInto on the same array path")
        warnIfUntrackedElementWrite(call, destination, primitive, destinationOwned)
    }
    if (kind == ArrayBulk.Fill) warnIfUntrackedElementWrite(call, receiver, primitive, receiverOwned)
    val copies = kind == ArrayBulk.CopyOf || kind == ArrayBulk.CopyOfRange
    val padsWithNull = kind == ArrayBulk.CopyOf && primitive == null && mapping.isNotEmpty()
    val elementType = if (padsWithNull) receiver.resolvedType.readElementType()?.let(::embedType) else null
    val mayThrow = primitive == null && when (kind) {
        ArrayBulk.Fill -> storeMayThrow(receiver, mapping.entries.single { it.value.name.asString() == "element" }.key.resolvedType)
        ArrayBulk.CopyInto -> storeMayThrow(mapping.entries.single { it.value.name.asString() == "destination" }.key, stored = null)
        ArrayBulk.CopyOf, ArrayBulk.CopyOfRange -> false
    }
    val exit = if (mayThrow) arrayStoreExit(if (kind == ArrayBulk.Fill) throwEffect else Effect.Unknown) else null
    val parameters = mapping.values.map { it.name.asString() }
    val bulk = evaluateOperands((listOf(receiver) + mapping.keys).map { operandOf(call, it) }).around { values ->
        val arguments = values.drop(1)
        if (copies) ArrayCopy(
            values.first(), parameters.zip(arguments), primitive, freshAnonVar(embedType(call)), receiverOwned, isHeld(receiver),
            elementType?.takeUnless { it.isNullable },
        ) else Invocation(
            InvocationTarget.ArrayBulkWrite(
                kind == ArrayBulk.Fill, parameters, primitive, receiverOwned, destinationOwned, isHeld(receiver), mayThrow,
            ),
            listOf(InvocationOperand(values.first(), OperandMode.Read)) + parameters.zip(arguments) { parameter, value ->
                val kept = kind == ArrayBulk.Fill && parameter == "element"
                InvocationOperand(value, if (kept) OperandMode.MayKeep else OperandMode.Read)
            },
            if (kind == ArrayBulk.CopyInto) arguments[parameters.indexOf("destination")].type else buildType { unit() },
            exit,
        )
    }
    return WithPosition(bulk, checkNotNull(call.source))
}

/** The static type of an element read from an array of this type, or `null` when a projection hides it. */
private fun ConeKotlinType.readElementType(): ConeKotlinType? = when (val argument = typeArguments.singleOrNull()) {
    is ConeKotlinType -> argument
    is ConeKotlinTypeProjectionOut -> argument.type
    else -> null
}

fun StmtConversionContext.convertGenericArrayLastIndex(access: FirPropertyAccessExpression): ExpEmbedding? {
    val receiver = access.extensionReceiver ?: return null
    if (receiver.resolvedType.classId != GenericArrayEmbedding.classId ||
        access.toResolvedCallableSymbol()?.callableId != CallableId(FqName("kotlin.collections"), Name.identifier("lastIndex"))) return null
    return evaluateOperands(listOf(operandOf(access, receiver)))
        .around { (array) -> OperatorExpEmbeddings.SubIntInt(GenericArraySize(array), IntLit(1)) }
}

fun StmtConversionContext.convertGenericArrayElementAccess(call: FirFunctionCall): ExpEmbedding {
    val receiver = call.dispatchReceiver
        ?: throw SnaktInternalException(call.source, "An Array element access has no receiver.")
    val isGet = call.toResolvedCallableSymbol()?.callableId == genericArrayGetId
    val owned = ownershipBefore(call, receiver) == Ownership.Owned
    if (isGet) {
        return convertArrayRead(call, receiver) { array, index ->
            GenericArrayGet(array, index, owned, embedType(call), receiver.arraySymbol(), isHeld(receiver))
                .withInvariants { proven = true; collectionElement = true }
        }
    }
    recordSharedElementWrite(call, receiver, arrayClass = null, owned)
    val operands = convertArrayStoreOperands(call, receiver)
    return operands.wrap(elementWrite(operands, receiver, arrayClass = null, owned))
}

/** Whether [receiver] denotes a held array. */
internal fun StmtConversionContext.isHeld(receiver: FirExpression): Boolean = receiver.heldArraySymbol(session) != null

/** Factory arguments are evaluated once, before allocation and its initialization facts. */
fun StmtConversionContext.convertGenericArrayFactory(call: FirFunctionCall): ExpEmbedding {
    val size = freshAnonVar(IntLit(0).type)
    val requested = evaluateOperands(call.argumentList.arguments.map { operandOf(call, it) })
    val array = freshAnonVar(embedType(call))
    return requested.around { values ->
        blockOf(
            Declare(size, values.singleOrNull() ?: IntLit(0)),
            Assert(OperatorExpEmbeddings.GeIntInt(size, IntLit(0))),
            CollectionListAllocation(array, OperatorExpEmbeddings.And(
                EqCmp(GenericArraySize(array), size), GenericArrayAllNull(array),
            )),
        )
    }
}
