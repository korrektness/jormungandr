/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.declarations.FirProperty
import org.jetbrains.kotlin.fir.expressions.FirExpression

/** The value that sets the storage of [this] property: its initializer, or that of its explicit backing field. */
val FirProperty.storedInitializer: FirExpression?
    get() = initializer ?: backingField?.initializer

/**
 * The code that sets the storage of [this] property and that no program converts: its delegate, or the initializer of its
 * explicit backing field.
 */
val FirProperty.unconvertedInitializer: FirExpression?
    get() = delegate ?: backingField?.initializer
