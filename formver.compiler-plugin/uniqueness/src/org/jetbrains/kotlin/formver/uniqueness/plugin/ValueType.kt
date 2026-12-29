/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.resolve.fullyExpandedType
import org.jetbrains.kotlin.fir.types.ConeKotlinType
import org.jetbrains.kotlin.fir.types.classId
import org.jetbrains.kotlin.fir.types.lowerBoundIfFlexible
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName
import org.jetbrains.kotlin.name.Name
import org.jetbrains.kotlin.name.StandardClassIds

/** The specification-only `Multiset` of `formver.annotations`. */
val multisetClassId = ClassId(FqName("org.jetbrains.kotlin.formver.plugin"), Name.identifier("Multiset"))

val iterationSequenceClassId = ClassId(FqName("org.jetbrains.kotlin.formver.plugin"), Name.identifier("IterationSequence"))

/** The Kotlin types whose values, nullable or not, carry no object. A type not listed here may carry one. */
enum class ValueType(val classId: ClassId) {
    INT(StandardClassIds.Int),
    LONG(StandardClassIds.Long),
    SHORT(StandardClassIds.Short),
    BYTE(StandardClassIds.Byte),
    UBYTE(StandardClassIds.UByte),
    USHORT(StandardClassIds.UShort),
    UINT(StandardClassIds.UInt),
    ULONG(StandardClassIds.ULong),
    BOOLEAN(StandardClassIds.Boolean),
    CHAR(StandardClassIds.Char),
    STRING(StandardClassIds.String),
    UNIT(StandardClassIds.Unit),
    MULTISET(multisetClassId),
    ITERATION_SEQUENCE(iterationSequenceClassId);

    companion object {
        private val byClassId = entries.associateBy { it.classId }

        /** The value type that [classId] names, or `null` when a value of the class may carry an object. */
        fun of(classId: ClassId?): ValueType? = byClassId[classId]
    }
}

/**
 * Whether a value of [this] type, nullable or not, may carry an object. A value of a [ValueType] carries no predicate, so
 * ownership means nothing for it.
 */
context(context: CheckerContext)
fun ConeKotlinType.carriesObject(): Boolean =
    ValueType.of(fullyExpandedType().lowerBoundIfFlexible().classId) == null
