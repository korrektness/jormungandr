/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.core.domains

import org.jetbrains.kotlin.formver.core.domains.RuntimeTypeDomain.Companion.isOf
import org.jetbrains.kotlin.formver.viper.SymbolicName
import org.jetbrains.kotlin.formver.viper.ast.Exp
import org.jetbrains.kotlin.formver.viper.ast.Function
import org.jetbrains.kotlin.formver.viper.ast.Type

/** A bodiless function of [arity] references whose postconditions give the result the type [runtimeType] and state [fact]. */
fun floatingOperationFunction(
    name: SymbolicName, arity: Int, runtimeType: Exp, fact: FloatingFact?,
): Function = FunctionBuilder.build(name) {
    repeat(arity) { argument(Type.Ref) }
    returns(Type.Ref)
    postcondition { result isOf runtimeType }
    fact?.let { postcondition(it.about(args, result)) }
}
