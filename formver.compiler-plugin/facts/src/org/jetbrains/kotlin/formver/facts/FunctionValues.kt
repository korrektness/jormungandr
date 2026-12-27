/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.facts

import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.fir.types.isSomeFunctionType
import org.jetbrains.kotlin.util.OperatorNameConventions

/** The `invoke` of a Kotlin function type, not an operator declared by a class, a SAM interface or an extension. */
fun FirFunctionSymbol<*>.isFunctionValueInvoke(session: FirSession): Boolean =
    name == OperatorNameConventions.INVOKE && dispatchReceiverType?.isSomeFunctionType(session) == true
