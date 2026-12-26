/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.uniqueness.plugin

import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.formver.locality.plugin.leavesDispatchReceiverUnused
import org.jetbrains.kotlin.formver.locality.plugin.specifiesOwnedReceiver
import org.jetbrains.kotlin.formver.type.plugin.CallArgumentTypeFactsMapper
import org.jetbrains.kotlin.formver.type.plugin.QualifiedAccessArgumentTypeFactMapper

internal val CallArgumentUniquenessesMapper = CallArgumentTypeFactsMapper(
    ParameterUniquenessResolver,
    { null } // TODO: Implement uniqueness contract resolution
)

internal val QualifiedAccessArgumentUniquenessMapper = QualifiedAccessArgumentTypeFactMapper(
    { symbol -> symbol.resolveUniqueness() },
    { symbol -> symbol.resolveUniqueness() },
    { access, callee ->
        when {
            callee.leavesDispatchReceiverUnused(contextOf<CheckerContext>().session) -> null
            callee.resolveDispatchReceiverUniqueness() != Uniqueness.Unique -> Uniqueness.Shared
            // A spec'd member accepts any receiver; see `specifiesOwnedReceiver`.
            callee.specifiesOwnedReceiver(contextOf<CheckerContext>().session) &&
                    access.dispatchReceiver?.resolveUniqueness() != Uniqueness.Unique -> Uniqueness.Shared
            access.dispatchReceiver?.isLendableConstructionReceiver(callee, access) == true -> Uniqueness.Shared
            else -> Uniqueness.Unique
        }
    },
)
