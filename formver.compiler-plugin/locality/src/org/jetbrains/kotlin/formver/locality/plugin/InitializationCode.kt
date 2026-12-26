/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.locality.plugin

import org.jetbrains.kotlin.fir.FirElement
import org.jetbrains.kotlin.fir.declarations.FirAnonymousInitializer
import org.jetbrains.kotlin.fir.declarations.FirClassLikeDeclaration
import org.jetbrains.kotlin.fir.declarations.FirDeclaration
import org.jetbrains.kotlin.fir.declarations.FirEnumEntry
import org.jetbrains.kotlin.fir.declarations.FirField
import org.jetbrains.kotlin.fir.declarations.FirFunction
import org.jetbrains.kotlin.fir.declarations.FirProperty

/**
 * The code of [this] member of a class that runs when an object of the class is constructed, apart from constructors and enum
 * entries: a property's initializer, delegate or explicit backing field initializer, the expression after `by` of a
 * superinterface, which FIR stores as the initializer of a field, or an `init` block. A declaration of an unknown kind is its own code, which no analysis accepts.
 */
val FirDeclaration.initializationCode: List<FirElement>
    get() = when (this) {
        is FirProperty -> listOfNotNull(initializer, unconvertedInitializer)
        is FirField -> listOfNotNull(initializer)
        is FirAnonymousInitializer -> listOfNotNull(body)
        is FirFunction, is FirClassLikeDeclaration, is FirEnumEntry -> emptyList()
        else -> listOf(this)
    }
