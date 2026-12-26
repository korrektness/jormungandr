/*
 * Copyright 2010-2026 JetBrains s.r.o. and Kotlin Programming Language contributors.
 * Use of this source code is governed by the Apache 2.0 license that can be found in the license/LICENSE.txt file.
 */

package org.jetbrains.kotlin.formver.type.contract.plugin

import org.jetbrains.kotlin.formver.type.plugin.TypeFactJudgment

/**
 * Structural [TypeFactJudgment] over a nullable [FunctionTypeFact].
 *
 * A required function type-fact is satisfied by an actual one when:
 *
 * If the required contract is `null` (meaning no requirement at this position) this judgment returns true. An actual
 * contract that [FunctionTypeFact.holdsNoFunction] satisfies every requirement.
 *
 * If the required and actual contracts are non-null, and have the same arity, we pairwise check the type-facts of the
 * parameters:
 * - The actual parameter [TypeFact] satisfies the required one according to [typeFactJudgment].
 * - When the required parameter has a nested contract, its actual nested contract is checked contravariantly.
 *   A required parameter without function structure imposes no nested requirement.
 * Finally, this judgment checks the result function type-facts covariantly.
 *
 * Parameter type-facts and nested parameter contracts are contravariant; result contracts are covariant. For example:
 *
 * required = ((global) -> ()) -> () // Function taking a function taking a global
 * actual = ((local) -> ()) -> () // Function taking a function taking a local
 * satisfies(required, actual) = false
 *
 * required = () -> ((global) -> ()) // Function returning a function taking a global
 * actual = () -> ((local) -> ()) // Function returning a function taking a local
 * satisfies(required, actual) = true
 *
 * @param TypeFact the type-fact class of the function type.
 * @param typeFactJudgment the type-fact judgment to use for checking the compatibility of the type-facts of the
 * parameters.
 */
internal class FunctionTypeFactJudgment<TypeFact>(
    private val typeFactJudgment: TypeFactJudgment<TypeFact>,
) : TypeFactJudgment<FunctionTypeFact<TypeFact>?> {
    override fun satisfies(
        requiredTypeFact: FunctionTypeFact<TypeFact>?,
        actualTypeFact: FunctionTypeFact<TypeFact>?
    ): Boolean =
        when {
            requiredTypeFact == null -> true
            actualTypeFact == null -> false
            actualTypeFact.holdsNoFunction -> true
            requiredTypeFact.parameterTypeFacts.size != actualTypeFact.parameterTypeFacts.size -> false
            else -> requiredTypeFact.parameterTypeFacts
                .zip(actualTypeFact.parameterTypeFacts)
                .all { (requiredElement, actualElement) ->
                    typeFactJudgment.satisfies(
                        actualElement.typeFact,
                        requiredElement.typeFact
                    ) && (requiredElement.functionTypeFact == null || satisfies(
                        actualElement.functionTypeFact,
                        requiredElement.functionTypeFact
                    ))
                } && satisfies(requiredTypeFact.resultFunctionTypeFact, actualTypeFact.resultFunctionTypeFact)
        }
}
