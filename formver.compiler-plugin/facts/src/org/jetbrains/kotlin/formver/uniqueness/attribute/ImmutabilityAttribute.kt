/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.attribute

import org.jetbrains.kotlin.fir.types.ConeAttribute
import org.jetbrains.kotlin.fir.types.ConeAttributes
import kotlin.reflect.KClass

/** Marker FIR type attribute for `@Immutable`. */
data object ImmutabilityAttribute : ConeAttribute<ImmutabilityAttribute>() {
    override fun union(other: ImmutabilityAttribute?): ImmutabilityAttribute =
        this

    override fun intersect(other: ImmutabilityAttribute?): ImmutabilityAttribute? =
        other

    override fun add(other: ImmutabilityAttribute?): ImmutabilityAttribute =
        this

    override fun isSubtypeOf(other: ImmutabilityAttribute?): Boolean =
        other != null

    override val key: KClass<out ImmutabilityAttribute>
        get() = ImmutabilityAttribute::class

    override val keepInInferredDeclarationType: Boolean
        get() = true

    override val implementsEquality: Boolean
        get() = true

    override fun toString(): String = "ImmutabilityAttribute"
}

val ConeAttributes.immutabilityAttribute: ImmutabilityAttribute? by ConeAttributes.attributeAccessor<ImmutabilityAttribute>()
